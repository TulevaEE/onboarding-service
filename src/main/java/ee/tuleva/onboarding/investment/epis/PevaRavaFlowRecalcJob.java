package ee.tuleva.onboarding.investment.epis;

import static ee.tuleva.onboarding.investment.JobRunSchedule.PEVA_RAVA_FLOW_RECALC;
import static ee.tuleva.onboarding.investment.JobRunSchedule.TIMEZONE;
import static ee.tuleva.onboarding.investment.epis.PevaRavaLimitDay.AFTER_NOTICE_DAY;
import static ee.tuleva.onboarding.investment.epis.PevaRavaLimitDay.NOTICE_DAY;
import static ee.tuleva.onboarding.notification.OperationsNotificationService.Channel.INVESTMENT;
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
      EnumSet.of(NOTICE_DAY, AFTER_NOTICE_DAY);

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
    notices
        .current(today)
        .flatMap(notice -> morningMessage(notice, today))
        .ifPresentOrElse(
            this::post, () -> log.info("No PEVA/RAVA limit notice due: today={}", today));
  }

  @EventListener(RunPevaRavaFlowRecalcRequested.class)
  void onPevaRavaFlowRecalcRequested() {
    LocalDate today = LocalDate.now(clock);
    notices.current(today).map(notice -> limitsOrStaleReports(notice, today)).ifPresent(this::post);
  }

  @TransactionalEventListener(phase = AFTER_COMMIT)
  void onEpisReportProcessed(EpisReportProcessed event) {
    if (!event.isPevaRavaReport()) {
      return;
    }
    LocalDate today = LocalDate.now(clock);
    try {
      notices
          .current(today)
          .filter(notice -> DAYS_AN_UPLOAD_POSTS_THE_LIMITS.contains(notice.dates().dayOf(today)))
          .filter(PevaRavaLimitNotice::reportsAreFresh)
          .flatMap(notice -> limitsMessage(today))
          .ifPresent(this::post);
    } catch (RuntimeException e) {
      log.error(
          "PEVA/RAVA limits could not be calculated after an upload: reportType={}, today={}",
          event.reportType(),
          today,
          e);
      post(
          "⚠️ SEB makselimiite ei saanud pärast %s üleslaadimist arvutada, vaata logi."
              .formatted(event.pevaRavaReportName()));
    }
  }

  private Optional<String> morningMessage(PevaRavaLimitNotice notice, LocalDate today) {
    return switch (notice.dates().dayOf(today)) {
      case RAVA_PAYMENT_DAY -> Optional.of(notice.ravaPaymentDayMessage());
      case EXECUTION_DAY ->
          notices.currentWithLimits(today).map(PevaRavaLimitNotice::executionDayMessage);
      case NOTICE_DAY -> Optional.of(limitsOrStaleReports(notice, today));
      case WARNING_DAY, AFTER_NOTICE_DAY ->
          notice.reportsAreFresh() ? Optional.empty() : Optional.of(notice.staleReportsMessage());
      case NOTHING_DUE -> Optional.empty();
    };
  }

  private String limitsOrStaleReports(PevaRavaLimitNotice notice, LocalDate today) {
    return notice.reportsAreFresh()
        ? limitsMessage(today).orElseGet(notice::staleReportsMessage)
        : notice.staleReportsMessage();
  }

  private Optional<String> limitsMessage(LocalDate today) {
    return notices.currentWithLimits(today).map(PevaRavaLimitNotice::limitsMessage);
  }

  private void post(String message) {
    notificationService.sendMessage(message, INVESTMENT);
  }
}
