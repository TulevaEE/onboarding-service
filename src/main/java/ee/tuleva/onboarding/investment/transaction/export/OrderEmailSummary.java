package ee.tuleva.onboarding.investment.transaction.export;

import static java.math.BigDecimal.ZERO;
import static java.util.function.Predicate.not;

import ee.tuleva.onboarding.investment.transaction.TransactionOrder;
import java.math.BigDecimal;
import java.util.List;
import java.util.Objects;
import org.jspecify.annotations.Nullable;

record OrderEmailSummary(
    String key,
    OrderEmail email,
    int orderCount,
    int ordersWithoutAmount,
    BigDecimal amount,
    @Nullable String packageLine,
    SentLine sentLine) {

  static OrderEmailSummary of(OrderDay day, OrderEmail email) {
    List<TransactionOrder> orders = day.orders().stream().filter(email::carries).toList();
    List<BigDecimal> amounts =
        orders.stream()
            .filter(not(BrokerOrders::isSebFundRedemption))
            .map(TransactionOrder::getOrderAmount)
            .filter(Objects::nonNull)
            .toList();
    return new OrderEmailSummary(
        day.emailKey(email),
        email,
        orders.size(),
        orders.size() - amounts.size(),
        amounts.stream().reduce(ZERO, BigDecimal::add),
        day.dayPackage().line(day.tradeDate()),
        day.dayPackage().sentLine());
  }

  OrderEmailSummary sentAgain() {
    return new OrderEmailSummary(
        key, email, orderCount, ordersWithoutAmount, amount, packageLine, SentLine.PER_EMAIL);
  }
}
