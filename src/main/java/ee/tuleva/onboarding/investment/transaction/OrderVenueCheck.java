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
import org.jspecify.annotations.Nullable;

@NullMarked
final class OrderVenueCheck {

  private OrderVenueCheck() {}

  static List<PreTradeFinding> venues(
      List<TransactionOrder> orders,
      Map<String, OrderVenue> modelVenues,
      Map<String, OrderVenue> venuesAfterOverrides) {
    return orders.stream()
        .sorted(Comparator.comparing(TransactionOrder::getInstrumentIsin))
        .flatMap(order -> venue(order, modelVenues, venuesAfterOverrides).stream())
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
                    "%s %s goes out as RISK, not MOC or closing NAV: say why in the order email"
                        .formatted(order.getTransactionType(), order.getInstrumentIsin())))
        .toList();
  }

  private static Optional<PreTradeFinding> venue(
      TransactionOrder order,
      Map<String, OrderVenue> modelVenues,
      Map<String, OrderVenue> venuesAfterOverrides) {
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
    return Optional.of(
        PreTradeFinding.warning(
            VENUE_AND_ORDER_TYPE,
            VENUE,
            isin,
            venue == venuesAfterOverrides.get(isin)
                ? "ETF %s goes to %s by the run's venue override, the model names %s"
                    .formatted(isin, venue, named(modelVenue))
                : ("ETF %s goes to %s, the one venue the model's ETFs trade on, the model names no"
                        + " venue for it")
                    .formatted(isin, venue)));
  }

  private static String named(@Nullable OrderVenue venue) {
    return venue == null ? "no venue" : venue.name();
  }
}
