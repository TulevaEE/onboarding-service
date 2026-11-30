package ee.tuleva.onboarding.investment.fees.instrument;

import static ee.tuleva.onboarding.investment.JobRunSchedule.INSTRUMENT_FEE_ACCRUAL;
import static ee.tuleva.onboarding.investment.JobRunSchedule.TIMEZONE;

import ee.tuleva.onboarding.investment.event.FeeAccrualPositionsSynced;
import ee.tuleva.onboarding.investment.event.JobBusyException;
import ee.tuleva.onboarding.investment.event.RunInstrumentFeeAccrualBackfillRequested;
import ee.tuleva.onboarding.investment.event.RunInstrumentFeeAccrualRequested;
import ee.tuleva.onboarding.pipeline.PipelineStep;
import ee.tuleva.onboarding.pipeline.PipelineTracker;
import java.time.Clock;
import java.time.Duration;
import java.util.function.Supplier;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import net.javacrumbs.shedlock.core.LockConfiguration;
import net.javacrumbs.shedlock.core.LockProvider;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.springframework.context.annotation.Profile;
import org.springframework.context.event.EventListener;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Slf4j
@Component
@RequiredArgsConstructor
@Profile({"production", "staging"})
public class InstrumentFeeAccrualJob {

  private static final String LOCK = "InstrumentFeeAccrualJob";
  private static final String LOCK_AT_MOST_FOR = "PT2H";
  private static final String PIPELINE_STEP = PipelineStep.INSTRUMENT_FEE_ACCRUAL;

  private final InstrumentFeeAccrualService service;
  private final LockProvider lockProvider;
  private final Clock clock;
  private final PipelineTracker pipelineTracker;

  @Scheduled(cron = INSTRUMENT_FEE_ACCRUAL, zone = TIMEZONE)
  @SchedulerLock(name = LOCK, lockAtMostFor = LOCK_AT_MOST_FOR, lockAtLeastFor = "PT1M")
  void accrueTheRecentDays() {
    service.accrueTheRecentDays();
  }

  @EventListener(RunInstrumentFeeAccrualRequested.class)
  void onAccrualRequested() {
    failTheTriggerUnlessEveryDayAccrued(underTheLock(service::accrueTheRecentDays));
  }

  @EventListener
  void onBackfillRequested(RunInstrumentFeeAccrualBackfillRequested request) {
    failTheTriggerUnlessEveryDayAccrued(
        underTheLock(() -> service.accrueSince(request.firstDay())));
  }

  private static void failTheTriggerUnlessEveryDayAccrued(AccrualRun run) {
    if (!run.everyDayAccrued()) {
      throw new IllegalStateException(
          "Instrument fee accrual failed: failedDays="
              + run.failedDays()
              + ", accruedDays="
              + run.accruedDays().size());
    }
  }

  @EventListener(FeeAccrualPositionsSynced.class)
  void onFeeAccrualPositionsSynced() {
    pipelineTracker.stepStarted(PIPELINE_STEP);
    try {
      var run = underTheLock(service::accrueTheRecentDays);
      if (run.everyDayAccrued()) {
        pipelineTracker.stepCompleted(
            PIPELINE_STEP, "%d days accrued".formatted(run.accruedDays().size()));
      } else {
        pipelineTracker.stepFailed(
            PIPELINE_STEP, "Instrument fee accrual failed: days=" + run.failedDays());
      }
    } catch (RuntimeException e) {
      log.error("Instrument fee accrual failed in the import pipeline, the import goes on", e);
      pipelineTracker.stepFailed(PIPELINE_STEP, e.getMessage());
    }
  }

  private AccrualRun underTheLock(Supplier<AccrualRun> run) {
    var lock =
        lockProvider
            .lock(
                new LockConfiguration(
                    clock.instant(), LOCK, Duration.parse(LOCK_AT_MOST_FOR), Duration.ZERO))
            .orElseThrow(
                () ->
                    new JobBusyException(
                        "Instrument fee accrual already running: lockName=" + LOCK));
    try {
      return run.get();
    } finally {
      lock.unlock();
    }
  }
}
