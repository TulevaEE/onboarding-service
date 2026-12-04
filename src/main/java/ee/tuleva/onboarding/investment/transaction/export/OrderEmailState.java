package ee.tuleva.onboarding.investment.transaction.export;

import java.time.Instant;
import java.util.List;
import java.util.Objects;
import org.jspecify.annotations.Nullable;

public record OrderEmailState(
    long id,
    long orderSendId,
    OrderEmail email,
    @Nullable String textOverride,
    OrderEmailStatus status,
    Instant statusAt,
    String statusBy,
    int attempt,
    @Nullable String note,
    @Nullable String problem,
    long version,
    List<RecipientState> recipients) {

  public OrderEmailState {
    recipients = List.copyOf(recipients);
  }

  public boolean bounced() {
    return recipients.stream().map(RecipientState::bouncedAt).anyMatch(Objects::nonNull);
  }

  public boolean delayed() {
    return recipients.stream().map(RecipientState::deferredAt).anyMatch(Objects::nonNull);
  }
}
