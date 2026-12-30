package ee.tuleva.onboarding.investment.check.tracking;

import static ee.tuleva.onboarding.investment.TrackingCheckType.BENCHMARK;
import static ee.tuleva.onboarding.investment.TrackingCheckType.BENCHMARK_MODEL;
import static ee.tuleva.onboarding.investment.TrackingCheckType.MODEL_PORTFOLIO;
import static ee.tuleva.onboarding.tulevafund.TulevaFund.TUK00;
import static ee.tuleva.onboarding.tulevafund.TulevaFund.TUK75;
import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.List;
import org.junit.jupiter.api.Test;

class BreachMessageFormatterTest {

  private static final LocalDate EXECUTION_DATE = LocalDate.of(2026, 9, 1);

  @Test
  void namesTheUnbookedRedemptionPayoutOnAnExecutionDate() {
    var message =
        new BreachMessageFormatter(
                tuk75On20260901(),
                false,
                new RedemptionCycleHint(true, new BigDecimal("5928109.00"), BigDecimal.ZERO))
            .format();

    assertThat(message)
        .contains("NAV bridge (EUR)")
        .contains("UNEXPLAINED")
        .contains("5,888,679.04")
        .contains("No security quantity changed")
        .contains("PEVA/RAVA execution date")
        .contains("R21 RAVA payout")
        .contains("that is the unexplained amount")
        .contains("same price both days, contributes nothing to the residual");
  }

  @Test
  void namesAHoldingThatLeftTheNavReportWithoutAListedSale() {
    var result =
        tuk75On20260901().toBuilder()
            .navResidual(null)
            .navResidualBreach(false)
            .navFlow(null)
            .unmatchedExit(new UnmatchedExit("IE00B4L5Y983", new BigDecimal("5000"), null))
            .build();

    var message = new BreachMessageFormatter(result, false, null).format();

    assertThat(message)
        .contains(
            "NAV residual: not evaluated — a holding left the NAV report without"
                + " a listed sale of all its units: isin=IE00B4L5Y983, openingUnits=5000,"
                + " listedSaleUnits=none");
  }

  @Test
  void fallsBackToTheDateAloneWhenNoCycleFiguresAreIngested() {
    var message =
        new BreachMessageFormatter(
                tuk75On20260901(), false, RedemptionCycleHint.executionDateWithoutFigures())
            .format();

    assertThat(message)
        .contains("PEVA/RAVA execution date")
        .contains("No R17/R21 figures are ingested")
        .doesNotContain("R21 RAVA payout");
  }

  @Test
  void theActionLinePointsAwayFromPricesWhenNothingTraded() {
    var message =
        new BreachMessageFormatter(
                tuk75On20260901(), false, RedemptionCycleHint.executionDateWithoutFigures())
            .format();

    assertThat(message)
        .contains(
            "Action: 5,888,679.04 EUR unexplained and no quantity moved — this is not prices and"
                + " not trading. Check cash, units outstanding and the liability lines (payables,"
                + " pending redemptions).")
        .doesNotContain("Action: check NAV calculation — weights, prices, cash, fees");
  }

  @Test
  void theActionLinePointsAtSettlementWhenQuantitiesMoved() {
    var traded =
        tuk75On20260901().toBuilder().navFlow(navFlow(new BigDecimal("5888679.04"), true)).build();

    var message =
        new BreachMessageFormatter(traded, false, RedemptionCycleHint.ordinaryDay()).format();

    assertThat(message)
        .contains("Quantities moved today — check trade settlement (cash paid vs marked value)");
  }

  @Test
  void theActionLineSaysTheNavReconcilesWhenOnlyTheModelTdBreached() {
    var explained = tuk75On20260901().toBuilder().navResidualBreach(false).build();

    var message =
        new BreachMessageFormatter(explained, false, RedemptionCycleHint.ordinaryDay()).format();

    assertThat(message)
        .contains("the NAV itself reconciles")
        .contains("the gap is model-vs-fund weighting, not the NAV calculation");
  }

  @Test
  void theGenericActionLineRemainsWhenNoBridgeCouldBeBuilt() {
    var noBridge = tuk75On20260901().toBuilder().navFlow(null).build();

    var message =
        new BreachMessageFormatter(noBridge, false, RedemptionCycleHint.ordinaryDay()).format();

    assertThat(message)
        .contains("Action: check NAV calculation — weights, prices, cash, fees")
        .doesNotContain("NAV bridge (EUR)");
  }

