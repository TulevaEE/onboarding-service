package ee.tuleva.onboarding.investment.transaction;

import static ee.tuleva.onboarding.investment.transaction.CashAfterTrades.Level.ABOVE_RESERVE_SOFT;
import static ee.tuleva.onboarding.investment.transaction.CashAfterTrades.Level.AT_RESERVE_SOFT;
import static ee.tuleva.onboarding.investment.transaction.CashAfterTrades.Level.BELOW_RESERVE_HARD;
import static ee.tuleva.onboarding.investment.transaction.CashAfterTrades.Level.BELOW_RESERVE_SOFT;
import static ee.tuleva.onboarding.investment.transaction.CashAfterTrades.Level.FREE_CASH_ABOVE_MAXIMUM;
import static ee.tuleva.onboarding.investment.transaction.PreTradeCheck.CASH_AFTER_TRADES;

import ee.tuleva.onboarding.investment.portfolio.FundLimit;
import ee.tuleva.onboarding.investment.transaction.CashAfterTrades.Level;
import java.math.BigDecimal;
import java.math.RoundingMode;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

@NullMarked
final class CashAfterTradesCheck {

  private CashAfterTradesCheck() {}

  record Outcome(@Nullable CashAfterTrades cash, PreTradeFinding finding) {}

  static Outcome check(
      ProjectedPortfolio portfolio, FundLimit limit, @Nullable BigDecimal reserveSoftBand) {
    BigDecimal cash = portfolio.cashAfter();
    BigDecimal reserveSoft = limit.getReserveSoft();
    BigDecimal reserveHard = limit.getReserveHard();
    if (reserveSoft == null || reserveHard == null) {
      return new Outcome(
          null,
          PreTradeFinding.error(
              CASH_AFTER_TRADES,
              PreTradeFindingKind.CASH_AFTER_TRADES,
              null,
              "Cash after the trades not checked: the fund limit has no reserve_soft or no reserve_hard"));
    }
    BigDecimal maxFreeCash = limit.getMaxFreeCash();
    Level level = level(cash, reserveSoft, reserveHard, maxFreeCash, reserveSoftBand);
    String reading =
        "Cash after the trades EUR %s (reserve_hard %s, reserve_soft %s%s)"
            .formatted(
                euros(cash),
                euros(reserveHard),
                euros(reserveSoft),
                maxFreeCash == null ? "" : ", max free cash " + euros(maxFreeCash));
    return new Outcome(
        new CashAfterTrades(cash, level),
        level == BELOW_RESERVE_HARD && cash.compareTo(portfolio.cashBefore()) >= 0
            ? PreTradeFinding.warning(
                CASH_AFTER_TRADES,
                PreTradeFindingKind.CASH_AFTER_TRADES,
                null,
                "Stays below reserve_hard, the trades do not lower it: " + reading)
            : finding(level, reading));
  }

  private static Level level(
      BigDecimal cash,
      BigDecimal reserveSoft,
      BigDecimal reserveHard,
      @Nullable BigDecimal maxFreeCash,
      @Nullable BigDecimal band) {
    if (cash.compareTo(reserveHard) < 0) {
      return BELOW_RESERVE_HARD;
    }
    if (maxFreeCash != null && cash.subtract(reserveSoft).compareTo(maxFreeCash) > 0) {
      return FREE_CASH_ABOVE_MAXIMUM;
    }
    if (band != null
        && cash.subtract(reserveSoft).abs().compareTo(reserveSoft.multiply(band)) <= 0) {
      return AT_RESERVE_SOFT;
    }
    return cash.compareTo(reserveSoft) < 0 ? BELOW_RESERVE_SOFT : ABOVE_RESERVE_SOFT;
  }

  private static PreTradeFinding finding(Level level, String reading) {
    return switch (level) {
      case BELOW_RESERVE_HARD ->
          PreTradeFinding.error(
              CASH_AFTER_TRADES,
              PreTradeFindingKind.CASH_AFTER_TRADES,
              null,
              "Below reserve_hard: " + reading);
      case FREE_CASH_ABOVE_MAXIMUM ->
          PreTradeFinding.warning(
              CASH_AFTER_TRADES,
              PreTradeFindingKind.CASH_AFTER_TRADES,
              null,
              "Free cash above the maximum: " + reading);
      case BELOW_RESERVE_SOFT ->
          PreTradeFinding.passed(
              CASH_AFTER_TRADES,
              PreTradeFindingKind.CASH_AFTER_TRADES,
              "Below reserve_soft: " + reading);
      case AT_RESERVE_SOFT ->
          PreTradeFinding.passed(
              CASH_AFTER_TRADES,
              PreTradeFindingKind.CASH_AFTER_TRADES,
              "At reserve_soft: " + reading);
      case ABOVE_RESERVE_SOFT ->
          PreTradeFinding.passed(
              CASH_AFTER_TRADES,
              PreTradeFindingKind.CASH_AFTER_TRADES,
              "Above reserve_soft: " + reading);
    };
  }

  private static String euros(BigDecimal amount) {
    return amount.setScale(2, RoundingMode.HALF_UP).toPlainString();
  }
}
