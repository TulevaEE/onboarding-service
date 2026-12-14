package ee.tuleva.onboarding.pipeline;

import static ee.tuleva.onboarding.time.ClockHolder.clock;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import lombok.Getter;
import org.jspecify.annotations.Nullable;

@Getter
public class PipelineRun {

  private final PipelineType type;
  private final String trigger;
  private final TriggerSource triggerSource;
  private final Instant startedAt;
  private final List<StepResult> steps = new ArrayList<>();
  private boolean changed;
  private boolean healthNotificationFired;
  private boolean everyFundHeld;

  public PipelineRun(PipelineType type, String trigger) {
    this(type, trigger, TriggerSource.SCHEDULED);
  }

  public PipelineRun(PipelineType type, String trigger, TriggerSource triggerSource) {
    this.type = type;
    this.trigger = trigger;
    this.triggerSource = triggerSource;
    this.startedAt = clock().instant();
  }

  public enum PipelineType {
    IMPORT,
    NAV
  }

  public enum TriggerSource {
    SCHEDULED,
    SELF_HEAL,
    MANUAL
  }

  public void markChanged() {
    this.changed = true;
  }

  public void markHealthNotificationFired() {
    this.healthNotificationFired = true;
  }

  public void markEveryFundHeld() {
    this.everyFundHeld = true;
  }

  public void stepStarted(String name) {
    steps.removeIf(step -> step.name.equals(name));
    steps.add(new StepResult(name, clock().instant()));
  }

  public void stepCompleted(String name) {
    findStep(name).ifPresent(step -> step.complete(clock().instant()));
  }

  public void stepCompleted(String name, String detail) {
    findStep(name).ifPresent(step -> step.complete(clock().instant(), detail));
  }

  public void stepFailed(String name, @Nullable String error) {
    findStep(name).ifPresent(step -> step.fail(clock().instant(), error));
  }

  public void runningStepsFailed(@Nullable String error) {
    steps.stream()
        .filter(s -> s.status == StepStatus.RUNNING)
        .forEach(step -> step.fail(clock().instant(), error));
  }

  public boolean runningStepsAfterFailed(String stepName, @Nullable String error) {
    var leftRunning =
        findStep(stepName).stream()
            .flatMap(step -> steps.subList(steps.indexOf(step) + 1, steps.size()).stream())
            .filter(later -> later.status == StepStatus.RUNNING)
            .toList();
    leftRunning.forEach(step -> step.fail(clock().instant(), error));
    return !leftRunning.isEmpty();
  }

  public Duration totalDuration() {
    return Duration.between(startedAt, clock().instant());
  }

  public boolean hasFailure() {
    return steps.stream().anyMatch(s -> s.status == StepStatus.FAILED);
  }

  public Optional<StepResult> firstFailure() {
    return steps.stream().filter(s -> s.status == StepStatus.FAILED).findFirst();
  }

  public Optional<StepResult> firstFailureOtherThan(String stepName) {
    return steps.stream()
        .filter(s -> s.status == StepStatus.FAILED && !s.name.equals(stepName))
        .findFirst();
  }

  private Optional<StepResult> findStep(String name) {
    return steps.stream().filter(s -> s.name.equals(name)).findFirst();
  }

  public enum StepStatus {
    RUNNING,
    COMPLETED,
    FAILED
  }

  @Getter
  public static class StepResult {
    private final String name;
    private final Instant startedAt;
    @Nullable private Instant completedAt;
    private StepStatus status;
    @Nullable private String error;
    @Nullable private String detail;

    StepResult(String name, Instant startedAt) {
      this.name = name;
      this.startedAt = startedAt;
      this.status = StepStatus.RUNNING;
    }

    void complete(Instant at) {
      this.completedAt = at;
      this.status = StepStatus.COMPLETED;
    }

    void complete(Instant at, String detail) {
      this.completedAt = at;
      this.status = StepStatus.COMPLETED;
      this.detail = detail;
    }

    void fail(Instant at, @Nullable String error) {
      this.completedAt = at;
      this.status = StepStatus.FAILED;
      this.error = error;
    }

    public Duration duration() {
      if (completedAt == null) {
        return Duration.ZERO;
      }
      return Duration.between(startedAt, completedAt);
    }
  }
}
