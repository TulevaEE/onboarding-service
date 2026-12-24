package ee.tuleva.onboarding.investment.transaction;

import ee.tuleva.onboarding.investment.transaction.export.OrderEmailState;
import ee.tuleva.onboarding.investment.transaction.export.RecipientState;
import java.time.Instant;
import java.util.List;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

@NullMarked
public record OrderEmailResponse(
    long id,
    long orderSendId,
    String email,
    String status,
    Instant statusAt,
    String statusBy,
    int attempt,
    @Nullable String note,
    @Nullable String problem,
    List<Recipient> recipients) {

  public OrderEmailResponse {
    recipients = List.copyOf(recipients);
  }

  public record Recipient(
      String address,
      String type,
      @Nullable String mandrillMessageId,
      @Nullable String mandrillStatus,
      @Nullable String rejectReason,
      @Nullable Instant bouncedAt,
      @Nullable String bounceEvent,
      @Nullable Instant deferredAt) {

    static Recipient from(RecipientState state) {
      return new Recipient(
          state.address(),
          state.type(),
          state.mandrillMessageId(),
          state.mandrillStatus(),
          state.rejectReason(),
          state.bouncedAt(),
          state.bounceEvent(),
          state.deferredAt());
    }
  }

  static OrderEmailResponse from(OrderEmailState state) {
    return new OrderEmailResponse(
        state.id(),
        state.orderSendId(),
        state.email().name(),
        state.status().name(),
        state.statusAt(),
        state.statusBy(),
        state.attempt(),
        state.note(),
        state.problem(),
        state.recipients().stream().map(Recipient::from).toList());
  }
}
