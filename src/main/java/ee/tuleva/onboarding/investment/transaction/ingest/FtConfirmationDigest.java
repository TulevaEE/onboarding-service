package ee.tuleva.onboarding.investment.transaction.ingest;

import static ee.tuleva.onboarding.notification.OperationsNotificationService.Channel.INVESTMENT;
import static java.util.function.Function.identity;
import static java.util.stream.Collectors.toMap;

import ee.tuleva.onboarding.notification.OperationsNotificationService;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.NullMarked;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

@NullMarked
@Slf4j
@Component
class FtConfirmationDigest {

  private final OperationsNotificationService notificationService;
  private final FtConfirmationAuditRecorder auditRecorder;
  private final boolean registryAuthoritative;

  FtConfirmationDigest(
      OperationsNotificationService notificationService,
      FtConfirmationAuditRecorder auditRecorder,
      @Value("${transaction-registry.ft-confirmation.registry-authoritative:false}")
          boolean registryAuthoritative) {
    this.notificationService = notificationService;
    this.auditRecorder = auditRecorder;
    this.registryAuthoritative = registryAuthoritative;
  }

  void publish(List<FtCheckOutcome> outcomes) {
    if (!registryAuthoritative) {
      return;
    }
    List<FtCheckOutcome> unalerted =
        oncePerCheckedTrade(outcomes).stream()
            .filter(outcome -> !auditRecorder.alreadyAlerted(outcome))
            .toList();
    if (unalerted.isEmpty()) {
      return;
    }
    if (!send(buildMessage(unalerted))) {
      return;
    }
    unalerted.forEach(auditRecorder::recordAlerted);
  }

  private static Collection<FtCheckOutcome> oncePerCheckedTrade(List<FtCheckOutcome> outcomes) {
    return outcomes.stream()
        .filter(outcome -> outcome.result().isActionable())
        .collect(
            toMap(
                outcome -> List.of(outcome.auditKey(), outcome.result()),
                identity(),
                FtConfirmationDigest::namingBothConfirmations,
                LinkedHashMap::new))
        .values();
  }

  private static FtCheckOutcome namingBothConfirmations(FtCheckOutcome first, FtCheckOutcome copy) {
    return first instanceof FtConfirmationOutcome original
            && copy instanceof FtConfirmationOutcome resent
        ? original.withAllocationIdsOf(resent)
        : first;
  }

  private boolean send(String message) {
    try {
      notificationService.sendMessage(message, INVESTMENT);
      return true;
    } catch (RuntimeException e) {
      log.error("Failed to send FT confirmation digest to Slack: error={}", e.getMessage(), e);
      return false;
    }
  }

  private static String buildMessage(List<FtCheckOutcome> actionable) {
    StringBuilder message = new StringBuilder();
    message
        .append("FT confirmation check: ")
        .append(actionable.size())
        .append(" issue(s) need attention");
    actionable.forEach(outcome -> message.append('\n').append(outcome.describe()));
    actionable.stream()
        .flatMap(outcome -> outcome.nextSteps().stream())
        .distinct()
        .forEach(step -> message.append("\nNext: ").append(step));
    return message.toString();
  }
}
