package ee.tuleva.onboarding.pipeline;

import static ee.tuleva.onboarding.pipeline.PipelineRun.PipelineType.IMPORT;
import static ee.tuleva.onboarding.pipeline.PipelineRun.TriggerSource.MANUAL;
import static ee.tuleva.onboarding.pipeline.PipelineRun.TriggerSource.SCHEDULED;

import java.util.Objects;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
public class PipelineRunner {

  private final PipelineTracker tracker;
  private final PipelineNotifier notifier;

  public void runScheduledImport(String trigger, Runnable chain) {
    run(tracker.start(IMPORT, trigger, SCHEDULED), chain);
  }

  public void rerunImport(String jobName, Runnable chain) {
    var pipeline = tracker.start(IMPORT, jobName, MANUAL);
    run(pipeline, chain);
    failIfAStepOtherThanTheHealthCheckFailed(pipeline);
  }

  private void run(PipelineRun pipeline, Runnable chain) {
    try {
      chain.run();
    } catch (RuntimeException e) {
      pipeline.runningStepsFailed(Objects.requireNonNullElse(e.getMessage(), e.toString()));
      throw e;
    } finally {
      notifier.sendCompleted(pipeline);
      tracker.clear();
    }
  }

  private static void failIfAStepOtherThanTheHealthCheckFailed(PipelineRun pipeline) {
    pipeline
        .firstFailureOtherThan(PipelineStep.HEALTH_CHECK)
        .ifPresent(
            failed -> {
              throw new IllegalStateException(
                  "Pipeline step failed: trigger=%s, step=%s, error=%s"
                      .formatted(pipeline.getTrigger(), failed.getName(), failed.getError()));
            });
  }
}
