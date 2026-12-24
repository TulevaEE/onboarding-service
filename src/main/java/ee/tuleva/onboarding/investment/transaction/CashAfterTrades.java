package ee.tuleva.onboarding.investment.transaction;

import java.math.BigDecimal;
import java.util.Map;
import org.jspecify.annotations.NullMarked;

@NullMarked
public record CashAfterTrades(BigDecimal amount, Level level) {

  public enum Level {
    BELOW_RESERVE_HARD,
    BELOW_RESERVE_SOFT,
    AT_RESERVE_SOFT,
    ABOVE_RESERVE_SOFT,
    FREE_CASH_ABOVE_MAXIMUM
  }

  Map<String, Object> payload() {
    return Map.of("amount", amount.toPlainString(), "level", level.name());
  }
}
