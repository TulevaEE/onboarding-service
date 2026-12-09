package ee.tuleva.onboarding.investment.kid;

import ee.tuleva.onboarding.tulevafund.TulevaFund;
import java.time.YearMonth;
import org.jspecify.annotations.Nullable;

record OcfInForce(OcfBasis basis, @Nullable KidOngoingCosts ongoingCosts) {

  KidCalculation complete(TulevaFund fund, YearMonth month, KidFigures figures) {
    if (ongoingCosts == null) {
      return KidCalculation.complete(fund, month, basis, figures);
    }
    return KidCalculation.complete(
        fund, month, basis, figures, ongoingCosts.composition(figures.firstYearCosts()));
  }
}
