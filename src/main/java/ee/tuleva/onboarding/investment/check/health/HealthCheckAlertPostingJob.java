package ee.tuleva.onboarding.investment.check.health;

import static ee.tuleva.onboarding.investment.JobRunSchedule.HEALTH_CHECK_ALERT_POSTING;
import static ee.tuleva.onboarding.investment.JobRunSchedule.TIMEZONE;
import static ee.tuleva.onboarding.investment.check.health.SlackPostFailure.NOT_SENT;
import static ee.tuleva.onboarding.investment.check.health.SlackPostFailure.PAYLOAD_REFUSED;
import static ee.tuleva.onboarding.investment.check.health.SlackPostFailure.UNCERTAIN;
import static ee.tuleva.onboarding.notification.OperationsNotificationService.Channel.INVESTMENT;

import ee.tuleva.onboarding.investment.report.ReportProvider;
import ee.tuleva.onboarding.notification.OperationsNotificationService;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.HashSet;
import java.util.Set;
import java.util.stream.Stream;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.springframework.core.NestedExceptionUtils;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Slf4j
@Component
@RequiredArgsConstructor
class HealthCheckAlertPostingJob {

  private static final Duration RETRY_WINDOW = Duration.ofHours(24);
  private static final int SLACK_POSTS_AT_70_SECONDS_EACH_THAT_LEAVE_HALF_THE_10_MINUTE_LOCK = 4;
  private static final Duration FIRST_GAP_AFTER_AN_UNCERTAIN_POST = Duration.ofMinutes(1);
  private static final Duration LONGEST_GAP_SO_AN_UNCERTAIN_ALERT_IS_STILL_TRIED_EVERY_HOUR =
      Duration.ofMinutes(60);

  private final OperationsNotificationService notificationService;
  private final HealthCheckAlertRepository alertRepository;
  private final Clock clock;

  @Scheduled(cron = HEALTH_CHECK_ALERT_POSTING, zone = TIMEZONE)
  @SchedulerLock(name = "HealthCheckAlertPostingJob", lockAtMostFor = "10m", lockAtLeastFor = "30s")
  void postAlertsNotYetPosted() {
    var giveUpFoundBefore = clock.instant().minus(RETRY_WINDOW);
    var notPosted = alertRepository.findNotPosted();
    notPosted.stream()
        .filter(alert -> alert.foundBefore(giveUpFoundBefore))
        .forEach(this::giveUpAtTheRetryLimit);
    var run = new Run();
    notPosted.stream()
        .filter(alert -> !alert.foundBefore(giveUpFoundBefore))
        .takeWhile(alert -> run.goesOn())
        .filter(run::reaches)
        .forEach(alert -> run.after(alert, turnOf(alert)));
  }

  private Turn turnOf(HealthCheckAlert alert) {
    var now = clock.instant();
    if (!isDue(alert, now)) {
      return Turn.NOT_TRIED;
    }
    try {
      if (!claimed(alert, now)) {
        return Turn.NOT_TRIED;
      }
    } catch (RuntimeException e) {
      log.warn(
          "Health check alert attempt not counted, so no alert is posted this run: alertId={},"
              + " cause={}",
          alert.id(),
          mostSpecificCause(e));
      return Turn.NOTHING_GETS_THROUGH;
    }
    return posted(alert, now);
  }

  private static boolean isDue(HealthCheckAlert alert, Instant now) {
    var lastAttemptAt = alert.lastAttemptAt();
    return lastAttemptAt == null || !now.isBefore(lastAttemptAt.plus(gapAfter(alert.attempts())));
  }

  private static Duration gapAfter(int attempts) {
    return Stream.iterate(
            FIRST_GAP_AFTER_AN_UNCERTAIN_POST,
            gap ->
                shorterOf(
                    gap.multipliedBy(2),
                    LONGEST_GAP_SO_AN_UNCERTAIN_ALERT_IS_STILL_TRIED_EVERY_HOUR))
        .skip(Math.max(attempts - 1, 0))
        .findFirst()
        .orElseThrow();
  }

  private static Duration shorterOf(Duration one, Duration other) {
    return one.compareTo(other) < 0 ? one : other;
  }

  private Turn posted(HealthCheckAlert alert, Instant now) {
    try {
      notificationService.sendMessage(alert.messagePostedAt(now), INVESTMENT);
    } catch (RuntimeException e) {
      return afterAFailedPost(alert, e);
    }
    return markedPosted(alert) ? Turn.SETTLED : Turn.MAY_BE_POSTED_AGAIN;
  }

  private boolean claimed(HealthCheckAlert alert, Instant now) {
    if (alertRepository.claimAttempt(alert.id(), alert.attempts(), now)) {
      return true;
    }
    log.warn(
        "Health check alert claimed by another run or no longer waiting, the later alerts about"
            + " its report wait for the next run: alertId={}, seenAttempts={}",
        alert.id(),
        alert.attempts());
    return false;
  }

  private Turn afterAFailedPost(HealthCheckAlert alert, RuntimeException e) {
    var failure = SlackPostFailure.of(e);
    return switch (failure) {
      case NOT_SENT -> {
        refundAttempt(alert, e);
        yield Turn.NOTHING_GETS_THROUGH;
      }
      case PAYLOAD_REFUSED -> givenUpOnARefusedPayload(alert, e);
      case UNCERTAIN -> {
        log.warn(
            "Health check alert post may or may not have reached Slack, trying it again after a"
                + " gap and the later alerts about its report wait for it: alertId={},"
                + " provider={}, reportDate={}, foundAt={}, attempts={}, gap={}, failure={},"
                + " cause={}",
            alert.id(),
            alert.provider(),
            alert.reportDate(),
            alert.foundAt(),
            alert.attempts() + 1,
            gapAfter(alert.attempts() + 1),
            UNCERTAIN,
            SlackPostFailure.describe(e));
        yield Turn.MAY_BE_POSTED_AGAIN;
      }
    };
  }

