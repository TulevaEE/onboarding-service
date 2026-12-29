package ee.tuleva.onboarding.savings.fund.nav;

import static ee.tuleva.onboarding.tulevafund.TulevaFund.TKF100;
import static ee.tuleva.onboarding.tulevafund.TulevaFund.TUK00;
import static ee.tuleva.onboarding.tulevafund.TulevaFund.TUK75;
import static ee.tuleva.onboarding.tulevafund.TulevaFund.TUV100;

import ee.tuleva.onboarding.deadline.PublicHolidays;
import ee.tuleva.onboarding.tulevafund.TulevaFund;
import java.time.Clock;
import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.List;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.annotation.Profile;
import org.springframework.context.event.EventListener;
import org.springframework.scheduling.TaskScheduler;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Slf4j
@Component
@RequiredArgsConstructor
@Profile({"production", "staging"})
public class NavSelfHealJob {

  private static final ZoneId TALLINN = ZoneId.of("Europe/Tallinn");
  private static final Duration STARTUP_DELAY = Duration.ofSeconds(10);

  private final NavReportRepository navReportRepository;
  private final NavCalculationJob navCalculationJob;
  private final PublicHolidays publicHolidays;
  private final Clock clock;
  private final TaskScheduler taskScheduler;

  private record NavPipeline(TulevaFund trigger, List<TulevaFund> funds) {}

  private List<NavPipeline> pipelinesPensionikeskusRelayedFirst() {
    return List.of(
        new NavPipeline(TUK75, List.of(TUK75)),
        new NavPipeline(TUK00, List.of(TUK00)),
        new NavPipeline(TUV100, List.of(TUV100)),
        new NavPipeline(TKF100, List.of(TKF100)));
  }

  @Scheduled(cron = "0 6/5 11 * * MON-FRI", zone = "Europe/Tallinn")
  @SchedulerLock(name = "NavSelfHealRetry_pillar2", lockAtMostFor = "4m", lockAtLeastFor = "1m")
  public void scheduledPillar2Retry() {
    healIfNeeded();
  }

  @Scheduled(cron = "0 25/5 15 * * MON-FRI", zone = "Europe/Tallinn")
  @SchedulerLock(
      name = "NavSelfHealRetry_savingsPillar3",
      lockAtMostFor = "4m",
      lockAtLeastFor = "1m")
  public void scheduledSavingsPillar3Retry() {
    healIfNeeded();
  }

  @Scheduled(cron = "0 0/15 12-17 * * MON-FRI", zone = "Europe/Tallinn")
  @SchedulerLock(name = "NavSelfHealRetry_tail", lockAtMostFor = "4m", lockAtLeastFor = "1m")
  public void scheduledTailRetry() {
    healIfNeeded();
  }

  @EventListener(ApplicationReadyEvent.class)
  public void onApplicationReady() {
    taskScheduler.schedule(this::runDeferredStartupHeal, clock.instant().plus(STARTUP_DELAY));
  }

  private void runDeferredStartupHeal() {
    try {
      healIfNeeded();
    } catch (Exception e) {
      log.error("Deferred startup NAV self-heal failed", e);
    }
  }

  void healIfNeeded() {
    ZonedDateTime nowTallinn = ZonedDateTime.now(clock).withZoneSameInstant(TALLINN);
    LocalDate today = nowTallinn.toLocalDate();

    if (!publicHolidays.isWorkingDay(today)) {
      log.debug("NavSelfHealJob: skipping non-working day: date={}", today);
      return;
    }

    LocalTime now = nowTallinn.toLocalTime();
    OnePriceRefresh prices = navCalculationJob.onePriceRefresh();
    pipelinesPensionikeskusRelayedFirst()
        .forEach(pipeline -> healWithoutStoppingTheNextPipeline(pipeline, today, now, prices));
  }

  private void healWithoutStoppingTheNextPipeline(
      NavPipeline pipeline, LocalDate today, LocalTime now, OnePriceRefresh prices) {
    try {
      healPipelineIfNeeded(pipeline, today, now, prices);
    } catch (RuntimeException e) {
      log.error(
          "NavSelfHealJob: recovery failed, continuing with the next pipeline: trigger={},"
              + " date={}, error={}",
          pipeline.trigger(),
          today,
          e.getMessage(),
          e);
    }
  }

  private void healPipelineIfNeeded(
      NavPipeline pipeline, LocalDate today, LocalTime now, OnePriceRefresh prices) {
    if (now.isBefore(pipeline.trigger().getNavCutoffTime())) {
      log.debug(
          "NavSelfHealJob: skipping pipeline before cutoff: trigger={}, cutoff={}, now={}",
          pipeline.trigger(),
          pipeline.trigger().getNavCutoffTime(),
          now);
      return;
    }
    List<TulevaFund> missingFunds =
        pipeline.funds().stream()
            .filter(TulevaFund::hasNavCalculation)
            .filter(fund -> isNavMissingForToday(fund, today))
            .toList();
    if (missingFunds.isEmpty()) {
      log.debug(
          "NavSelfHealJob: pipeline already published: trigger={}, funds={}, date={}",
          pipeline.trigger(),
          pipeline.funds(),
          today);
      return;
    }
    log.warn(
        "NavSelfHealJob: NAV missing, triggering recovery pipeline: trigger={}, missingFunds={}, totalFundsInPipeline={}, date={}, now={}",
        pipeline.trigger(),
        missingFunds,
        pipeline.funds(),
        today,
        now);
    navCalculationJob.recoverPipeline(pipeline.trigger(), pipeline.funds(), prices);
    log.info(
        "NavSelfHealJob: recovery pipeline invoked: trigger={}, date={}",
        pipeline.trigger(),
        today);
  }

  private boolean isNavMissingForToday(TulevaFund fund, LocalDate today) {
    LocalDate expectedNavDate =
        NavCalculationService.expectedPositionReportDate(fund, today, publicHolidays);
    return !navReportRepository.existsPublishedByNavDateAndFundCode(
        expectedNavDate, fund.getCode());
  }
}
