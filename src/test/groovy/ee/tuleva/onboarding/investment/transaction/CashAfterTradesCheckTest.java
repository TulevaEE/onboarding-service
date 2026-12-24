package ee.tuleva.onboarding.investment.transaction;

import static ee.tuleva.onboarding.investment.transaction.CashAfterTrades.Level.ABOVE_RESERVE_SOFT;
import static ee.tuleva.onboarding.investment.transaction.CashAfterTrades.Level.AT_RESERVE_SOFT;
import static ee.tuleva.onboarding.investment.transaction.CashAfterTrades.Level.BELOW_RESERVE_HARD;
import static ee.tuleva.onboarding.investment.transaction.CashAfterTrades.Level.BELOW_RESERVE_SOFT;
import static ee.tuleva.onboarding.investment.transaction.PreTradeCheck.CASH_AFTER_TRADES;
import static ee.tuleva.onboarding.investment.transaction.PreTradeFixtures.FUND_A;
import static ee.tuleva.onboarding.investment.transaction.PreTradeFixtures.etf;
import static ee.tuleva.onboarding.investment.transaction.PreTradeFixtures.holding;
import static ee.tuleva.onboarding.investment.transaction.TransactionType.BUY;
import static ee.tuleva.onboarding.investment.transaction.TransactionType.SELL;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ee.tuleva.onboarding.investment.portfolio.FundLimit;
import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class CashAfterTradesCheckTest {

  private static final BigDecimal BAND = new BigDecimal("0.05");
  private static final FundLimit LIMIT =
      FundLimit.builder()
          .reserveSoft(new BigDecimal("100000"))
          .reserveHard(new BigDecimal("50000"))
          .maxFreeCash(new BigDecimal("200000"))
          .build();
  private static final String RESERVES =
      " (reserve_hard 50000.00, reserve_soft 100000.00, max free cash 200000.00)";

  @Test
  void buysThatTakeCashBelowReserveHard_areAnError() {
    var outcome = check(etf(BUY, FUND_A, "60000").build());

    assertThat(outcome)
        .isEqualTo(
            new CashAfterTradesCheck.Outcome(
                new CashAfterTrades(new BigDecimal("40000"), BELOW_RESERVE_HARD),
                PreTradeFinding.error(
                    CASH_AFTER_TRADES,
                    PreTradeFindingKind.CASH_AFTER_TRADES,
                    null,
                    "Below reserve_hard: Cash after the trades EUR 40000.00" + RESERVES)));
  }

  @Test
  void aSaleThatRaisesCashButLeavesItBelowReserveHard_isAnError() {
    var outcome = checkFromLowCash(etf(SELL, FUND_A, "20000").build());

    assertThat(outcome)
        .isEqualTo(
            new CashAfterTradesCheck.Outcome(
                new CashAfterTrades(new BigDecimal("30000"), BELOW_RESERVE_HARD),
                PreTradeFinding.error(
                    CASH_AFTER_TRADES,
                    PreTradeFindingKind.CASH_AFTER_TRADES,
                    null,
                    "Below reserve_hard: Cash after the trades EUR 30000.00" + RESERVES)));
  }

  @Test
  void cashBelowReserveHard_isClearedBySalesThatRaiseItToReserveHard() {
    var outcome = checkFromLowCash(etf(SELL, FUND_A, "40000").build());

    assertThat(outcome.cash())
        .isEqualTo(new CashAfterTrades(new BigDecimal("50000"), BELOW_RESERVE_SOFT));
    assertThat(outcome.finding().severity()).isEqualTo(PreTradeSeverity.PASS);
  }

  @Test
  void anOrderWithoutAnAmount_cannotBeProjected() {
    var order = etf(BUY, FUND_A, "1").orderAmount(null).build();

    assertThatThrownBy(() -> portfolio(List.of(order))).isInstanceOf(IllegalStateException.class);
  }

  @Test
  void salesThatLeaveFreeCashOverTheMaximum_areAWarning() {
    var outcome = check(etf(SELL, FUND_A, "250000").build());

    assertThat(outcome.finding())
        .isEqualTo(
            PreTradeFinding.warning(
                CASH_AFTER_TRADES,
                PreTradeFindingKind.CASH_AFTER_TRADES,
                null,
                "Free cash above the maximum: Cash after the trades EUR 350000.00" + RESERVES));
  }

  @Test
  void cashWithinFivePercentOfReserveSoft_isAtReserveSoft_andPasses() {
    var outcome = check(etf(BUY, FUND_A, "4000").build());

    assertThat(outcome.cash().level()).isEqualTo(AT_RESERVE_SOFT);
    assertThat(outcome.finding())
        .isEqualTo(
            PreTradeFinding.passed(
                CASH_AFTER_TRADES,
                PreTradeFindingKind.CASH_AFTER_TRADES,
                "At reserve_soft: Cash after the trades EUR 96000.00" + RESERVES));
  }

  @Test
  void cashBetweenTheReserves_isBelowReserveSoft_andPasses_andAboveItButUnderTheMaximumToo() {
    assertThat(check(etf(BUY, FUND_A, "20000").build()).cash().level())
        .isEqualTo(BELOW_RESERVE_SOFT);
    assertThat(check(etf(SELL, FUND_A, "50000").build()).cash().level())
        .isEqualTo(ABOVE_RESERVE_SOFT);
    assertThat(check(etf(SELL, FUND_A, "50000").build()).finding().severity())
        .isEqualTo(PreTradeSeverity.PASS);
  }

  @Test
  void aFundLimitWithoutReserveHard_cannotBeChecked_andIsAnErrorOfItsOwnKind() {
    var outcome =
        CashAfterTradesCheck.check(
            portfolio(List.of()),
            FundLimit.builder().reserveSoft(new BigDecimal("100000")).build(),
            BAND);

    assertThat(outcome)
        .isEqualTo(
            new CashAfterTradesCheck.Outcome(
                null,
                PreTradeFinding.error(
                    CASH_AFTER_TRADES,
                    PreTradeFindingKind.CASH_NOT_CHECKED,
                    null,
                    "Cash after the trades not checked: the fund limit has no reserve_soft or no"
                        + " reserve_hard")));
  }

  @Test
  void liabilitiesAndReceivablesCountInTheCashAfterTrades() {
    var input =
        holding(Map.of(FUND_A, "900000"), "100000")
            .liabilities(new BigDecimal("30000"))
            .receivables(new BigDecimal("10000"))
            .build();

    var outcome = CashAfterTradesCheck.check(ProjectedPortfolio.of(input, List.of()), LIMIT, BAND);

    assertThat(outcome.cash())
        .isEqualTo(new CashAfterTrades(new BigDecimal("80000"), BELOW_RESERVE_SOFT));
  }

  private static CashAfterTradesCheck.Outcome checkFromLowCash(TransactionOrder order) {
    var input = holding(Map.of(FUND_A, "990000"), "10000").build();
    return CashAfterTradesCheck.check(ProjectedPortfolio.of(input, List.of(order)), LIMIT, BAND);
  }

  private static CashAfterTradesCheck.Outcome check(TransactionOrder order) {
    return CashAfterTradesCheck.check(portfolio(List.of(order)), LIMIT, BAND);
  }

  private static ProjectedPortfolio portfolio(List<TransactionOrder> orders) {
    return ProjectedPortfolio.of(holding(Map.of(FUND_A, "900000"), "100000").build(), orders);
  }
}
