package ee.tuleva.onboarding.pipeline;

import static ee.tuleva.onboarding.pipeline.PipelineRun.TriggerSource.MANUAL;
import static ee.tuleva.onboarding.pipeline.PipelineRun.TriggerSource.SCHEDULED;
import static java.util.Objects.requireNonNull;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.BDDMockito.then;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class PipelineRunnerTest {

  private final PipelineTracker tracker = new PipelineTracker();
  private PipelineRun running;

  @Mock PipelineNotifier notifier;

  @AfterEach
  void clearTheTracker() {
    tracker.clear();
  }

  private PipelineRunner runner() {
    return new PipelineRunner(tracker, notifier);
  }

  @Test
  void aScheduledImportPostsItsPipelineAndClearsIt() {
    runner().runScheduledImport("cron:15:00", () -> stepCompletes(PipelineStep.REPORT_IMPORT));

    then(notifier).should().sendCompleted(running);
    assertThat(running)
        .extracting(PipelineRun::getTrigger, PipelineRun::getTriggerSource)
        .containsExactly("cron:15:00", SCHEDULED);
    assertThat(tracker.current()).isNull();
  }

  @Test
  void aScheduledImportWhoseChainThrowsPostsTheStepsItLeftRunningAsFailed() {
    assertThatThrownBy(
            () ->
                runner()
                    .runScheduledImport(
                        "cron:15:00",
                        () -> {
                          stepStarts(PipelineStep.FEE_ACCRUAL_SYNC);
                          throw new IllegalStateException("sync failed");
                        }))
        .isInstanceOf(IllegalStateException.class);

    then(notifier).should().sendCompleted(running);
    assertThat(running.getSteps())
        .extracting(PipelineRun.StepResult::getName, PipelineRun.StepResult::getStatus)
        .containsExactly(tuple(PipelineStep.FEE_ACCRUAL_SYNC, PipelineRun.StepStatus.FAILED));
    assertThat(tracker.current()).isNull();
  }

  @Test
  void aRerunWhoseStepFailedPostsItsManualPipelineAndThenFails() {
    assertThatThrownBy(
            () ->
                runner()
                    .rerunImport("ReportImportJob", () -> stepFails(PipelineStep.POSITION_IMPORT)))
        .isInstanceOf(IllegalStateException.class);

    then(notifier).should().sendCompleted(running);
    assertThat(running)
        .extracting(PipelineRun::getTrigger, PipelineRun::getTriggerSource)
        .containsExactly("ReportImportJob", MANUAL);
    assertThat(tracker.current()).isNull();
  }

  @Test
  void aRerunFailedByAStepLeavesTheOtherRunningStepsAsTheyWere() {
    assertThatThrownBy(
            () ->
                runner()
                    .rerunImport(
                        "ReportImportJob",
                        () -> {
                          stepStarts(PipelineStep.REPORT_IMPORT);
                          stepFails(PipelineStep.POSITION_IMPORT);
                        }))
        .isInstanceOf(IllegalStateException.class);

    assertThat(running.getSteps())
        .extracting(PipelineRun.StepResult::getName, PipelineRun.StepResult::getStatus)
        .containsExactly(
            tuple(PipelineStep.REPORT_IMPORT, PipelineRun.StepStatus.RUNNING),
            tuple(PipelineStep.POSITION_IMPORT, PipelineRun.StepStatus.FAILED));
  }

  @Test
  void aRerunWhoseOnlyFailureIsAHealthCheckBlockCompletes() {
    runner().rerunImport("FundPositionImportJob", () -> stepFails(PipelineStep.HEALTH_CHECK));

    then(notifier).should().sendCompleted(running);
  }

  @Test
  void aRerunWithoutAFailedStepCompletes() {
    runner()
        .rerunImport("FundPositionImportJob", () -> stepCompletes(PipelineStep.POSITION_IMPORT));

    then(notifier).should().sendCompleted(running);
  }

  private void stepStarts(String step) {
    running = requireNonNull(tracker.current());
    tracker.stepStarted(step);
  }

  private void stepCompletes(String step) {
    stepStarts(step);
    tracker.stepCompleted(step);
  }

  private void stepFails(String step) {
    stepStarts(step);
    tracker.stepFailed(step, "crashed");
  }
}
