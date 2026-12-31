package ee.tuleva.onboarding.savings.fund.redemption;

import java.math.BigDecimal;
import java.time.Duration;

class RedemptionHoldPropertiesFixture {

  static RedemptionHoldProperties redemptionHoldProperties() {
    return new RedemptionHoldProperties(
        new BigDecimal("2500"),
        60,
        Duration.ofDays(45),
        Duration.ofHours(36),
        3,
        Duration.ofDays(50));
  }
}
