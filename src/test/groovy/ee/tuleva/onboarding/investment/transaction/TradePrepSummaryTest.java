package ee.tuleva.onboarding.investment.transaction;

import static ee.tuleva.onboarding.investment.transaction.PreTradeCheck.CASH_AFTER_TRADES;
import static ee.tuleva.onboarding.investment.transaction.PreTradeCheck.DISTANCE_FROM_MODEL;
import static ee.tuleva.onboarding.investment.transaction.TransactionMode.BUY;
import static ee.tuleva.onboarding.investment.transaction.TransactionMode.REBALANCE;
import static ee.tuleva.onboarding.investment.transaction.TransactionMode.SELL;
import static ee.tuleva.onboarding.tulevafund.TulevaFund.TKF100;
import static ee.tuleva.onboarding.tulevafund.TulevaFund.TUK00;
import static ee.tuleva.onboarding.tulevafund.TulevaFund.TUK75;
import static ee.tuleva.onboarding.tulevafund.TulevaFund.TUV100;
import static org.assertj.core.api.Assertions.assertThat;

import ee.tuleva.onboarding.investment.transaction.TradePrepSummary.Drafted;
import ee.tuleva.onboarding.investment.transaction.TradePrepSummary.Failed;
import ee.tuleva.onboarding.investment.transaction.TradePrepSummary.NoTrades;
import ee.tuleva.onboarding.investment.transaction.TradePrepSummary.Stopped;
import ee.tuleva.onboarding.tulevafund.TulevaFund;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;

class TradePrepSummaryTest {

  private static final LocalDate TRADE_DATE = LocalDate.of(2026, 11, 2);
  private static final String PAGE = "https://ops.example/trades";

  @Test
  void namesEachFundsModeOrdersAmountAndDistance_thenTheInputsChecksAndThePage() {
    var summary =
        new TradePrepSummary(
            TRADE_DATE,
            1,
            List.of(
                drafted(
                    TUK75,
                    BUY,
                    SuggestedMode.BUY,
                    "0.048",
                    "0.004",
                    List.of(),
                    "1000.00",
                    "2500.50",
                    "300.25"),
                drafted(
                    TUV100, BUY, SuggestedMode.BUY, "0.046", "0.003", List.of(), "500.00", "53.40"),
                drafted(
                    TKF100,
                    SELL,
                    SuggestedMode.SELL,
                    "0.010",
                    "0.025",
                    List.of(
                        PreTradeFinding.warning(
                            DISTANCE_FROM_MODEL,
                            PreTradeFindingKind.MODEL_DISTANCE,
                            null,
                            "Distance from model grows 1.00 → 2.50 pp: liquidity sale")),
                    "-200.00",
                    "-65.10"),
                new NoTrades(
                    TUK00,
                    new ModeSuggestion(
                        SuggestedMode.NO_TRADES,
                        "Free cash EUR 10.00 is below the minimum transaction EUR 50.00"))),
            Optional.empty(),
            Optional.of(PAGE));

    assertThat(summary.text())
        .isEqualTo(
            """
            Trades 02.11 · version 1 is ready
            TUK75 Buy · 3 orders · ≈ EUR 3,800.75 · distance from model 4.80 → 0.40 pp
            TUV100 Buy · 2 orders · ≈ EUR 553.40 · 4.60 → 0.30 pp
            TKF100 Sell · 2 orders · ≈ EUR 265.10 · 1.00 → 2.50 pp
            TUK00 · no trades: Free cash EUR 10.00 is below the minimum transaction EUR 50.00
            Inputs: all present. Checks: no errors, 1 warning (TKF100 C1: Distance from model \
            grows 1.00 → 2.50 pp: liquidity sale).
            Open the confirmation page: https://ops.example/trades""");
  }

  @Test
  void aModeChosenOverTheSuggestion_showsBoth() {
    var summary =
        new TradePrepSummary(
            TRADE_DATE,
            2,
            List.of(
                drafted(TUK75, REBALANCE, SuggestedMode.BUY, "0.06", "0.01", List.of(), "100.00")),
            Optional.of("Test Operator"),
            Optional.empty());

    assertThat(summary.text())
        .isEqualTo(
            """
            Trades 02.11 · version 2 is ready
            TUK75 Rebalance (suggested Buy) · 1 order · ≈ EUR 100.00 · distance from model 6.00 → 1.00 pp
            Inputs: all present. Checks: no errors, no warnings.
            Started by: Test Operator""");
  }