  @Test
  void saysNothingAboutCyclesOnAnOrdinaryDay() {
    var message =
        new BreachMessageFormatter(tuk75On20260901(), false, RedemptionCycleHint.ordinaryDay())
            .format();

    assertThat(message).doesNotContain("PEVA/RAVA").contains("NAV bridge (EUR)");
  }

  @Test
  void aBenchmarkCheckCarriesNeitherActionLineNorBridge() {
    var benchmark = tuk75On20260901().toBuilder().checkType(BENCHMARK).build();

    var message =
        new BreachMessageFormatter(benchmark, false, RedemptionCycleHint.ordinaryDay()).format();

    assertThat(message)
        .doesNotContain("Action:")
        .doesNotContain("NAV bridge (EUR)")
        .doesNotContain("NAV residual");
  }

  @Test
  void aHoldingsVsBenchmarkBreachNamesTheBenchmarksItsHoldingsWereComparedWith() {
    var bondFund =
        tuk75On20260901().toBuilder()
            .fund(TUK00)
            .checkType(BENCHMARK_MODEL)
            .securityAttributions(List.of())
            .benchmarkNames(List.of("EUN4", "EUNA"))
            .build();

    var message =
        new BreachMessageFormatter(bondFund, false, RedemptionCycleHint.ordinaryDay()).format();

    assertThat(message)
        .contains(
            "\n  Holdings vs their benchmarks: EUN4, EUNA. A holding and its benchmark can follow")
        .doesNotContain("MSCI World/EM");
  }

  @Test
  void aHoldingsVsBenchmarkBreachWithNoBenchmarkNamedStillSaysWhatItCompared() {
    var benchmarkModel =
        tuk75On20260901().toBuilder()
            .checkType(BENCHMARK_MODEL)
            .securityAttributions(List.of())
            .build();

    var message =
        new BreachMessageFormatter(benchmarkModel, false, RedemptionCycleHint.ordinaryDay())
            .format();

    assertThat(message)
        .contains("\n  Holdings vs their benchmarks. A holding and its benchmark can follow")
        .doesNotContain("MSCI World/EM");
  }

  @Test
  void aHoldingsVsBenchmarkBreachOpensAsANoticeSinceTheSisekordSetsItNoLimit() {
    var benchmarkModel =
        tuk75On20260901().toBuilder()
            .checkType(BENCHMARK_MODEL)
            .securityAttributions(List.of())
            .build();

    var message =
        new BreachMessageFormatter(benchmarkModel, false, RedemptionCycleHint.ordinaryDay())
            .format();

    assertThat(message)
        .startsWith("\n⚠️ [TUK75] BENCHMARK_MODEL 2026-09-01: TD=")
        .doesNotContain("🛑");
  }

  @Test
  void aFundVsIndexBreachOpensAsANoticeSinceTheSisekordSetsItNoLimitEither() {
    var benchmark = tuk75On20260901().toBuilder().checkType(BENCHMARK).build();

    var message =
        new BreachMessageFormatter(benchmark, false, RedemptionCycleHint.ordinaryDay()).format();

    assertThat(message).startsWith("\n⚠️ [TUK75] BENCHMARK 2026-09-01: TD=");
  }

  @Test
  void aModelPortfolioBreachOpensAsABreachSinceTheSisekordSetsItALimit() {
    var message =
        new BreachMessageFormatter(tuk75On20260901(), false, RedemptionCycleHint.ordinaryDay())
            .format();

    assertThat(message).startsWith("\n🛑 [TUK75] MODEL_PORTFOLIO 2026-09-01: TD=");
  }

  @Test
  void saysSoWhenNoHoldingMovedInPriceEither() {
    var frozen =
        tuk75On20260901().toBuilder()
            .navFlow(navFlow(new BigDecimal("5888679.04"), false, BigDecimal.ZERO))
            .build();

    var message =
        new BreachMessageFormatter(frozen, false, RedemptionCycleHint.ordinaryDay()).format();

    assertThat(message)
        .contains("No security quantity changed")
        .contains("No holding moved in price either.");
  }

  @Test
  void namesTheR17PikAlongsideTheRavaPayout() {
    var message =
        new BreachMessageFormatter(
                tuk75On20260901(),
                false,
                new RedemptionCycleHint(
                    true, new BigDecimal("5928109.00"), new BigDecimal("412000.00")))
            .format();

    assertThat(message).contains("R21 RAVA payout").contains("R17 PIK").contains("412,000.00");
  }

  @Test
  void cycleFiguresStillGetNamedWhenNoBridgeCouldBeBuilt() {
    var noBridge = tuk75On20260901().toBuilder().navFlow(null).build();

    var message =
        new BreachMessageFormatter(
                noBridge, false, new RedemptionCycleHint(true, new BigDecimal("5928109.00"), null))
            .format();

    assertThat(message)
        .contains("R21 RAVA payout")
        .doesNotContain("that is the unexplained amount")
        .doesNotContain("look wider than the redemption leg");
  }

