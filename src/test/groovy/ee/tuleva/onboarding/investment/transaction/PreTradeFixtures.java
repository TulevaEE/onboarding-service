package ee.tuleva.onboarding.investment.transaction;

import static ee.tuleva.onboarding.investment.transaction.InstrumentType.ETF;
import static ee.tuleva.onboarding.investment.transaction.OrderVenue.SEB;
import static ee.tuleva.onboarding.tulevafund.TulevaFund.TUK75;
import static java.math.BigDecimal.ZERO;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.Set;

final class PreTradeFixtures {

  static final String FUND_A = "IE00000000A1";
  static final String FUND_B = "IE00000000B2";
  static final String FUND_C = "IE00000000C3";

  private PreTradeFixtures() {}

  static FundTransactionInput.FundTransactionInputBuilder holding(
      Map<String, String> marketValues, String cash) {
    List<PositionSnapshot> positions =
        marketValues.entrySet().stream()
            .sorted(Map.Entry.comparingByKey())
            .map(entry -> new PositionSnapshot(entry.getKey(), new BigDecimal(entry.getValue())))
            .toList();
    BigDecimal securities =
        positions.stream().map(PositionSnapshot::marketValue).reduce(ZERO, BigDecimal::add);
    return FundTransactionInput.builder()
        .fund(TUK75)
        .positions(positions)
        .modelWeights(List.of())
        .grossPortfolioValue(securities.add(new BigDecimal(cash)))
        .cashBuffer(ZERO)
        .liabilities(ZERO)
        .freeCash(ZERO)
        .minTransactionThreshold(new BigDecimal("1000"))
        .positionLimits(Map.of())
        .fastSellIsins(Set.of());
  }

  static List<ModelWeight> model(String... isinsAndWeights) {
    return java.util.stream.IntStream.range(0, isinsAndWeights.length / 2)
        .mapToObj(
            i ->
                new ModelWeight(isinsAndWeights[2 * i], new BigDecimal(isinsAndWeights[2 * i + 1])))
        .toList();
  }

  static TransactionOrder.TransactionOrderBuilder etf(
      TransactionType side, String isin, String amount) {
    return TransactionOrder.builder()
        .fund(TUK75)
        .instrumentIsin(isin)
        .transactionType(side)
        .instrumentType(ETF)
        .orderAmount(new BigDecimal(amount))
        .orderVenue(SEB);
  }
}
