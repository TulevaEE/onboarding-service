package ee.tuleva.onboarding.investment.transaction;

import java.math.BigDecimal;
import java.util.Map;
import java.util.Optional;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

@NullMarked
public record CashAfterTrades(BigDecimal amount, Level level) {

  private static final String AMOUNT = "amount";

  public enum Level {
    BELOW_RESERVE_HARD,
    BELOW_RESERVE_SOFT,
    AT_RESERVE_SOFT,
    ABOVE_RESERVE_SOFT,
    FREE_CASH_ABOVE_MAXIMUM
  }

  Map<String, Object> payload() {
    return Map.of(AMOUNT, amount.toPlainString(), "level", level.name());
  }

  static Optional<BigDecimal> amountIn(@Nullable Object payload) {
    return payload instanceof Map<?, ?> map && map.get(AMOUNT) instanceof String amount
        ? Optional.of(new BigDecimal(amount))
        : Optional.empty();
  }
}
