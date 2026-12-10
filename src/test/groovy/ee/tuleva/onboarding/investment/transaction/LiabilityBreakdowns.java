package ee.tuleva.onboarding.investment.transaction;

import static java.math.BigDecimal.ZERO;

import java.math.BigDecimal;

public final class LiabilityBreakdowns {

  private LiabilityBreakdowns() {}

  public static LiabilityBreakdown reservingPayouts(BigDecimal reservedPayouts) {
    return new LiabilityBreakdown(
        ZERO,
        ZERO,
        reservedPayouts,
        ZERO,
        ZERO,
        ZERO,
        ZERO,
        ZERO,
        ZERO,
        ZERO,
        ZERO,
        ZERO,
        ZERO,
        ZERO,
        ZERO,
        reservedPayouts);
  }
}