  @Test
  void aPayoutThatDoesNotMatchSendsTheSearchWider() {
    var message =
        new BreachMessageFormatter(
                tuk75On20260901(),
                false,
                new RedemptionCycleHint(true, new BigDecimal("120000.00"), null))
            .format();

    assertThat(message)
        .contains("R21 RAVA payout")
        .contains("does not account for the unexplained amount")
        .doesNotContain("that is the unexplained amount");
  }

  @Test
  void aCycleThatMovedNoMoneyCannotExplainAnything() {
    var message =
        new BreachMessageFormatter(
                tuk75On20260901(), false, new RedemptionCycleHint(true, BigDecimal.ZERO, null))
            .format();

    assertThat(message)
        .contains("does not account for the unexplained amount")
        .doesNotContain("that is the unexplained amount");
  }

  @Test
  void aHoldingStaleOnBothLegsIsNamedAsCancellingOutRatherThanListedPlainly() {
    var benchmarkModel =
        tuk75On20260901().toBuilder()
            .checkType(BENCHMARK_MODEL)
            .securityAttributions(
                List.of(
                    benchmarkAttribution("IE00BFG1TM61", "0", "0"),
                    benchmarkAttribution("IE000I9HGDZ3", "0.0009", "-0.0022")))
            .build();

    var message =
        new BreachMessageFormatter(benchmarkModel, false, RedemptionCycleHint.ordinaryDay())
            .format();

    assertThat(message)
        .contains("IE00BFG1TM61: instrument 0.00%, index 0.00%")
        .contains("stale on both legs, cancels out — not the cause");
  }

  @Test
  void aHoldingFlatAgainstAMovingIndexIsNotDismissedAsStale() {
    var benchmarkModel =
        tuk75On20260901().toBuilder()
            .checkType(BENCHMARK_MODEL)
            .securityAttributions(List.of(benchmarkAttribution("IE00BFG1TM61", "0", "-0.0022")))
            .build();

    var message =
        new BreachMessageFormatter(benchmarkModel, false, RedemptionCycleHint.ordinaryDay())
            .format();

    assertThat(message).doesNotContain("cancels out");
  }

  @Test
  void aHoldingMeasuredAgainstAnOutOfDateIndexPriceNamesTheMissingDateAndTheOneUsed() {
    var benchmarkModel =
        tuk75On20260901().toBuilder()
            .checkType(BENCHMARK_MODEL)
            .securityAttributions(
                List.of(
                    benchmarkAttribution(
                        "IE000I9HGDZ3",
                        "0.0214",
                        "0",
                        List.of(
                            new StaleBenchmarkPrice(
                                "IE00B4L5Y983",
                                LocalDate.of(2026, 11, 11),
                                LocalDate.of(2026, 11, 10)))),
                    benchmarkAttribution("IE00BKPTWY98", "0.0195", "0.0189")))
            .build();

    var message =
        new BreachMessageFormatter(benchmarkModel, false, RedemptionCycleHint.ordinaryDay())
            .format();

    assertThat(message)
        .contains(
            "\n  IE000I9HGDZ3: instrument +2.14%, index 0.00%, contributes 0.00% to TD"
                + " — index price out of date: IE00B4L5Y983 has no price for 2026-11-11 in any"
                + " source, used 2026-11-10\n")
        .containsOnlyOnce("out of date");
  }

  private SecurityAttribution benchmarkAttribution(
      String isin, String securityReturn, String benchmarkReturn) {
    return benchmarkAttribution(isin, securityReturn, benchmarkReturn, List.of());
  }

  private SecurityAttribution benchmarkAttribution(
      String isin,
      String securityReturn,
      String benchmarkReturn,
      List<StaleBenchmarkPrice> staleBenchmarkPrices) {
    return new SecurityAttribution(
        isin,
        BigDecimal.ZERO,
        BigDecimal.ZERO,
        null,
        new BigDecimal(securityReturn),
        new BigDecimal(benchmarkReturn),
        BigDecimal.ZERO,
        staleBenchmarkPrices);
  }

  @Test
  void theBridgeNamesWhatTheTradesWereWorthWhenQuantitiesMoved() {
    var traded =
        tuk75On20260901().toBuilder()
            .navFlow(
                navFlow(
                    new BigDecimal("5888679.04"),
                    true,
                    new BigDecimal("-1735979.79"),
                    new BigDecimal("-4045261.18")))
            .build();

    var message =
        new BreachMessageFormatter(traded, false, RedemptionCycleHint.ordinaryDay()).format();

    assertThat(message).contains("Trades moved").contains("-4,045,261.18");
  }

