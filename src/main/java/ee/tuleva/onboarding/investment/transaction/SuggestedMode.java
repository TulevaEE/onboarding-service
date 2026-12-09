package ee.tuleva.onboarding.investment.transaction;

import java.util.Arrays;
import java.util.Optional;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

@NullMarked
public enum SuggestedMode {
  SELL_FAST(TransactionMode.SELL_FAST, "Sell (fast)"),
  REBALANCE(TransactionMode.REBALANCE, "Rebalance"),
  SELL(TransactionMode.SELL, "Sell"),
  BUY(TransactionMode.BUY, "Buy"),
  NO_TRADES(null, "no trades");

  private final @Nullable TransactionMode mode;
  private final String label;

  SuggestedMode(@Nullable TransactionMode mode, String label) {
    this.mode = mode;
    this.label = label;
  }

  public Optional<TransactionMode> mode() {
    return Optional.ofNullable(mode);
  }

  public String label() {
    return label;
  }

  public static SuggestedMode of(TransactionMode mode) {
    return Arrays.stream(values())
        .filter(suggested -> suggested.mode == mode)
        .findFirst()
        .orElseThrow();
  }
}
