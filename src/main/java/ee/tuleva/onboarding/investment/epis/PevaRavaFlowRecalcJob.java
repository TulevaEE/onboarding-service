package ee.tuleva.onboarding.investment.epis;

import static ee.tuleva.onboarding.investment.JobRunSchedule.PEVA_RAVA_FLOW_RECALC;
import static ee.tuleva.onboarding.investment.JobRunSchedule.TIMEZONE;
import static ee.tuleva.onboarding.investment.epis.PevaRavaLimitDay.AFTER_NOTICE_DAY;
import static ee.tuleva.onboarding.investment.epis.PevaRavaLimitDay.DEADLINE_DAY;
import static ee.tuleva.onboarding.investment.epis.PevaRavaLimitDay.NOTICE_DAY;
import static ee.tuleva.onboarding.investment.epis.PevaRavaLimitDay.SETTLED;
import static ee.tuleva.onboarding.investment.epis.PevaRavaLimitPost.info;
import static ee.tuleva.onboarding.investment.epis.PevaRavaLimitPost.warning;
import static org.springframework.transaction.event.TransactionPhase.AFTER_COMMIT;

import ee.tuleva.onboarding.deadline.PublicHolidays;
import ee.tuleva.onboarding.investment.event.RunPevaRavaFlowRecalcRequested;
import ee.tuleva.onboarding.notification.OperationsNotificationService;
import java.time.Clock;
import java.time.LocalDate;
import java.util.EnumSet;
import java.util.Optional;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.springframework.context.annotation.Profile;
import org.springframework.context.event.EventListener;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionalEventListener;

@Slf4j
@Component
@Profile({"production", "staging"})
@RequiredArgsConstructor
class PevaRavaFlowRecalcJob {

  private static final Set<PevaRavaLimitDay> DAYS_AN_UPLOAD_POSTS_THE_LIMITS =
      EnumSet.of(NOTICE_DAY, AFTER_NOTICE_DAY, DEADLINE_DAY);
  private static final String LIMITS_NOT_CALCULATED =
      "⚠️ SEB makselimiite ei saanud arvutada, vaata logi.";
  private static final String LIMITS_NOT_CALCULATED_AFTER_UPLOAD =
      "⚠️ SEB makselimiite ei saanud pärast %s üleslaadimist arvutada, vaata logi.";

  private final Clock clock;
  private final PublicHolidays publicHolidays;
  private final PevaRavaLimitNotices notices;
  private final OperationsNotificationService notificationService;

  @Scheduled(cron = PEVA_RAVA_FLOW_RECALC, zone = TIMEZONE)
  @SchedulerLock(name = "PevaRavaFlowRecalcJob", lockAtMostFor = "10m", lockAtLeastFor = "1m")
  public void run() {
    LocalDate today = LocalDate.now(clock);
    if (!publicHolidays.isWorkingDay(today)) {
      log.info("Skipping PEVA/RAVA limit notices on non-working day: today={}", today);
      return;
    }
    Optional<PevaRavaLimitPost> post;
    try {
      post = notices.current(today).flatMap(notice -> morningPost(notice, today));
    } catch (RuntimeException e) {
      postCalculationFailure(e);
      throw e;
    }
    post.ifPresentOrElse(
        due -> due.sendTo(notificationService),
        () -> log.info("No PEVA/RAVA limit notice due: today={}", today));
  }

  @EventListener(RunPevaRavaFlowRecalcRequested.class)
  void onPevaRavaFlowRecalcRequested() {
    LocalDate today = LocalDate.now(clock);
    Optional<PevaRavaLimitPost> post;
    try {
      post =
          notices
              .current(today)
              .filter(notice -> notice.dates().dayOf(today) != SETTLED)
              .map(notice -> rerunPost(notice, today));
    } catch (RuntimeException e) {
      postCalculationFailure(e);
      throw e;
    }
    post.ifPresent(due -> due.sendTo(notificationService));
  }

