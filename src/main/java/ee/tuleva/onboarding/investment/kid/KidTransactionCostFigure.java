package ee.tuleva.onboarding.investment.kid;

import static ee.tuleva.onboarding.investment.kid.CostsOverTimeCalculator.ANNEX_VI_P88_PERCENT_TO_TWO_DECIMALS_AS_A_FRACTION_SCALE;
import static java.math.MathContext.DECIMAL64;
import static java.math.RoundingMode.HALF_UP;
import static java.time.temporal.ChronoUnit.MONTHS;

import com.fasterxml.jackson.annotation.JsonProperty;
import java.math.BigDecimal;

record KidTransactionCostFigure(
    PeriodTransactionCost actualPeriod,
    BigDecimal annualisedTurnover,
    BigDecimal estimatedCostPerTradedValue) {

  static final int ANNEX_VI_P21_AVERAGE_OVER_HALF_YEARS = 6;
  private static final int MONTHS_IN_A_HALF_YEAR = 6;
  private static final BigDecimal ANNEX_VI_P21_AVERAGE_OVER_YEARS = BigDecimal.valueOf(3);
  private static final BigDecimal HALF_YEARS_IN_A_YEAR = BigDecimal.valueOf(2);
  private static final int STORED_RATE_SCALE = 24;

  KidTransactionCostFigure {
    estimatedCostPerTradedValue = estimatedCostPerTradedValue.setScale(STORED_RATE_SCALE, HALF_UP);
  }

  @JsonProperty
  int actualHalfYears() {
    return (int)
        (MONTHS.between(actualPeriod.from(), actualPeriod.to().plusDays(1))
            / MONTHS_IN_A_HALF_YEAR);
  }

  @JsonProperty
  BigDecimal estimatedYears() {
    return BigDecimal.valueOf(ANNEX_VI_P21_AVERAGE_OVER_HALF_YEARS - actualHalfYears())
        .divide(HALF_YEARS_IN_A_YEAR, DECIMAL64);
  }

  @JsonProperty
  BigDecimal estimatedAnnualCostRate() {
    return annualisedTurnover.multiply(estimatedCostPerTradedValue, DECIMAL64);
  }

  @JsonProperty
  BigDecimal figure() {
    return actualPeriod
        .costRate()
        .add(estimatedAnnualCostRate().multiply(estimatedYears(), DECIMAL64))
        .divide(ANNEX_VI_P21_AVERAGE_OVER_YEARS, DECIMAL64);
  }

  @JsonProperty
  BigDecimal printedFigure() {
    return figure().setScale(ANNEX_VI_P88_PERCENT_TO_TWO_DECIMALS_AS_A_FRACTION_SCALE, HALF_UP);
  }
}
