package ee.tuleva.onboarding.investment.transaction;

import static ee.tuleva.onboarding.investment.transaction.InstrumentType.ETF;
import static ee.tuleva.onboarding.investment.transaction.InstrumentType.FUND;
import static ee.tuleva.onboarding.investment.transaction.OrderType.RISK;
import static ee.tuleva.onboarding.investment.transaction.OrderVenue.SEB;
import static ee.tuleva.onboarding.investment.transaction.PreTradeCheck.VENUE_AND_ORDER_TYPE;
import static ee.tuleva.onboarding.investment.transaction.PreTradeFindingKind.ETF_ORDER_TYPE;
import static ee.tuleva.onboarding.investment.transaction.PreTradeFindingKind.VENUE;

import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.jspecify.annotations.NullMarked;

@NullMarked
final class OrderVenueCheck {

  private OrderVenueCheck() {}

  static List<PreTradeFinding> venues(
      List<TransactionOrder> orders, Map<String, OrderVenue> modelVenues) {
    return orders.stream()
        .sorted(Comparator.comparing(TransactionOrder::getInstrumentIsin))
        .flatMap(order -> venue(order, modelVenues).stream())
        .toList();
  }

  static List<PreTradeFinding> orderTypes(List<TransactionOrder> orders) {
    return orders.stream()
        .filter(order -> order.getInstrumentType() == ETF && order.getOrderType() == RISK)
        .sorted(Comparator.comparing(TransactionOrder::getInstrumentIsin))
        .map(
            order ->
                PreTradeFinding.warning(
                    VENUE_AND_ORDER_TYPE,
                    ETF_ORDER_TYPE,
                    order.getInstrumentIsin(),
                    "%s %s goes out as RISK, not MOC or closing NAV (sisekord 4 p 2.10.2):"
                            .formatted(order.getTransactionType(), order.getInstrumentIsin())
                        + " say why in the order email"))
        .toList();
  }

  private static Optional<PreTradeFinding> venue(
      TransactionOrder order, Map<String, OrderVenue> modelVenues) {
    String isin = order.getInstrumentIsin();
    OrderVenue venue = order.getOrderVenue();
    if (order.getInstrumentType() == FUND) {
      return venue == SEB
          ? Optional.empty()
          : Optional.of(
              PreTradeFinding.error(
                  VENUE_AND_ORDER_TYPE,
                  VENUE,
                  isin,
                  "Index fund %s goes to %s, index funds go through SEB".formatted(isin, venue)));
    }
    OrderVenue modelVenue = modelVenues.get(isin);
    if (venue == modelVenue) {
      return Optional.empty();
    }
    if (venue == SEB) {
      return Optional.of(
          PreTradeFinding.warning(
              VENUE_AND_ORDER_TYPE,
              VENUE,
              isin,
              "ETF %s goes through SEB, the model names %s"
                  .formatted(isin, modelVenue == null ? "no venue" : modelVenue)));
    }
    return Optional.of(
        PreTradeFinding.error(
            VENUE_AND_ORDER_TYPE,
            VENUE,
            isin,
            "ETF %s goes to %s, the model names %s"
                .formatted(isin, venue, modelVenue == null ? "no venue" : modelVenue)));
  }
}
