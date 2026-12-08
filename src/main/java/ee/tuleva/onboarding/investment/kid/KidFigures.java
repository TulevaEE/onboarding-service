package ee.tuleva.onboarding.investment.kid;

import ee.tuleva.onboarding.investment.series.SeriesSegment;
import ee.tuleva.onboarding.tulevafund.TulevaFund;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

record KidFigures(
    TulevaFund fund,
    List<SeriesSegment> series,
    LocalDate periodStart,
    LocalDate periodEnd,
    LocalDate lastPriceDate,
    BigDecimal ongoingCharges,
    int recommendedHoldingPeriodYears,
    BigDecimal exampleInvestmentEur,
    List<KidScenario> scenarios,
    List<KidCost> costs) {

  private static final int ANNEX_VI_P71A_FIRST_YEAR = 1;

  KidCost firstYearCosts() {
    return costs.stream()
        .filter(cost -> cost.horizonYears() == ANNEX_VI_P71A_FIRST_YEAR)
        .findFirst()
        .orElseThrow(
            () ->
                new IllegalStateException(
                    "KID figures without the first year's costs: fund=" + fund));
  }
}
