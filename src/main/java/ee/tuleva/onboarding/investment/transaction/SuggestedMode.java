package ee.tuleva.onboarding.investment.transaction;

import java.util.Arrays;
import java.util.Optional;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

@NullMarked
public enum SuggestedMode {
  SELL_FAST(TransactionMode.SELL_FAST),
  REBALANCE(TransactionMode.REBALANCE),
  SELL(TransactionMode.SELL),
  BUY(TransactionMode.BUY),
  NO_TRADES(null);

  private final @Nullable TransactionMode mode;

  SuggestedMode(@Nullable TransactionMode mode) {
    this.mode = mode;
  }

  public Optional<TransactionMode> mode() {
    return Optional.ofNullable(mode);
  }

  public String label() {
    return mode().map(SuggestedMode::labelOf).orElse("no trades");
  }

  public static SuggestedMode of(TransactionMode mode) {
    return Arrays.stream(values())
        .filter(suggested -> suggested.mode == mode)
        .findFirst()
        .orElseThrow();
  }

  private static String labelOf(TransactionMode mode) {
    return switch (mode) {
      case SELL_FAST -> "Sell (fast)";
      case REBALANCE -> "Rebalance";
      case SELL -> "Sell";
      case BUY -> "Buy";
    };
  }
}
