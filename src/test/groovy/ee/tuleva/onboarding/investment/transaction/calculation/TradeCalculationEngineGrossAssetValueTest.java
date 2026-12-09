package ee.tuleva.onboarding.investment.transaction.calculation;

import static ee.tuleva.onboarding.investment.transaction.LimitStatus.HARD_LIMIT_EXCEEDED;
import static ee.tuleva.onboarding.investment.transaction.LimitStatus.OK;
import static ee.tuleva.onboarding.investment.transaction.TransactionMode.BUY;
import static ee.tuleva.onboarding.investment.transaction.TransactionMode.REBALANCE;
import static ee.tuleva.onboarding.investment.transaction.TransactionMode.SELL;
import static ee.tuleva.onboarding.tulevafund.TulevaFund.TUK75;
import static java.math.BigDecimal.ZERO;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ee.tuleva.onboarding.investment.transaction.FundTransactionInput;
import ee.tuleva.onboarding.investment.transaction.ModelWeight;
import ee.tuleva.onboarding.investment.transaction.PositionLimitSnapshot;
import ee.tuleva.onboarding.investment.transaction.PositionSnapshot;
import ee.tuleva.onboarding.investment.transaction.TradeCalculation;
import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class TradeCalculationEngineGrossAssetValueTest {

  private static final String INDEX_FUND = "IE00A";
  private static final String OTHER_FUND = "IE00B";
  private static final PositionLimitSnapshot THIRTY_PERCENT_HARD_LIMIT =
      new PositionLimitSnapshot(new BigDecimal("0.29"), new BigDecimal("0.30"));

  private final TradeCalculationEngine engine = new TradeCalculationEngine();

  @Test
  void theHardLimitHeadroomIsMeasuredAgainstTheGrossAssetValueIncludingTheReceivables() {
    var indexFund = new PositionSnapshot(INDEX_FUND, new BigDecimal("300000"));
    var input =
        FundTransactionInput.builder()
            .fund(TUK75)
            .positions(List.of(indexFund))
            .modelWeights(List.of())
            .grossPortfolioValue(new BigDecimal("1000000"))
            .cashBuffer(ZERO)
            .liabilities(new BigDecimal("50000"))
            .receivables(new BigDecimal("100000"))
            .freeCash(ZERO)
            .minTransactionThreshold(new BigDecimal("5000"))
            .positionLimits(Map.of(INDEX_FUND, THIRTY_PERCENT_HARD_LIMIT))
            .build();

    assertThat(HeadroomRedistribution.hardLimitHeadroom(input, indexFund))
        .isEqualByComparingTo("29890");
  }

  @Test
  void anOverdraftDoesNotLowerTheGrossAssetValueTheHardLimitHeadroomIsMeasuredAgainst() {
    var indexFund = new PositionSnapshot(INDEX_FUND, new BigDecimal("300000"));
    var input =
        FundTransactionInput.builder()
            .fund(TUK75)
            .positions(
                List.of(indexFund, new PositionSnapshot(OTHER_FUND, new BigDecimal("700000"))))
            .modelWeights(List.of())
            .grossPortfolioValue(new BigDecimal("950000"))
            .appliedCash(new BigDecimal("-50000"))
            .cashBuffer(ZERO)
            .liabilities(ZERO)
            .receivables(new BigDecimal("100000"))
            .freeCash(ZERO)
            .minTransactionThreshold(new BigDecimal("5000"))
            .positionLimits(Map.of(INDEX_FUND, THIRTY_PERCENT_HARD_LIMIT))
            .build();

    assertThat(HeadroomRedistribution.hardLimitHeadroom(input, indexFund))
        .isEqualByComparingTo("29890");
  }

  @Test
  void
      aPositionOverTheHardLimitOfSecuritiesAndCashButUnderItOfTheGrossAssetValueIsWithinItsLimit() {
    var input = heldAtModelWeights("310000", "690000");

    var indexFundTrade = trade(engine.calculate(input, REBALANCE).trades(), INDEX_FUND);

    assertThat(indexFundTrade)
        .usingRecursiveComparison()
        .withComparatorForType(BigDecimal::compareTo, BigDecimal.class)
        .isEqualTo(new TradeCalculation(INDEX_FUND, ZERO, new BigDecimal("0.281818"), OK));
  }

  @Test
  void aPositionOverTheHardLimitOfTheGrossAssetValueIsOverItsHardLimit() {
    var input = heldAtModelWeights("340000", "660000");

    var indexFundTrade = trade(engine.calculate(input, REBALANCE).trades(), INDEX_FUND);

    assertThat(indexFundTrade)
        .usingRecursiveComparison()
        .withComparatorForType(BigDecimal::compareTo, BigDecimal.class)
        .isEqualTo(
            new TradeCalculation(
                INDEX_FUND, ZERO, new BigDecimal("0.309091"), HARD_LIMIT_EXCEEDED));
  }

  @Test
  void aBuyIsCutBackToTheHardLimitOfTheGrossAssetValue() {
    var input =
        FundTransactionInput.builder()
            .fund(TUK75)
            .positions(
                List.of(
                    new PositionSnapshot(INDEX_FUND, new BigDecimal("250000")),
                    new PositionSnapshot(OTHER_FUND, new BigDecimal("650000"))))
            .modelWeights(
                List.of(
                    new ModelWeight(INDEX_FUND, new BigDecimal("0.50")),
                    new ModelWeight(OTHER_FUND, new BigDecimal("0.50"))))
            .grossPortfolioValue(new BigDecimal("1000000"))
            .cashBuffer(ZERO)
            .liabilities(ZERO)
            .receivables(new BigDecimal("100000"))
            .freeCash(new BigDecimal("200000"))
            .minTransactionThreshold(new BigDecimal("5000"))
            .positionLimits(Map.of(INDEX_FUND, THIRTY_PERCENT_HARD_LIMIT))
            .build();

    var indexFundTrade = trade(engine.calculate(input, BUY).trades(), INDEX_FUND);

    assertThat(indexFundTrade.tradeAmount()).isEqualByComparingTo("79890");
    assertThat(indexFundTrade.projectedWeight()).isEqualByComparingTo("0.299900");
  }

  @Test
  void
      aSaleLeavesAPositionOverTheSoftLimitOfSecuritiesAndCashButUnderItOfTheGrossAssetValueAlone() {
    var input =
        FundTransactionInput.builder()
            .fund(TUK75)
            .positions(
                List.of(
                    new PositionSnapshot(INDEX_FUND, new BigDecimal("600000")),
                    new PositionSnapshot(OTHER_FUND, new BigDecimal("210000"))))
            .modelWeights(
                List.of(
                    new ModelWeight(INDEX_FUND, new BigDecimal("0.55")),
                    new ModelWeight(OTHER_FUND, new BigDecimal("0.15"))))
            .grossPortfolioValue(new BigDecimal("1000000"))
            .cashBuffer(ZERO)
            .liabilities(new BigDecimal("100000"))
            .receivables(new BigDecimal("100000"))
            .freeCash(new BigDecimal("-50000"))
            .minTransactionThreshold(new BigDecimal("5000"))
            .positionLimits(
                Map.of(
                    INDEX_FUND,
                    new PositionLimitSnapshot(new BigDecimal("0.10"), new BigDecimal("0.99")),
                    OTHER_FUND,
                    new PositionLimitSnapshot(new BigDecimal("0.20"), new BigDecimal("0.99"))))
            .build();

    var trades = engine.calculate(input, SELL).trades();

    assertThat(trade(trades, INDEX_FUND).tradeAmount()).isEqualByComparingTo("-50000");
    assertThat(trade(trades, OTHER_FUND).tradeAmount()).isEqualByComparingTo(ZERO);
  }

  @Test
  void
      negativeReceivablesThatTakeTheGrossAssetValueBelowZeroAreRejectedRatherThanSkippingTheLimits() {
    var input =
        FundTransactionInput.builder()
            .fund(TUK75)
            .positions(List.of(new PositionSnapshot(INDEX_FUND, new BigDecimal("300000"))))
            .modelWeights(List.of(new ModelWeight(INDEX_FUND, BigDecimal.ONE)))
            .grossPortfolioValue(new BigDecimal("1000000"))
            .cashBuffer(ZERO)
            .liabilities(ZERO)
            .receivables(new BigDecimal("-1000001"))
            .freeCash(ZERO)
            .minTransactionThreshold(new BigDecimal("5000"))
            .positionLimits(Map.of(INDEX_FUND, THIRTY_PERCENT_HARD_LIMIT))
            .build();

    assertThatThrownBy(() -> engine.calculate(input, BUY))
        .isInstanceOf(IllegalArgumentException.class);
  }

  private static FundTransactionInput heldAtModelWeights(String indexFund, String otherFund) {
    var indexFundValue = new BigDecimal(indexFund);
    var otherFundValue = new BigDecimal(otherFund);
    var securities = indexFundValue.add(otherFundValue);
    return FundTransactionInput.builder()
        .fund(TUK75)
        .positions(
            List.of(
                new PositionSnapshot(INDEX_FUND, indexFundValue),
                new PositionSnapshot(OTHER_FUND, otherFundValue)))
        .modelWeights(
            List.of(
                new ModelWeight(INDEX_FUND, indexFundValue.divide(securities)),
                new ModelWeight(OTHER_FUND, otherFundValue.divide(securities))))
        .grossPortfolioValue(securities)
        .cashBuffer(ZERO)
        .liabilities(new BigDecimal("100000"))
        .receivables(new BigDecimal("100000"))
        .freeCash(ZERO)
        .minTransactionThreshold(new BigDecimal("5000"))
        .positionLimits(Map.of(INDEX_FUND, THIRTY_PERCENT_HARD_LIMIT))
        .build();
  }

  private static TradeCalculation trade(List<TradeCalculation> trades, String isin) {
    return trades.stream().filter(trade -> trade.isin().equals(isin)).findFirst().orElseThrow();
  }
}
