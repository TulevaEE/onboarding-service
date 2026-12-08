package ee.tuleva.onboarding.investment.kid;

import java.math.BigDecimal;

final class OngoingChargesRange {

  private static final BigDecimal FROM_WHICH_A_PERCENT_WAS_TYPED_AS_A_FRACTION =
      new BigDecimal("0.05");

  private OngoingChargesRange() {}

  static boolean isAYearlyFraction(BigDecimal ongoingCharges) {
    return ongoingCharges.signum() >= 0
        && ongoingCharges.compareTo(FROM_WHICH_A_PERCENT_WAS_TYPED_AS_A_FRACTION) < 0;
  }
}
