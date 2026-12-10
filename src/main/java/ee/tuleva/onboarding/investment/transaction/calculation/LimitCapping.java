package ee.tuleva.onboarding.investment.transaction.calculation;

import static ee.tuleva.onboarding.investment.transaction.LimitStatus.HARD_LIMIT_CAPPED;
import static ee.tuleva.onboarding.investment.transaction.LimitStatus.HARD_LIMIT_EXCEEDED;
import static ee.tuleva.onboarding.investment.transaction.LimitStatus.OK;
import static ee.tuleva.onboarding.investment.transaction.LimitStatus.SOFT_LIMIT_EXCEEDED;
import static ee.tuleva.onboarding.investment.transaction.calculation.HeadroomRedistribution.hardLimitHeadroom;
import static ee.tuleva.onboarding.investment.transaction.calculation.TradeDistribution.MIN_MEANINGFUL_AMOUNT;
import static ee.tuleva.onboarding.investment.transaction.calculation.TradeDistribution.SCALE;
import static java.math.BigDecimal.ZERO;
import static java.math.RoundingMode.HALF_UP;
import static java.util.Objects.requireNonNull;

import ee.tuleva.onboarding.investment.transaction.FundTransactionInput;
import ee.tuleva.onboarding.investment.transaction.LimitStatus;
import ee.tuleva.onboarding.investment.transaction.PositionSnapshot;
import ee.tuleva.onboarding.investment.transaction.TradeCalculation;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import org.jspecify.annotations.NullMarked;

@NullMarked
final class LimitCapping {

  private LimitCapping() {}

  static List<TradeCalculation> applyLimits(
      FundTransactionInput input, List<BigDecimal> rawTrades) {
    List<TradeCalculation> trades = new ArrayList<>(rawTrades.size());
    for (int i = 0; i < rawTrades.size(); i++) {
      trades.add(applyLimitToTrade(input, input.positions().get(i), rawTrades.get(i)));
    }
    return List.copyOf(trades);
  }

  private static TradeCalculation applyLimitToTrade(
      FundTransactionInput input, PositionSnapshot position, BigDecimal tradeAmount) {
    BigDecimal projectedWeight = projectedWeight(input, position, tradeAmount);

    LimitStatus limitStatus = OK;
    var limits = input.positionLimits().get(position.isin());

    if (limits != null) {
      BigDecimal headroom = requireNonNull(hardLimitHeadroom(input, position));
      if (projectedWeight.compareTo(limits.hardLimit()) > 0 && tradeAmount.compareTo(ZERO) > 0) {
        tradeAmount = headroom.setScale(SCALE, HALF_UP);
        projectedWeight = projectedWeight(input, position, tradeAmount);
      }
      if (projectedWeight.compareTo(limits.hardLimit()) > 0) {
        limitStatus = HARD_LIMIT_EXCEEDED;
      } else if (usesTheWholeHeadroom(tradeAmount, headroom)) {
        limitStatus = HARD_LIMIT_CAPPED;
      } else if (projectedWeight.compareTo(limits.softLimit()) > 0) {
        limitStatus = SOFT_LIMIT_EXCEEDED;
      }
    }

    return new TradeCalculation(position.isin(), tradeAmount, projectedWeight, limitStatus);
  }

  private static boolean usesTheWholeHeadroom(BigDecimal buy, BigDecimal headroom) {
    return buy.compareTo(ZERO) > 0 && buy.add(MIN_MEANINGFUL_AMOUNT).compareTo(headroom) >= 0;
  }

  private static BigDecimal projectedWeight(
      FundTransactionInput input, PositionSnapshot position, BigDecimal tradeAmount) {
    BigDecimal netAssets = input.netAssetsOnceTradesSettle();
    if (netAssets.compareTo(ZERO) <= 0) {
      return ZERO;
    }
    return position.marketValue().add(tradeAmount).divide(netAssets, 6, HALF_UP);
  }
}
