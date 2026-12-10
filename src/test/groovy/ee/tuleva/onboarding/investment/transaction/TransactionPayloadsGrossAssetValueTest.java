package ee.tuleva.onboarding.investment.transaction;

import static ee.tuleva.onboarding.investment.transaction.LimitStatus.OK;
import static ee.tuleva.onboarding.investment.transaction.TransactionMode.REBALANCE;
import static ee.tuleva.onboarding.tulevafund.TulevaFund.TUK75;
import static java.math.BigDecimal.ZERO;
import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class TransactionPayloadsGrossAssetValueTest {

  private static final FundTransactionInput INPUT =
      FundTransactionInput.builder()
          .fund(TUK75)
          .positions(
              List.of(
                  new PositionSnapshot("IE00A", new BigDecimal("550000")),
                  new PositionSnapshot("IE00B", new BigDecimal("440000"))))
          .excludedPositions(List.of(new PositionSnapshot("IE00C", new BigDecimal("10000"))))
          .modelWeights(
              List.of(
                  new ModelWeight("IE00A", new BigDecimal("0.50")),
                  new ModelWeight("IE00B", new BigDecimal("0.50"))))
          .grossPortfolioValue(new BigDecimal("1000000"))
          .cashBuffer(ZERO)
          .liabilities(new BigDecimal("50000"))
          .receivables(new BigDecimal("100000"))
          .freeCash(ZERO)
          .minTransactionThreshold(new BigDecimal("5000"))
          .build();

  @Test
  @SuppressWarnings("unchecked")
  void theInputRecordsTheGrossAssetValueAndEachPositionsShareOfIt() {
    var payload = TransactionInputPayloads.serializeInput(INPUT, Map.of());

    assertThat(payload).containsEntry("grossAssetValue", "1100000");
    assertThat((List<Map<String, Object>>) payload.get("positions"))
        .extracting(position -> position.get("currentWeight"))
        .containsExactly("0.500000", "0.400000");
    assertThat((List<Map<String, Object>>) payload.get("excludedPositions"))
        .extracting(position -> position.get("currentWeight"))
        .containsExactly("0.009091");
  }

  @Test
  @SuppressWarnings("unchecked")
  void theModelDriftMeasuresWeightsAndTargetsAsSharesOfTheGrossAssetValue() {
    var trades =
        List.of(
            new TradeCalculation("IE00A", new BigDecimal("-55000"), new BigDecimal("0.450000"), OK),
            new TradeCalculation("IE00B", new BigDecimal("55000"), new BigDecimal("0.450000"), OK));
    var result =
        new FundCalculationResult(
            TUK75, REBALANCE, INPUT, trades, new BigDecimal("990000"), null, List.of());

    var drift = TransactionAuditPayloads.serializeModelDrift(INPUT, result);

    assertThat((List<Map<String, Object>>) drift.get("positions"))
        .satisfiesExactly(
            indexFund ->
                assertThat(indexFund)
                    .containsEntry("targetWeight", "0.450000")
                    .containsEntry("weightBefore", "0.500000"),
            otherFund ->
                assertThat(otherFund)
                    .containsEntry("targetWeight", "0.450000")
                    .containsEntry("weightBefore", "0.400000"),
            excluded -> assertThat(excluded).containsEntry("weightBefore", "0.009091"));
  }
}