  @Test
  void theBridgeMakesTheTradeNettingConditionalOnTheCashLegBeingOnTheReport() {
    var traded =
        tuk75On20260901().toBuilder()
            .navFlow(
                navFlow(
                    new BigDecimal("5888679.04"),
                    true,
                    new BigDecimal("-1735979.79"),
                    new BigDecimal("-4045261.18")))
            .build();

    var message =
        new BreachMessageFormatter(traded, false, RedemptionCycleHint.ordinaryDay()).format();

    assertThat(message)
        .contains("nets out of net assets only if the cash leg is on the same report")
        .contains("if it is not, the whole amount reaches UNEXPLAINED")
        .contains("check trade settlement");
  }

  @Test
  void theBridgeNamesTheInstrumentsItCouldNotMarkRatherThanReportingThePartialFigureAsWhole() {
    var traded =
        tuk75On20260901().toBuilder()
            .navFlow(
                navFlow(
                    new BigDecimal("5888679.04"),
                    true,
                    new BigDecimal("-1735979.79"),
                    new TradeFlow(BigDecimal.ZERO, List.of("IE0009FT4LX4"))))
            .build();

    var message =
        new BreachMessageFormatter(traded, false, RedemptionCycleHint.ordinaryDay()).format();

    assertThat(message)
        .contains("excluding IE0009FT4LX4")
        .contains("nothing prices them, so the figure is partial");
  }

  private TrackingDifferenceResult tuk75On20260901() {
    return TrackingDifferenceResult.builder()
        .fund(TUK75)
        .checkDate(EXECUTION_DATE)
        .checkType(MODEL_PORTFOLIO)
        .trackingDifference(new BigDecimal("0.005239"))
        .fundReturn(new BigDecimal("0.003680"))
        .benchmarkReturn(new BigDecimal("-0.001559"))
        .breach(true)
        .navResidual(new BigDecimal("0.005226"))
        .navResidualBreach(true)
        .bodImpliedFundReturn(new BigDecimal("-0.001546"))
        .cashDrag(BigDecimal.ZERO)
        .feeDrag(new BigDecimal("-0.000006"))
        .residual(new BigDecimal("0.005226"))
        .securityAttributions(
            List.of(
                attribution("IE000QWCYQT0", "-0.0068", "-0.0031"),
                attribution("IE000I9HGDZ3", "0.0009", "-0.0022"),
                attribution("IE00BFG1TM61", "0.0018", "0"),
                attribution("IE00BKPTWY98", "0.0040", "0")))
        .navFlow(navFlow(new BigDecimal("5888679.04"), false))
        .build();
  }

  private NavFlowReconciliation navFlow(BigDecimal unexplained, boolean securityQuantitiesChanged) {
    return navFlow(unexplained, securityQuantitiesChanged, new BigDecimal("-1735979.79"));
  }

  private NavFlowReconciliation navFlow(
      BigDecimal unexplained, boolean securityQuantitiesChanged, BigDecimal marketPnl) {
    return navFlow(unexplained, securityQuantitiesChanged, marketPnl, BigDecimal.ZERO);
  }

  private NavFlowReconciliation navFlow(
      BigDecimal unexplained,
      boolean securityQuantitiesChanged,
      BigDecimal marketPnl,
      BigDecimal tradeFlow) {
    return navFlow(
        unexplained, securityQuantitiesChanged, marketPnl, new TradeFlow(tradeFlow, List.of()));
  }

  private NavFlowReconciliation navFlow(
      BigDecimal unexplained,
      boolean securityQuantitiesChanged,
      BigDecimal marketPnl,
      TradeFlow tradeFlow) {
    return new NavFlowReconciliation(
        new BigDecimal("1126972502.00"),
        new BigDecimal("1142837314.33"),
        marketPnl,
        tradeFlow,
        new BigDecimal("7306865.600"),
        new BigDecimal("11718531.79"),
        new BigDecimal("6418.71"),
        unexplained,
        unexplained.divide(new BigDecimal("1126972502.00"), 6, RoundingMode.HALF_UP),
        securityQuantitiesChanged);
  }

  private SecurityAttribution attribution(String isin, String weightDiff, String securityReturn) {
    return new SecurityAttribution(
        isin,
        BigDecimal.ZERO,
        BigDecimal.ZERO,
        new BigDecimal(weightDiff),
        new BigDecimal(securityReturn),
        null,
        BigDecimal.ZERO,
        List.of());
  }
}
