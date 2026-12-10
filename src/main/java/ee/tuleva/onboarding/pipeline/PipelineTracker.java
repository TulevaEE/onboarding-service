package ee.tuleva.onboarding.pipeline;

import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

@Component
public class PipelineTracker {

  private static final ThreadLocal<PipelineRun> CURRENT = new ThreadLocal<>();

  public PipelineRun start(PipelineRun.PipelineType type, String trigger) {
    return start(type, trigger, PipelineRun.TriggerSource.SCHEDULED);
  }

  public PipelineRun start(
      PipelineRun.PipelineType type, String trigger, PipelineRun.TriggerSource triggerSource) {
    var run = new PipelineRun(type, trigger, triggerSource);
    CURRENT.set(run);
    return run;
  }

  public void markChanged() {
    var run = CURRENT.get();
    if (run != null) {
      run.markChanged();
    }
  }

  public void markHealthNotificationFired() {
    var run = CURRENT.get();
    if (run != null) {
      run.markHealthNotificationFired();
    }
  }

  public void markEveryFundHeld() {
    var run = CURRENT.get();
    if (run != null) {
      run.markEveryFundHeld();
    }
  }

  public void stepStarted(String name) {
    var run = CURRENT.get();
    if (run != null) {
      run.stepStarted(name);
    }
  }

  public void stepCompleted(String name) {
    var run = CURRENT.get();
    if (run != null) {
      run.stepCompleted(name);
    }
  }

  public void stepCompleted(String name, String detail) {
    var run = CURRENT.get();
    if (run != null) {
      run.stepCompleted(name, detail);
    }
  }

  public void stepFailed(String name, @Nullable String error) {
    var run = CURRENT.get();
    if (run != null) {
      run.stepFailed(name, error);
    }
  }

  public void runningStepsAfterFailed(String stepName, @Nullable String error) {
    var run = CURRENT.get();
    if (run != null) {
      run.runningStepsAfterFailed(stepName, error);
    }
  }

  public @Nullable PipelineRun current() {
    return CURRENT.get();
  }

  public void clear() {
    CURRENT.remove();
  }
}
