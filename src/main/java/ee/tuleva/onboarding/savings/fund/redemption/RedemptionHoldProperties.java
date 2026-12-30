package ee.tuleva.onboarding.savings.fund.redemption;

import ee.tuleva.onboarding.savings.fund.redemption.RedemptionVerdict.TakeoverSignal;
import java.math.BigDecimal;
import java.time.Duration;
import org.jspecify.annotations.Nullable;
import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "redemption-hold")
record RedemptionHoldProperties(
    BigDecimal largePayoutAboveEur,
    int largePayoutPercentageAbove,
    Duration newIbanWithin,
    Duration contactChangedWithin,
    int signalsThatHold,
    Duration residenceChangedWithin) {

  private static final Duration SHORTEST_WINDOW = Duration.ofHours(1);

  RedemptionHoldProperties {
    requirePositive("large-payout-above-eur", largePayoutAboveEur);
    requireBetween("large-payout-percentage-above", largePayoutPercentageAbove, 1, 99);
    requireAtLeastTheShortestWindow("new-iban-within", newIbanWithin);
    requireAtLeastTheShortestWindow("contact-changed-within", contactChangedWithin);
    requireBetween("signals-that-hold", signalsThatHold, 1, TakeoverSignal.values().length);
    requireAtLeastTheShortestWindow("residence-changed-within", residenceChangedWithin);
  }

  BigDecimal largeShareOfUnitsHeldAbove() {
    return BigDecimal.valueOf(largePayoutPercentageAbove).movePointLeft(2);
  }

  private static void requirePositive(String property, @Nullable BigDecimal value) {
    if (value == null || value.signum() <= 0) {
      throw misconfigured(property, value);
    }
  }

  private static void requireAtLeastTheShortestWindow(String property, @Nullable Duration value) {
    if (value == null || value.compareTo(SHORTEST_WINDOW) < 0) {
      throw misconfigured(property, value);
    }
  }

  private static void requireBetween(String property, int value, int min, int max) {
    if (value < min || value > max) {
      throw misconfigured(property, value);
    }
  }

  private static IllegalStateException misconfigured(String property, @Nullable Object value) {
    return new IllegalStateException(
        "Redemption hold misconfigured: property=redemption-hold." + property + ", value=" + value);
  }
}
