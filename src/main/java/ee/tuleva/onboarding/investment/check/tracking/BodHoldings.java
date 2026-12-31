package ee.tuleva.onboarding.investment.check.tracking;

import ee.tuleva.onboarding.investment.check.tracking.TrackingDifferenceCalculator.BodHolding;
import java.util.List;
import org.jspecify.annotations.Nullable;

record BodHoldings(@Nullable List<BodHolding> holdings, List<UnmatchedExit> unmatchedExits) {

  static BodHoldings unavailable() {
    return new BodHoldings(null, List.of());
  }
}