  @TransactionalEventListener(phase = AFTER_COMMIT)
  void onEpisReportProcessed(EpisReportProcessed event) {
    if (!event.isPevaRavaReport()) {
      return;
    }
    LocalDate today = LocalDate.now(clock);
    try {
      uploadPost(event, today).ifPresent(post -> post.sendTo(notificationService));
    } catch (RuntimeException e) {
      log.error(
          "PEVA/RAVA limit notice after an upload not posted: reportType={}, today={}",
          event.reportType(),
          today,
          e);
    }
  }

  private Optional<PevaRavaLimitPost> uploadPost(EpisReportProcessed event, LocalDate today) {
    try {
      return notices
          .current(today)
          .filter(notice -> DAYS_AN_UPLOAD_POSTS_THE_LIMITS.contains(notice.dates().dayOf(today)))
          .map(notice -> limitsOrStaleReports(notice, today));
    } catch (RuntimeException e) {
      log.error(
          "PEVA/RAVA limits not calculated after an upload: reportType={}, today={}",
          event.reportType(),
          today,
          e);
      return Optional.of(
          warning(LIMITS_NOT_CALCULATED_AFTER_UPLOAD.formatted(event.pevaRavaReportName())));
    }
  }

  private Optional<PevaRavaLimitPost> morningPost(PevaRavaLimitNotice notice, LocalDate today) {
    return switch (notice.dates().dayOf(today)) {
      case RAVA_PAYMENT_DAY -> Optional.of(info(notice.ravaPaymentDayMessage()));
      case EXECUTION_DAY -> Optional.of(executionDayPost(notice, today));
      case NOTICE_DAY, DEADLINE_DAY -> Optional.of(limitsOrStaleReports(notice, today));
      case WARNING_DAY, AFTER_NOTICE_DAY -> staleReportsIfAny(notice);
      case NOTHING_DUE, SETTLED -> Optional.empty();
    };
  }

  private PevaRavaLimitPost rerunPost(PevaRavaLimitNotice notice, LocalDate today) {
    return switch (notice.dates().dayOf(today)) {
      case RAVA_PAYMENT_DAY -> info(notice.ravaPaymentDayMessage());
      case EXECUTION_DAY -> executionDayPost(notice, today);
      default -> limitsOrStaleReports(notice, today);
    };
  }

  private static Optional<PevaRavaLimitPost> staleReportsIfAny(PevaRavaLimitNotice notice) {
    return notice.reportsAreFresh()
        ? Optional.empty()
        : Optional.of(warning(notice.staleReportsMessage()));
  }

  private void postCalculationFailure(RuntimeException calculationFailure) {
    try {
      warning(LIMITS_NOT_CALCULATED).sendTo(notificationService);
    } catch (RuntimeException slackFailure) {
      calculationFailure.addSuppressed(slackFailure);
    }
  }

  private PevaRavaLimitPost executionDayPost(PevaRavaLimitNotice notice, LocalDate today) {
    if (!notice.reportsAreFresh()) {
      return warning(notice.executionDayMessage());
    }
    PevaRavaLimitNotice withLimits = withLimits(today);
    return limitsPost(withLimits, withLimits.executionDayMessage());
  }

  private PevaRavaLimitPost limitsOrStaleReports(PevaRavaLimitNotice notice, LocalDate today) {
    return notice.reportsAreFresh() ? limitsPost(today) : warning(notice.staleReportsMessage());
  }

  private PevaRavaLimitPost limitsPost(LocalDate today) {
    PevaRavaLimitNotice withLimits = withLimits(today);
    return limitsPost(withLimits, withLimits.limitsMessage());
  }

  private static PevaRavaLimitPost limitsPost(PevaRavaLimitNotice withLimits, String text) {
    return withLimits.limitsAreComplete() ? info(text) : warning(text);
  }

  private PevaRavaLimitNotice withLimits(LocalDate today) {
    return notices.currentWithLimits(today).orElseThrow();
  }
}
