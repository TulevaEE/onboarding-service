package ee.tuleva.onboarding.withdrawals.takeover;

import java.time.Duration;
import org.jspecify.annotations.Nullable;
import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "payout-takeover")
record PayoutTakeoverProperties(
    Duration contactChangedWithin,
    Duration newIbanWithin,
    int largePayoutPercentageAbove,
    int signalsThatHold,
    Duration checkTimeout,
    int threads,
    int queueCapacity) {

  private static final Duration SHORTEST_WINDOW = Duration.ofHours(1);

  PayoutTakeoverProperties {
    requireAtLeastTheShortestWindow("contact-changed-within", contactChangedWithin);
    requireAtLeastTheShortestWindow("new-iban-within", newIbanWithin);
    requireBetween("large-payout-percentage-above", largePayoutPercentageAbove, 1, 99);
    requireBetween("signals-that-hold", signalsThatHold, 1, TakeoverSignal.values().length);
    requireWholeSecondsOfATransactionTimeout("check-timeout", checkTimeout);
    requireBetween("threads", threads, 1, Integer.MAX_VALUE);
    requireBetween("queue-capacity", queueCapacity, 1, Integer.MAX_VALUE);
  }

  int checkTimeoutSeconds() {
    return Math.toIntExact(checkTimeout.toSeconds());
  }

  private static void requireAtLeastTheShortestWindow(String property, @Nullable Duration value) {
    if (value == null || value.compareTo(SHORTEST_WINDOW) < 0) {
      throw misconfigured(property, value);
    }
  }

  private static void requirePositive(String property, @Nullable Duration value) {
    if (value == null || !value.isPositive()) {
      throw misconfigured(property, value);
    }
  }

  private static void requireBetween(String property, int value, int min, int max) {
    if (value < min || value > max) {
      throw misconfigured(property, value);
    }
  }

  private static void requireWholeSecondsOfATransactionTimeout(
      String property, @Nullable Duration value) {
    requirePositive(property, value);
    if (value != null && value.toNanosPart() != 0) {
      throw misconfigured(property, value);
    }
  }

  private static IllegalStateException misconfigured(String property, @Nullable Object value) {
    return new IllegalStateException(
        "Payout takeover misconfigured: property=payout-takeover." + property + ", value=" + value);
  }
}
