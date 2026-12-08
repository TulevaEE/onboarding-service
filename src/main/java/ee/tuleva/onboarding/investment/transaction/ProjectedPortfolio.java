package ee.tuleva.onboarding.investment.transaction;

import static ee.tuleva.onboarding.investment.transaction.TransactionType.BUY;
import static java.math.BigDecimal.ZERO;
import static java.math.RoundingMode.HALF_UP;
import static java.util.stream.Collectors.toMap;

import java.math.BigDecimal;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.stream.Stream;
import org.jspecify.annotations.NullMarked;

@NullMarked
record ProjectedPortfolio(
    Map<String, BigDecimal> valuesBefore,
    Map<String, BigDecimal> valuesAfter,
    BigDecimal cashBefore,
    BigDecimal cashAfter,
    BigDecimal netAssets,
    BigDecimal grossAssets) {

  private static final int WEIGHT_SCALE = 10;

  static ProjectedPortfolio of(FundTransactionInput input, List<TransactionOrder> orders) {
    List<PositionSnapshot> held =
        Stream.concat(input.positions().stream(), input.excludedPositions().stream()).toList();
    BigDecimal securities =
        held.stream().map(PositionSnapshot::marketValue).reduce(ZERO, BigDecimal::add);
    BigDecimal cash =
        input
            .grossPortfolioValue()
            .subtract(securities)
            .subtract(input.liabilities())
            .add(input.receivables());
    Map<String, BigDecimal> before =
        held.stream()
            .filter(position -> position.isin() != null)
            .collect(
                toMap(
                    position -> Objects.requireNonNull(position.isin()),
                    PositionSnapshot::marketValue,
                    BigDecimal::add,
                    HashMap::new));
    Map<String, BigDecimal> after = new HashMap<>(before);
    orders.forEach(order -> after.merge(order.getInstrumentIsin(), signed(order), BigDecimal::add));
    BigDecimal traded =
        orders.stream().map(ProjectedPortfolio::signed).reduce(ZERO, BigDecimal::add);
    return new ProjectedPortfolio(
        Map.copyOf(before),
        Map.copyOf(after),
        cash,
        cash.subtract(traded),
        securities.add(cash),
        input.grossPortfolioValue());
  }

  private static BigDecimal signed(TransactionOrder order) {
    BigDecimal amount = order.getOrderAmount();
    if (amount == null) {
      throw new IllegalStateException(
          "Order without an amount cannot be projected: isin=" + order.getInstrumentIsin());
    }
    return order.getTransactionType() == BUY ? amount : amount.negate();
  }

  BigDecimal weightBefore(String isin) {
    return share(valuesBefore.getOrDefault(isin, ZERO));
  }

  BigDecimal weightAfter(String isin) {
    return share(valuesAfter.getOrDefault(isin, ZERO));
  }

  BigDecimal valueAfter(String isin) {
    return valuesAfter.getOrDefault(isin, ZERO);
  }

  BigDecimal shareOfAssetsBefore(String isin) {
    return valuesBefore.getOrDefault(isin, ZERO).divide(grossAssets, WEIGHT_SCALE, HALF_UP);
  }

  BigDecimal shareOfAssetsAfter(String isin) {
    return valuesAfter.getOrDefault(isin, ZERO).divide(grossAssets, WEIGHT_SCALE, HALF_UP);
  }

  BigDecimal cashWeightBefore() {
    return share(cashBefore);
  }

  BigDecimal cashWeightAfter() {
    return share(cashAfter);
  }

  BigDecimal share(BigDecimal value) {
    return value.divide(netAssets, WEIGHT_SCALE, HALF_UP);
  }
}
