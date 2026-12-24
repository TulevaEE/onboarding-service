package ee.tuleva.onboarding.investment.transaction;

import ee.tuleva.onboarding.notification.email.EmailSendResult;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

@NullMarked
public record FilesToSenderResponse(
    long orderEmailId, String sentTo, String outcome, @Nullable String problem) {

  static FilesToSenderResponse of(long orderEmailId, OrderSender sentTo, EmailSendResult result) {
    return new FilesToSenderResponse(
        orderEmailId, sentTo.email(), result.outcome().name(), result.problem());
  }
}