  @Test
  void stoppedAndFailedFunds_andErrorsAndChecksNotRecorded_areNamed() {
    var summary =
        new TradePrepSummary(
            TRADE_DATE,
            1,
            List.of(
                drafted(
                    TUK75,
                    BUY,
                    null,
                    "0.02",
                    "0.01",
                    List.of(
                        PreTradeFinding.error(
                            CASH_AFTER_TRADES,
                            PreTradeFindingKind.CASH_AFTER_TRADES,
                            null,
                            "Below reserve_hard: cash after the trades EUR 10.00"),
                        PreTradeFinding.error(
                            CASH_AFTER_TRADES,
                            PreTradeFindingKind.CASH_AFTER_TRADES,
                            null,
                            "Second error")),
                    "100.00"),
                new Drafted(
                    TUV100,
                    BUY,
                    SuggestedMode.BUY,
                    List.of(order("100.00")),
                    null,
                    Optional.empty()),
                new Stopped(TUK00),
                new Failed(TKF100, "Price missing: isin=IE00BFG1TM61")),
            Optional.empty(),
            Optional.of(" "));

    assertThat(summary.text())
        .isEqualTo(
            """
            Trades 02.11 · version 1 is ready
            TUK75 Buy (no suggestion: it could not be made) · 1 order · ≈ EUR 100.00 · \
            distance from model 2.00 → 1.00 pp
            TUV100 Buy · 1 order · ≈ EUR 100.00
            TUK00 · not calculated: inputs missing
            TKF100 · calculation failed: Price missing: isin=IE00BFG1TM61
            Inputs: missing for TUK00 (see the message above). Checks: 2 errors (TUK75 C3: Below \
            reserve_hard: cash after the trades EUR 10.00; TUK75 C3: Second error), no warnings. \
            Not recorded for TUV100.""");
  }

  @Test
  void aDraftWithoutOrders_saysNoTrades_andTheDistanceIsNamedOnTheFirstFundThatShowsIt() {
    var summary =
        new TradePrepSummary(
            TRADE_DATE,
            1,
            List.of(
                drafted(TUK75, BUY, SuggestedMode.BUY, "0.02", "0.02", List.of()),
                drafted(TUV100, BUY, SuggestedMode.BUY, "0.03", "0.01", List.of(), "60000.00")),
            Optional.empty(),
            Optional.empty());

    assertThat(summary.text())
        .isEqualTo(
            """
            Trades 02.11 · version 1 is ready
            TUK75 Buy · no trades
            TUV100 Buy · 1 order · ≈ EUR 60,000.00 · distance from model 3.00 → 1.00 pp
            Inputs: all present. Checks: no errors, no warnings.""");
  }

  @Test
  void aRunWhereEveryCalculationFailed_saysSo_withEachFundsReason_andNoChecksOrPage() {
    var summary =
        new TradePrepSummary(
            TRADE_DATE,
            1,
            List.of(
                new Failed(TUK75, "Price missing: isin=IE00BFG1TM61"), new Failed(TUV100, null)),
            Optional.of("Test Operator"),
            Optional.of("https://ops.example/trades"));

    assertThat(summary.text())
        .isEqualTo(
            """
            Trades 02.11 · calculation failed, nothing is ready
            TUK75 · calculation failed: Price missing: isin=IE00BFG1TM61
            TUV100 · calculation failed
            Inputs: all present.
            Started by: Test Operator""");
  }

  @Test
  void hasAnythingToReport_whenAFundWasDraftedNeedsNoTradesOrFailed_butNotWhenEveryFundStopped() {
    assertThat(summaryOf(new Stopped(TUK75), new Stopped(TUK00)).hasAnythingToReport()).isFalse();
    assertThat(summaryOf(new Stopped(TUK75), new Failed(TUK00, null)).hasAnythingToReport())
        .isTrue();
    assertThat(
            summaryOf(
                    new Stopped(TUK75),
                    new NoTrades(TUK00, new ModeSuggestion(SuggestedMode.NO_TRADES, "none")))
                .hasAnythingToReport())
        .isTrue();
    assertThat(
            summaryOf(drafted(TUK75, BUY, SuggestedMode.BUY, "0.01", "0.01", List.of()))
                .hasAnythingToReport())
        .isTrue();
  }

  private static TradePrepSummary summaryOf(TradePrepSummary.FundReport... funds) {
    return new TradePrepSummary(TRADE_DATE, 1, List.of(funds), Optional.empty(), Optional.empty());
  }

  private static Drafted drafted(
      TulevaFund fund,
      TransactionMode mode,
      SuggestedMode suggestedMode,
      String distanceBefore,
      String distanceAfter,
      List<PreTradeFinding> findings,
      String... amounts) {
    return new Drafted(
        fund,
        mode,
        suggestedMode,
        Arrays.stream(amounts).map(TradePrepSummaryTest::order).toList(),
        new ModelDistance(new BigDecimal(distanceBefore), new BigDecimal(distanceAfter)),
        Optional.of(findings));
  }

  private static TransactionOrder order(String amount) {
    return TransactionOrder.builder()
        .fund(TUK75)
        .instrumentIsin("IE00BFG1TM61")
        .orderAmount(new BigDecimal(amount))
        .build();
  }
}
