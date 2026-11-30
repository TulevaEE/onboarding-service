package ee.tuleva.onboarding.investment.fees.instrument;

import static ee.tuleva.onboarding.pipeline.PipelineRun.PipelineType.IMPORT;
import static ee.tuleva.onboarding.pipeline.PipelineRun.StepStatus.COMPLETED;
import static ee.tuleva.onboarding.pipeline.PipelineRun.StepStatus.FAILED;
import static ee.tuleva.onboarding.pipeline.PipelineStep.INSTRUMENT_FEE_ACCRUAL;
import static java.time.ZoneOffset.UTC;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.BDDMockito.given;

import ee.tuleva.onboarding.investment.event.FeeAccrualPositionsSynced;
import ee.tuleva.onboarding.investment.event.JobBusyException;
import ee.tuleva.onboarding.investment.event.RunInstrumentFeeAccrualBackfillRequested;
import ee.tuleva.onboarding.investment.event.RunInstrumentFeeAccrualRequested;
import ee.tuleva.onboarding.pipeline.PipelineRun;
import ee.tuleva.onboarding.pipeline.PipelineTracker;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.TreeSet;
import net.javacrumbs.shedlock.core.LockConfiguration;
import net.javacrumbs.shedlock.core.LockProvider;
import net.javacrumbs.shedlock.core.SimpleLock;
import net.javacrumbs.shedlock.spring.annotation.EnableSchedulerLock;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.context.annotation.Configuration;

class InstrumentFeeAccrualJobTest {

  private final InstrumentFeeAccrualService service =
      Mockito.mock(InstrumentFeeAccrualService.class);
  private final RecordingLockProvider lockProvider = new RecordingLockProvider();
  private final PipelineTracker pipelineTracker = new PipelineTracker();

  @Test
  void afterTheManagementFeeSyncTheImportPipelineAccruesTheRecentDaysUnderTheSameLock() {
    given(service.accrueTheRecentDays())
        .willReturn(
            new AccrualRun(
                List.of(LocalDate.of(2026, 11, 28), LocalDate.of(2026, 11, 29)),
                List.of(),
                new TreeSet<>()));

    var pipeline = importPipelineAfterTheManagementFeeSync();

    assertThat(lockProvider.lockNames).containsExactly("InstrumentFeeAccrualJob");
    assertThat(pipeline.getSteps())
        .singleElement()
        .satisfies(
            step -> {
              assertThat(step.getName()).isEqualTo(INSTRUMENT_FEE_ACCRUAL);
              assertThat(step.getStatus()).isEqualTo(COMPLETED);
              assertThat(step.getDetail()).isEqualTo("2 days accrued");
            });
  }

  @Test
  void aDayTheImportPipelineCouldNotAccrueFailsItsStepNamingTheDay() {
    given(service.accrueTheRecentDays())
        .willReturn(
            new AccrualRun(
                List.of(LocalDate.of(2026, 11, 28)),
                List.of(LocalDate.of(2026, 11, 29)),
                new TreeSet<>()));

    var pipeline = importPipelineAfterTheManagementFeeSync();

    assertThat(pipeline.getSteps())
        .singleElement()
        .satisfies(
            step -> {
              assertThat(step.getName()).isEqualTo(INSTRUMENT_FEE_ACCRUAL);
              assertThat(step.getStatus()).isEqualTo(FAILED);
              assertThat(step.getError())
                  .isEqualTo("Instrument fee accrual failed: days=[2026-11-29]");
            });
  }

  @Test
  void anAccrualThatThrowsInTheImportPipelineFailsItsStepWithoutStoppingTheImport() {
    given(service.accrueTheRecentDays()).willThrow(new IllegalStateException("database down"));

    var pipeline = importPipelineAfterTheManagementFeeSync();

    assertThat(pipeline.getSteps())
        .singleElement()
        .satisfies(step -> assertThat(step.getStatus()).isEqualTo(FAILED));
  }

  @Test
  void anAccrualAlreadyRunningFailsTheImportPipelinesStepWithoutStoppingTheImport() {
    lockProvider.available = false;

    var pipeline = importPipelineAfterTheManagementFeeSync();

    assertThat(pipeline.getSteps())
        .singleElement()
        .satisfies(step -> assertThat(step.getStatus()).isEqualTo(FAILED));
    Mockito.verifyNoInteractions(service);
  }

  private PipelineRun importPipelineAfterTheManagementFeeSync() {
    var pipeline = pipelineTracker.start(IMPORT, "Import");
    try (var context = lockedContext()) {
      context.publishEvent(new FeeAccrualPositionsSynced());
    } finally {
      pipelineTracker.clear();
    }
    return pipeline;
  }

