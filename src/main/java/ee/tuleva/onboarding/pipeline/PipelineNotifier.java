package ee.tuleva.onboarding.pipeline;

import static ee.tuleva.onboarding.notification.OperationsNotificationService.Channel.INVESTMENT;

import ee.tuleva.onboarding.notification.OperationsNotificationService;
import java.time.Duration;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

@Slf4j
@Component
@RequiredArgsConstructor
public class PipelineNotifier {

  private final OperationsNotificationService notificationService;

  public void sendCompleted(@Nullable PipelineRun pipeline) {
    if (pipeline == null) {
      log.error("No current pipeline run to send a completion notification for");
      return;
    }
    try {
      if (pipeline.hasFailure()) {
        sendFailure(pipeline);
      } else if (isASelfHealRetryThatLeftEveryFundHeld(pipeline)) {
        log.info(
            "Self-heal NAV run left every fund held, the held NAV's own message is the reminder: trigger={}",
            pipeline.getTrigger());
      } else if (pipeline.isChanged() || pipeline.getType() == PipelineRun.PipelineType.NAV) {
        sendSuccess(pipeline);
      }
    } catch (Exception e) {
      log.error("Failed to send pipeline notification", e);
    }
  }

  private static boolean isASelfHealRetryThatLeftEveryFundHeld(PipelineRun pipeline) {
    return pipeline.getType() == PipelineRun.PipelineType.NAV
        && pipeline.getTriggerSource() == PipelineRun.TriggerSource.SELF_HEAL
        && pipeline.isEveryFundHeld();
  }

  private void sendSuccess(PipelineRun pipeline) {
    var stepDetails =
        pipeline.getSteps().stream()
            .map(this::formatStepCompact)
            .collect(Collectors.joining(" → "));

    var label = pipelineLabel(pipeline);
    var message =
        "✅ %s pipeline%s (%s) — %s"
            .formatted(
                label,
                triggerSourceTag(pipeline),
                formatDuration(pipeline.totalDuration()),
                stepDetails);

    notificationService.sendMessage(message, INVESTMENT);
  }

  private void sendFailure(PipelineRun pipeline) {
    if (isDuplicateHealthCheckBlock(pipeline)) {
      return;
    }
    var steps = resolveSteps(pipeline);
    var message = new StringBuilder();
    message.append(
        "❌ %s PIPELINE%s FAILED\n".formatted(pipelineLabel(pipeline), triggerSourceTag(pipeline)));

    Set<String> completedStepNames =
        pipeline.getSteps().stream()
            .map(PipelineRun.StepResult::getName)
            .collect(Collectors.toSet());

    for (var step : pipeline.getSteps()) {
      message.append("\n").append(formatStep(step));
    }

    for (var stepName : stepsFromWhereItStarted(pipeline, steps)) {
      if (!completedStepNames.contains(stepName)) {
        message.append("\n⏭\uFE0F %s (skipped)".formatted(stepName));
      }
    }

    var failed = pipeline.firstFailure().orElseThrow();
    message
        .append(stoppedTheChain(pipeline, steps) ? "\n\nChain stopped. " : "\n\n")
        .append(RetriggerHint.forFailedStep(pipeline, failed.getName()));

    notificationService.sendMessage(message.toString(), INVESTMENT);
  }

  private static boolean stoppedTheChain(PipelineRun pipeline, List<String> steps) {
    var lastRan = pipeline.getSteps().getLast();
    return lastRan.getStatus() != PipelineRun.StepStatus.COMPLETED
        && !lastRan.getName().equals(steps.getLast());
  }

  private static List<String> stepsFromWhereItStarted(PipelineRun pipeline, List<String> steps) {
    var firstRan = steps.indexOf(pipeline.getSteps().getFirst().getName());
    return steps.subList(Math.max(firstRan, 0), steps.size());
  }

  private boolean isDuplicateHealthCheckBlock(PipelineRun pipeline) {
    if (pipeline.isHealthNotificationFired()) {
      return false;
    }
    var failures =
        pipeline.getSteps().stream()
            .filter(s -> s.getStatus() == PipelineRun.StepStatus.FAILED)
            .toList();
    return !failures.isEmpty()
        && failures.stream().allMatch(s -> s.getName().equals(PipelineStep.HEALTH_CHECK));
  }

  private String pipelineLabel(PipelineRun pipeline) {
    return switch (pipeline.getType()) {
      case IMPORT -> "Import";
      case NAV -> pipeline.getTrigger();
    };
  }

  private String triggerSourceTag(PipelineRun pipeline) {
    return switch (pipeline.getTriggerSource()) {
      case SCHEDULED -> "";
      case SELF_HEAL -> " [self-heal]";
      case MANUAL -> " [manual]";
    };
  }

  private List<String> resolveSteps(PipelineRun pipeline) {
    return switch (pipeline.getType()) {
      case NAV -> PipelineStep.NAV_PIPELINE;
      case IMPORT -> PipelineStep.IMPORT_PIPELINE;
    };
  }

  private String formatStepCompact(PipelineRun.StepResult step) {
    var duration = formatDuration(step.duration());
    if (step.getDetail() != null) {
      return "%s (%s, %s)".formatted(step.getName(), duration, step.getDetail());
    }
    return "%s (%s)".formatted(step.getName(), duration);
  }

  private String formatStep(PipelineRun.StepResult step) {
    return switch (step.getStatus()) {
      case COMPLETED -> "✅ %s (%s)".formatted(step.getName(), formatDuration(step.duration()));
      case FAILED ->
          "❌ %s FAILED (%s)\n     %s"
              .formatted(step.getName(), formatDuration(step.duration()), step.getError());
      case RUNNING -> "\uD83D\uDD04 %s...".formatted(step.getName());
    };
  }

  private String formatDuration(Duration duration) {
    long totalSeconds = duration.toSeconds();
    if (totalSeconds < 60) {
      return "%ds".formatted(totalSeconds);
    }
    long minutes = totalSeconds / 60;
    long seconds = totalSeconds % 60;
    return "%dm %ds".formatted(minutes, seconds);
  }
}
