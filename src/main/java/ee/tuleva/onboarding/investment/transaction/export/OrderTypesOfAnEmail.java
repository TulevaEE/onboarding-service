package ee.tuleva.onboarding.investment.transaction.export;

import static java.util.stream.Collectors.toCollection;

import ee.tuleva.onboarding.investment.transaction.OrderType;
import ee.tuleva.onboarding.investment.transaction.TransactionBatchRefusedException;
import ee.tuleva.onboarding.investment.transaction.TransactionOrder;
import java.util.EnumSet;
import java.util.Set;

final class OrderTypesOfAnEmail {

  private OrderTypesOfAnEmail() {}

  static Set<OrderType> all(DraftDay day, OrderEmail email) {
    return day.orders().stream()
        .filter(email::carries)
        .map(TransactionOrder::getOrderType)
        .collect(toCollection(() -> EnumSet.noneOf(OrderType.class)));
  }

  static OrderType theOne(DraftDay day, OrderEmail email) {
    Set<OrderType> orderTypes = all(day, email);
    if (orderTypes.size() != 1) {
      throw new TransactionBatchRefusedException(
          "The email gives one order type for all its orders, set every order of it to the same"
              + " type: email="
              + email
              + ", orderTypes="
              + orderTypes);
    }
    return orderTypes.iterator().next();
  }

  static String wordingOf(OrderType orderType) {
    return switch (orderType) {
      case MOC -> "Market on Close (MOC)";
      case NAV -> "NAV";
      case RISK -> "RISK";
    };
  }
}