  @Test
  void theScheduledRunRecalculatesTheRecentDaysUnderItsLock() {
    try (var context = lockedContext()) {
      context.getBean(InstrumentFeeAccrualJob.class).accrueTheRecentDays();
    }

    assertThat(lockProvider.lockNames).containsExactly("InstrumentFeeAccrualJob");
    Mockito.verify(service).accrueTheRecentDays();
  }

  @Test
  void anAdHocRequestRecalculatesTheRecentDaysUnderTheSameLock() {
    given(service.accrueTheRecentDays()).willReturn(everyDayAccrued());

    try (var context = lockedContext()) {
      context.publishEvent(new RunInstrumentFeeAccrualRequested());
    }

    assertThat(lockProvider.lockNames).containsExactly("InstrumentFeeAccrualJob");
    Mockito.verify(service).accrueTheRecentDays();
  }

  @Test
  void anAdHocRequestWithADayItCouldNotAccrueFailsItsTriggerAfterAccruingTheOtherDays() {
    given(service.accrueTheRecentDays()).willReturn(oneDayFailed());

    try (var context = lockedContext()) {
      assertThatThrownBy(() -> context.publishEvent(new RunInstrumentFeeAccrualRequested()))
          .isInstanceOf(IllegalStateException.class);
    }

    Mockito.verify(service).accrueTheRecentDays();
  }

  @Test
  void aBackfillRequestAccruesEveryDayFromItsFirstDayUnderTheSameLock() {
    var firstDay = LocalDate.of(2026, 3, 1);
    given(service.accrueSince(firstDay)).willReturn(everyDayAccrued());

    try (var context = lockedContext()) {
      context.publishEvent(new RunInstrumentFeeAccrualBackfillRequested(firstDay));
    }

    assertThat(lockProvider.lockNames).containsExactly("InstrumentFeeAccrualJob");
    Mockito.verify(service).accrueSince(firstDay);
  }

  @Test
  void aBackfillWithADayItCouldNotAccrueFailsItsTriggerAfterAccruingTheOtherDays() {
    var firstDay = LocalDate.of(2026, 3, 1);
    given(service.accrueSince(firstDay)).willReturn(oneDayFailed());

    try (var context = lockedContext()) {
      assertThatThrownBy(
              () -> context.publishEvent(new RunInstrumentFeeAccrualBackfillRequested(firstDay)))
          .isInstanceOf(IllegalStateException.class);
    }

    Mockito.verify(service).accrueSince(firstDay);
  }

  private static AccrualRun everyDayAccrued() {
    return new AccrualRun(List.of(LocalDate.of(2026, 3, 1)), List.of(), new TreeSet<>());
  }

  private static AccrualRun oneDayFailed() {
    return new AccrualRun(
        List.of(LocalDate.of(2026, 3, 1)), List.of(LocalDate.of(2026, 3, 2)), new TreeSet<>());
  }

  @Test
  void aBackfillAskedForWhileTheLockIsHeldIsBusySoItsTriggerWaitsForTheNextPoll() {
    lockProvider.available = false;

    try (var context = lockedContext()) {
      assertThatThrownBy(
              () ->
                  context.publishEvent(
                      new RunInstrumentFeeAccrualBackfillRequested(LocalDate.of(2026, 3, 1))))
          .isInstanceOf(JobBusyException.class);
    }

    Mockito.verifyNoInteractions(service);
  }

  @Test
  void aRecalculationAskedForWhileTheLockIsHeldIsBusyToo() {
    lockProvider.available = false;

    try (var context = lockedContext()) {
      assertThatThrownBy(() -> context.publishEvent(new RunInstrumentFeeAccrualRequested()))
          .isInstanceOf(JobBusyException.class);
    }

    Mockito.verifyNoInteractions(service);
  }

  private AnnotationConfigApplicationContext lockedContext() {
    var context = new AnnotationConfigApplicationContext();
    context.getEnvironment().setActiveProfiles("production");
    context.registerBean(LockProvider.class, () -> lockProvider);
    context.registerBean(
        Clock.class, () -> Clock.fixed(Instant.parse("2026-11-23T18:00:00Z"), UTC));
    context.registerBean(InstrumentFeeAccrualService.class, () -> service);
    context.registerBean(PipelineTracker.class, () -> pipelineTracker);
    context.register(SchedulerLockOnly.class, InstrumentFeeAccrualJob.class);
    context.refresh();
    return context;
  }

  @Configuration
  @EnableSchedulerLock(defaultLockAtMostFor = "PT10M")
  static class SchedulerLockOnly {}

  private static class RecordingLockProvider implements LockProvider {
    private final List<String> lockNames = new ArrayList<>();
    private boolean available = true;

    @Override
    public Optional<SimpleLock> lock(LockConfiguration lockConfiguration) {
      lockNames.add(lockConfiguration.getName());
      return available ? Optional.of(() -> {}) : Optional.empty();
    }
  }
}
