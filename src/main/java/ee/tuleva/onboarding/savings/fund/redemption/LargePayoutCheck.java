package ee.tuleva.onboarding.savings.fund.redemption;

import static ee.tuleva.onboarding.savings.fund.redemption.RedemptionVerdict.TakeoverSignal.LARGE_PAYOUT;

import ee.tuleva.onboarding.ledger.SavingsFundUnits;
import ee.tuleva.onboarding.savings.fund.LedgerRefs;
import ee.tuleva.onboarding.savings.fund.redemption.RedemptionVerdict.TakeoverSignal;
import java.math.BigDecimal;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
class LargePayoutCheck implements TakeoverSignalCheck {

  private final SavingsFundUnits savingsFundUnits;
  private final RedemptionHoldProperties properties;

  @Override
  public Optional<TakeoverSignal> raisedBy(RedemptionRequest request) {
    return isAboveTheAmount(request) || isAboveTheShareOfUnitsHeld(request)
        ? Optional.of(LARGE_PAYOUT)
        : Optional.empty();
  }

  private boolean isAboveTheAmount(RedemptionRequest request) {
    return request.getRequestedAmount().compareTo(properties.largePayoutAboveEur()) > 0;
  }

  private boolean isAboveTheShareOfUnitsHeld(RedemptionRequest request) {
    return request
            .getFundUnits()
            .compareTo(
                properties.largeShareOfUnitsHeldAbove().multiply(unitsHeldJustBefore(request)))
        > 0;
  }

  private BigDecimal unitsHeldJustBefore(RedemptionRequest request) {
    return savingsFundUnits
        .unitsHeldAt(LedgerRefs.from(request.getPartyId()), request.getRequestedAt().minusNanos(1))
        .orElseThrow(
            () ->
                new IllegalStateException(
                    "Redemption party has no unit accounts: id="
                        + request.getId()
                        + ", party="
                        + request.getPartyId()));
  }
}