  private void refundAttempt(HealthCheckAlert alert, RuntimeException e) {
    log.warn(
        "Health check alert not sent to Slack, trying it and the alerts after it again next run:"
            + " alertId={}, provider={}, reportDate={}, foundAt={}, failure={}, cause={}",
        alert.id(),
        alert.provider(),
        alert.reportDate(),
        alert.foundAt(),
        NOT_SENT,
        SlackPostFailure.describe(e));
    var claimedAttempts = alert.attempts() + 1;
    try {
      var earlierAttemptAt = alert.lastAttemptAt();
      var refunded =
          earlierAttemptAt == null
              ? alertRepository.refundFirstAttempt(alert.id())
              : alertRepository.refundAttempt(alert.id(), claimedAttempts, earlierAttemptAt);
      if (!refunded) {
        log.warn(
            "Health check alert attempt not refunded, its attempt count changed meanwhile:"
                + " alertId={}, claimedAttempts={}",
            alert.id(),
            claimedAttempts);
      }
    } catch (RuntimeException dbError) {
      log.warn(
          "Health check alert attempt not refunded, so its next try waits a gap: alertId={},"
              + " cause={}",
          alert.id(),
          mostSpecificCause(dbError));
    }
  }

  private boolean markedPosted(HealthCheckAlert alert) {
    try {
      alertRepository.markPosted(alert.id(), clock.instant());
      return true;
    } catch (RuntimeException e) {
      log.warn(
          "Health check alert posted to Slack but not marked as posted, it is posted again after"
              + " its gap and the later alerts about its report wait for it: alertId={},"
              + " provider={}, reportDate={}, cause={}",
          alert.id(),
          alert.provider(),
          alert.reportDate(),
          mostSpecificCause(e));
      return false;
    }
  }

  private void giveUpAtTheRetryLimit(HealthCheckAlert alert) {
    if (givenUp(alert)) {
      log.error(
          "Health check alert given up after it was retried until the 24-hour limit:"
              + " alertId={}, provider={}, reportDate={}, foundAt={},"
              + " postsThatMayHaveReachedSlack={}",
          alert.id(),
          alert.provider(),
          alert.reportDate(),
          alert.foundAt(),
          alert.attempts());
    }
  }

  private Turn givenUpOnARefusedPayload(HealthCheckAlert alert, RuntimeException e) {
    try {
      if (alertRepository.giveUp(alert.id())) {
        log.error(
            "Health check alert given up, Slack refused its payload: alertId={}, provider={},"
                + " reportDate={}, foundAt={}, attempts={}, failure={}, cause={}",
            alert.id(),
            alert.provider(),
            alert.reportDate(),
            alert.foundAt(),
            alert.attempts() + 1,
            PAYLOAD_REFUSED,
            SlackPostFailure.describe(e));
      }
      return Turn.SETTLED;
    } catch (RuntimeException dbError) {
      log.warn(
          "Health check alert refused by Slack but not marked as given up, it is tried again"
              + " after its gap and the later alerts about its report wait for it: alertId={},"
              + " provider={}, reportDate={}, failure={}, slackAnswer={}, cause={}",
          alert.id(),
          alert.provider(),
          alert.reportDate(),
          PAYLOAD_REFUSED,
          SlackPostFailure.describe(e),
          mostSpecificCause(dbError));
      return Turn.MAY_BE_POSTED_AGAIN;
    }
  }

  private boolean givenUp(HealthCheckAlert alert) {
    try {
      return alertRepository.giveUp(alert.id());
    } catch (RuntimeException e) {
      log.warn(
          "Health check alert not marked as given up, trying again next run: alertId={},"
              + " cause={}",
          alert.id(),
          mostSpecificCause(e));
      return false;
    }
  }

  private static String mostSpecificCause(RuntimeException e) {
    return NestedExceptionUtils.getMostSpecificCause(e).toString();
  }

  private enum Turn {
    SETTLED,
    NOT_TRIED,
    MAY_BE_POSTED_AGAIN,
    NOTHING_GETS_THROUGH
  }

  private record Report(ReportProvider provider, LocalDate reportDate) {

    static Report of(HealthCheckAlert alert) {
      return new Report(alert.provider(), alert.reportDate());
    }
  }

  private static final class Run {

    private final Set<Report> heldReports = new HashSet<>();
    private int postsLeft = SLACK_POSTS_AT_70_SECONDS_EACH_THAT_LEAVE_HALF_THE_10_MINUTE_LOCK;
    private boolean nothingGetsThrough;

    boolean goesOn() {
      return postsLeft > 0 && !nothingGetsThrough;
    }

    boolean reaches(HealthCheckAlert alert) {
      return !heldReports.contains(Report.of(alert));
    }

    void after(HealthCheckAlert alert, Turn turn) {
      switch (turn) {
        case SETTLED -> postsLeft--;
        case NOT_TRIED -> heldReports.add(Report.of(alert));
        case MAY_BE_POSTED_AGAIN -> {
          postsLeft--;
          heldReports.add(Report.of(alert));
        }
        case NOTHING_GETS_THROUGH -> nothingGetsThrough = true;
      }
    }
  }
}
