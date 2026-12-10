package ee.tuleva.onboarding.investment.transaction;

import static ee.tuleva.onboarding.investment.transaction.InstrumentType.ETF;
import static ee.tuleva.onboarding.investment.transaction.InstrumentType.FUND;
import static ee.tuleva.onboarding.investment.transaction.PreTradeCheck.ORDER_SIZE;
import static ee.tuleva.onboarding.investment.transaction.PreTradeFindingKind.BELOW_MINIMUM_TRADE;
import static ee.tuleva.onboarding.investment.transaction.PreTradeFindingKind.NO_QUANTITY;
import static ee.tuleva.onboarding.investment.transaction.PreTradeFindingKind.QUANTITY_PRICE_MISMATCH;
import static ee.tuleva.onboarding.investment.transaction.TransactionType.BUY;
import static java.math.RoundingMode.HALF_UP;

import java.math.BigDecimal;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Stream;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

@NullMarked
final class OrderSizeCheck {

  private static final BigDecimal TWO_CENTS = new BigDecimal("0.02");
  private static final BigDecimal SMALLEST_FUND_UNIT = new BigDecimal("0.000001");

  private OrderSizeCheck() {}

  static List<PreTradeFinding> check(
      List<TransactionOrder> orders,
      BigDecimal minimumTrade,
      Map<String, @Nullable TradePrepPrice> prices) {
    return orders.stream()
        .sorted(Comparator.comparing(TransactionOrder::getInstrumentIsin))
        .flatMap(
            order ->
                Stream.concat(
                    belowMinimum(order, minimumTrade).stream(), sized(order, prices).stream()))
        .toList();
  }

  private static Optional<PreTradeFinding> belowMinimum(
      TransactionOrder order, BigDecimal minimumTrade) {
    BigDecimal amount = order.getOrderAmount();
    if (amount == null || amount.compareTo(minimumTrade) >= 0) {
      return Optional.empty();
    }
    return Optional.of(
        PreTradeFinding.warning(
            ORDER_SIZE,
            BELOW_MINIMUM_TRADE,
            order.getInstrumentIsin(),
            "%s %s EUR %s is below the minimum trade EUR %s"
                .formatted(
                    order.getTransactionType(),
                    order.getInstrumentIsin(),
                    amount.toPlainString(),
                    minimumTrade.toPlainString())));
  }

  private static Optional<PreTradeFinding> sized(
      TransactionOrder order, Map<String, @Nullable TradePrepPrice> prices) {
    if (order.getInstrumentType() == FUND && order.getTransactionType() == BUY) {
      return Optional.empty();
    }
    BigDecimal quantity = order.getOrderQuantity();
    String isin = order.getInstrumentIsin();
    if (quantity == null) {
      return Optional.of(
          PreTradeFinding.error(
              ORDER_SIZE,
              NO_QUANTITY,
              isin,
              "%s %s has no quantity, it cannot be sent"
                  .formatted(order.getTransactionType(), isin)));
    }
    TradePrepPrice resolved = prices.get(isin);
    BigDecimal price = resolved == null ? null : resolved.value();
    BigDecimal amount = order.getOrderAmount();
    if (price == null || amount == null) {
      return Optional.empty();
    }
    BigDecimal gap = quantity.multiply(price).subtract(amount).abs();
    BigDecimal tolerance = tolerance(order.getInstrumentType(), price);
    if (gap.compareTo(tolerance) <= 0) {
      return Optional.empty();
    }
    return Optional.of(
        PreTradeFinding.warning(
            ORDER_SIZE,
            QUANTITY_PRICE_MISMATCH,
            isin,
            "%s %s: quantity %s × price %s differs from the amount EUR %s by %s"
                .formatted(
                    order.getTransactionType(),
                    isin,
                    quantity.toPlainString(),
                    price.toPlainString(),
                    amount.toPlainString(),
                    gap.setScale(2, HALF_UP).toPlainString())));
  }

  private static BigDecimal tolerance(InstrumentType instrumentType, BigDecimal price) {
    BigDecimal oneUnit = instrumentType == ETF ? price : price.multiply(SMALLEST_FUND_UNIT);
    return oneUnit.max(TWO_CENTS);
  }
}
