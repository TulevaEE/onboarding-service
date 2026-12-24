package ee.tuleva.onboarding.withdrawals.takeover;

import ee.tuleva.onboarding.user.ReplacedContacts;
import ee.tuleva.onboarding.withdrawals.takeover.MandateBatchTakeoverCheck.MandateBatchTakeoverCheckBuilder;
import java.time.Instant;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
class PayoutContactChangeCheck implements PayoutSignalCheck {

  private final ReplacedContacts replacedContacts;
  private final PayoutTakeoverProperties properties;

  record ContactChangeMeasurement(@Nullable Instant latestChangeAt, boolean fires)
      implements SignalMeasurement {

    @Override
    public void recordIn(MandateBatchTakeoverCheckBuilder row) {
      row.latestContactChangeAt(latestChangeAt);
    }
  }

  @Override
  public ContactChangeMeasurement measure(SignedPayoutBatch batch) {
    Optional<Instant> latestChange = replacedContacts.latestUntil(batch.userId(), batch.signedAt());
    Instant changedSince = batch.signedAt().minus(properties.contactChangedWithin());
    return new ContactChangeMeasurement(
        latestChange.orElse(null),
        latestChange.filter(changedAt -> !changedAt.isBefore(changedSince)).isPresent());
  }
}
