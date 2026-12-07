package ee.tuleva.onboarding.investment.fees.instrument;

import static ee.tuleva.onboarding.investment.officialnav.UsdPerEurRate.ECB_REFERENCE;
import static ee.tuleva.onboarding.investment.officialnav.UsdPerEurRate.LONDON_1600;
import static java.math.RoundingMode.HALF_UP;

import ee.tuleva.onboarding.investment.officialnav.UsdPerEurRate;
import java.math.BigDecimal;
import java.time.LocalDate;

enum AccrualMethod {
  DAILY_HOLDING {
    @Override
    BigDecimal dailyAmount(BigDecimal holdingValue, BigDecimal annualRate, LocalDate day) {
      return holdingValue
          .multiply(annualRate)
          .divide(BigDecimal.valueOf(day.lengthOfYear()), AMOUNT_SCALE, HALF_UP);
    }
  },
  MONTH_END_HOLDING_30_360 {
    @Override
    BigDecimal dailyAmount(BigDecimal holdingValue, BigDecimal annualRate, LocalDate day) {
      return holdingValue
          .multiply(annualRate)
          .multiply(THIRTY_360_MONTH_DAYS)
          .divide(
              THIRTY_360_YEAR_DAYS.multiply(BigDecimal.valueOf(day.lengthOfMonth())),
              AMOUNT_SCALE,
              HALF_UP);
    }
  },
  MONTH_END_HOLDING_ACT_365 {
    @Override
    BigDecimal dailyAmount(BigDecimal holdingValue, BigDecimal annualRate, LocalDate day) {
      return holdingValue.multiply(annualRate).divide(ACT_365_YEAR_DAYS, AMOUNT_SCALE, HALF_UP);
    }
  };

  static final int AMOUNT_SCALE = 10;
  private static final BigDecimal THIRTY_360_MONTH_DAYS = BigDecimal.valueOf(30);
  private static final BigDecimal THIRTY_360_YEAR_DAYS = BigDecimal.valueOf(360);
  private static final BigDecimal ACT_365_YEAR_DAYS = BigDecimal.valueOf(365);

  static UsdPerEurRate usdPerEurRateOf(AccrualMethod method) {
    return method == MONTH_END_HOLDING_ACT_365 ? ECB_REFERENCE : LONDON_1600;
  }

  abstract BigDecimal dailyAmount(BigDecimal holdingValue, BigDecimal annualRate, LocalDate day);
}
