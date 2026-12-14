package ee.tuleva.onboarding.withdrawals.takeover;

import java.time.Instant;
import org.jspecify.annotations.Nullable;

record PayoutIbanSighting(
    @Nullable Instant payoutIbanFirstSeenAt, @Nullable Instant otherIbanFirstSeenAt) {

  boolean isNewSince(Instant newSince) {
    boolean firstSeenRecently =
        payoutIbanFirstSeenAt == null || !payoutIbanFirstSeenAt.isBefore(newSince);
    boolean anotherSeenBefore =
        otherIbanFirstSeenAt != null
            && (payoutIbanFirstSeenAt == null
                || otherIbanFirstSeenAt.isBefore(payoutIbanFirstSeenAt));
    return firstSeenRecently && anotherSeenBefore;
  }
}
