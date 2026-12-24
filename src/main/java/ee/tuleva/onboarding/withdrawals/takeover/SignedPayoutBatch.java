package ee.tuleva.onboarding.withdrawals.takeover;

import static java.util.Objects.requireNonNull;

import ee.tuleva.onboarding.auth.ClientOrigin;
import ee.tuleva.onboarding.mandate.Mandate;
import ee.tuleva.onboarding.mandate.details.FundPensionOpeningMandateDetails;
import ee.tuleva.onboarding.mandate.details.MandateDetails;
import ee.tuleva.onboarding.mandate.details.PartialWithdrawalMandateDetails;
import ee.tuleva.onboarding.mandate.event.MandateBatchSignatureStored;
import java.time.Instant;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;
import lombok.Builder;
import org.jspecify.annotations.Nullable;

@Builder
record SignedPayoutBatch(
    Long mandateBatchId,
    Long userId,
    String personalCode,
    Instant signedAt,
    @Nullable ClientOrigin signedFrom,
    Locale locale,
    Map<Long, PartialWithdrawalMandateDetails> partialWithdrawals,
    Map<Long, String> payoutIbanByMandateId) {

  static Optional<SignedPayoutBatch> of(MandateBatchSignatureStored signed) {
    Map<Long, String> payoutIbans = payoutIbanByMandateId(signed);
    if (payoutIbans.isEmpty()) {
      return Optional.empty();
    }
    return Optional.of(
        new SignedPayoutBatch(
            requireNonNull(
                signed.mandateBatchId(),
                "Signed mandate batch has no id: userId=" + signed.user().getId()),
            signed.user().getIdOrThrow(),
            signed.user().getPersonalCode(),
            signed.signedAt(),
            signed.signedFrom(),
            signed.locale(),
            partialWithdrawals(signed),
            payoutIbans));
  }

  private static Map<Long, String> payoutIbanByMandateId(MandateBatchSignatureStored signed) {
    Map<Long, String> ibans = new TreeMap<>();
    for (Mandate mandate : signed.mandates()) {
      payoutIbanOf(mandate.getDetails()).ifPresent(iban -> ibans.put(mandate.getIdOrThrow(), iban));
    }
    return ibans;
  }

  private static Optional<String> payoutIbanOf(MandateDetails details) {
    return switch (details) {
      case PartialWithdrawalMandateDetails withdrawal ->
          Optional.of(withdrawal.getBankAccountDetails().accountIban());
      case FundPensionOpeningMandateDetails fundPension ->
          Optional.of(fundPension.getBankAccountDetails().accountIban());
      default -> Optional.empty();
    };
  }

  private static Map<Long, PartialWithdrawalMandateDetails> partialWithdrawals(
      MandateBatchSignatureStored signed) {
    Map<Long, PartialWithdrawalMandateDetails> withdrawals = new TreeMap<>();
    for (Mandate mandate : signed.mandates()) {
      if (mandate.getDetails() instanceof PartialWithdrawalMandateDetails withdrawal) {
        withdrawals.put(mandate.getIdOrThrow(), withdrawal);
      }
    }
    return withdrawals;
  }
}
