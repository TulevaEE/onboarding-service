package ee.tuleva.onboarding.savings.fund.redemption;

import static ee.tuleva.onboarding.notification.OperationsNotificationService.Channel.AML;
import static ee.tuleva.onboarding.savings.fund.redemption.RedemptionHoldService.SYSTEM;
import static ee.tuleva.onboarding.savings.fund.redemption.RedemptionRequest.Status.FROZEN;

import ee.tuleva.onboarding.notification.OperationsNotificationService;
import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

@Component
@Slf4j
@RequiredArgsConstructor
class RedemptionHoldNotifier {

  private final OperationsNotificationService notificationService;

  @Value("${aml-service.url}")
  private final String amlAppUrl;

  boolean notifyHold(RedemptionRequest request) {
    return request.getStatus() == FROZEN ? notifyFrozen(request) : notifyPayoutHold(request);
  }

  boolean notifyFrozen(RedemptionRequest request) {
    return send(
        ("AML: SANCTIONS HIT, redemption frozen: id=%s, amount=%s EUR. "
                + "The order is not executed until released: POST /admin/redemptions/%s/release")
            .formatted(
                request.getId(), request.getRequestedAmount().toPlainString(), request.getId()));
  }

  boolean notifyPayoutHold(RedemptionRequest request) {
    return send(
        ("AML: redemption will be executed but the payout is held for review: %s."
                + " Vabasta AML rakenduses: %s")
            .formatted(payoutHoldDetails(request), amlAppUrl));
  }

  private static String payoutHoldDetails(RedemptionRequest request) {
    String details =
        "id=%s, amount=%s EUR, reasons=%s"
            .formatted(
                request.getId(),
                request.getRequestedAmount().toPlainString(),
                request.getHoldReasons());
    return systemHoldComment(request).map(comment -> details + ", " + comment).orElse(details);
  }

  private static Optional<String> systemHoldComment(RedemptionRequest request) {
    return Optional.ofNullable(request.getHoldComment())
        .filter(comment -> SYSTEM.equals(request.getHeldBy()));
  }

  boolean notifyPayoutHeldAtPricing(RedemptionRequest request) {
    return send(
        "AML: redemption priced, payout held for review: id=%s, cashAmount=%s EUR, NAV=%s"
            .formatted(request.getId(), request.getCashAmount(), request.getNavPerUnit()));
  }

  boolean notifyReleased(UUID requestId) {
    return send("AML: redemption released: id=%s".formatted(requestId));
  }

  boolean notifyPayoutNotCompleted(UUID requestId) {
    return send(
        ("AML: redemption released, but its payout did not complete: id=%s. Check its error and"
                + " whether the bank received it before any retry:"
                + " POST /admin/redemptions/%s/retry-payout")
            .formatted(requestId, requestId));
  }

  boolean notifyReleaseNotApplied(UUID requestId, long releaseId) {
    return send(
        ("AML: a redemption release from the AML app failed on two polls in a row and is"
                + " retried every 5 minutes: id=%s, releaseId=%s. Check the error log.")
            .formatted(requestId, releaseId));
  }

  private boolean send(String message) {
    try {
      notificationService.sendMessage(message, AML);
      return true;
    } catch (RuntimeException e) {
      log.error("Failed to notify AML channel: {}", message, e);
      return false;
    }
  }
}
