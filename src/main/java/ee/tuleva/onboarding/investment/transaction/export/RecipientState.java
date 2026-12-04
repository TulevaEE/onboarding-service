package ee.tuleva.onboarding.investment.transaction.export;

import java.time.Instant;
import org.jspecify.annotations.Nullable;

public record RecipientState(
    String address,
    String type,
    @Nullable String mandrillMessageId,
    @Nullable String mandrillStatus,
    @Nullable String rejectReason,
    @Nullable Instant bouncedAt,
    @Nullable String bounceEvent,
    @Nullable Instant deferredAt) {}
