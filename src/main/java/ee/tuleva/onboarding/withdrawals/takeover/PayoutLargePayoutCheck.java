package ee.tuleva.onboarding.withdrawals.takeover;

import ee.tuleva.onboarding.mandate.details.PartialWithdrawalMandateDetails;
import ee.tuleva.onboarding.mandate.details.PartialWithdrawalMandateDetails.FundWithdrawalAmount;
import ee.tuleva.onboarding.pillar.Pillar;
import ee.tuleva.onboarding.withdrawals.takeover.MandateBatchTakeoverCheck.MandateBatchTakeoverCheckBuilder;
import java.util.HashMap;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
class PayoutLargePayoutCheck implements PayoutSignalCheck {

  private final PayoutTakeoverProperties properties;

  record LargePayoutMeasurement(@Nullable Integer maxWithdrawalPercentage, boolean fires)
      implements SignalMeasurement {

    @Override
    public void recordIn(MandateBatchTakeoverCheckBuilder row) {
      row.maxWithdrawalPercentage(maxWithdrawalPercentage);
    }
  }

  private record Fund(Pillar pillar, String isin) {}

  @Override
  public LargePayoutMeasurement measure(SignedPayoutBatch batch) {
    Map<Fund, Integer> percentageByFund = new HashMap<>();
    for (PartialWithdrawalMandateDetails withdrawal : batch.partialWithdrawals().values()) {
      for (FundWithdrawalAmount amount : withdrawal.getFundWithdrawalAmounts()) {
        percentageByFund.merge(
            new Fund(withdrawal.getPillar(), amount.isin()), amount.percentage(), Integer::sum);
      }
    }
    Integer maxPercentage = percentageByFund.values().stream().max(Integer::compare).orElse(null);
    return new LargePayoutMeasurement(
        maxPercentage,
        maxPercentage != null && maxPercentage > properties.largePayoutPercentageAbove());
  }
}
