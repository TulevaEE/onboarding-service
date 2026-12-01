package ee.tuleva.onboarding.investment.fees.instrument;

import static ee.tuleva.onboarding.investment.transaction.TransactionType.BUY;
import static ee.tuleva.onboarding.investment.transaction.TransactionType.SELL;
import static java.math.BigDecimal.ZERO;

import ee.tuleva.onboarding.investment.transaction.OpenTrade;
import ee.tuleva.onboarding.investment.transaction.OpenTrades;
import ee.tuleva.onboarding.investment.transaction.TransactionType;
import ee.tuleva.onboarding.tulevafund.TulevaFund;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

record SebHoldings(TulevaFund fund, SebPositions positions, OpenTrades openTrades) {

  LocalDate positionDate() {
    return positions.positionDate();
  }

  boolean everyRowIsRead() {
    return openTrades.unattributedClientNames().isEmpty()
        && !openTrades.fundsWithIncompleteRows().contains(fund)
        && openTrades.of(fund).stream().map(OpenTrade::isin).allMatch(Objects::nonNull);
  }

  Optional<BigDecimal> settledUnitsOf(String isin) {
    var openTradesOfTheInstrument = openTradesOf(isin);
    if (!everyRowIsRead()
        || positions.quantityUnknown(isin)
        || openTradesOfTheInstrument.stream().map(OpenTrade::quantity).anyMatch(Objects::isNull)
        || (openTradesOfTheInstrument.isEmpty() && !positions.reports(isin))) {
      return Optional.empty();
    }
    return Optional.of(
        positions
            .units()
            .getOrDefault(isin, ZERO)
            .subtract(quantity(openTradesOfTheInstrument, BUY))
            .add(quantity(openTradesOfTheInstrument, SELL)));
  }

  Optional<BigDecimal> settledUnitsTakingAnUnreportedInstrumentAsNotHeld(String isin) {
    return everyRowIsRead()
            && !positions.reports(isin)
            && !positions.quantityUnknown(isin)
            && openTradesOf(isin).isEmpty()
        ? Optional.of(ZERO)
        : settledUnitsOf(isin);
  }

  private List<OpenTrade> openTradesOf(String isin) {
    return openTrades.of(fund).stream().filter(trade -> isin.equals(trade.isin())).toList();
  }

  private static BigDecimal quantity(List<OpenTrade> trades, TransactionType side) {
    return trades.stream()
        .filter(trade -> trade.side() == side)
        .map(OpenTrade::quantity)
        .filter(Objects::nonNull)
        .reduce(ZERO, BigDecimal::add);
  }
}
