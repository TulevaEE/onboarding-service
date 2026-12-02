package ee.tuleva.onboarding.investment.fees.instrument;

import static ee.tuleva.onboarding.investment.transaction.TransactionType.BUY;
import static ee.tuleva.onboarding.investment.transaction.TransactionType.SELL;
import static java.math.BigDecimal.ZERO;
import static java.math.RoundingMode.HALF_UP;
import static java.util.stream.Collectors.toMap;
import static java.util.stream.Collectors.toSet;

import ee.tuleva.onboarding.investment.position.FundPosition;
import ee.tuleva.onboarding.investment.transaction.OpenTrade;
import ee.tuleva.onboarding.investment.transaction.OpenTrades;
import ee.tuleva.onboarding.investment.transaction.TransactionType;
import ee.tuleva.onboarding.tulevafund.TulevaFund;
import java.math.BigDecimal;
import java.math.MathContext;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Stream;

record SebHoldings(
    TulevaFund fund,
    LocalDate positionDate,
    Map<String, BigDecimal> positionUnits,
    Set<String> isinsReportedWithoutAQuantity,
    OpenTrades openTrades) {

  private static final MathContext SIGNIFICANT_DIGITS_SEB_REPORTS_TRADE_QUANTITIES_IN =
      new MathContext(10, HALF_UP);

  static SebHoldings of(
      TulevaFund fund,
      LocalDate positionDate,
      List<FundPosition> securities,
      OpenTrades openTrades) {
    return new SebHoldings(
        fund,
        positionDate,
        positionUnits(securities),
        isinsReportedWithoutAQuantity(securities),
        openTrades);
  }

  private static Map<String, BigDecimal> positionUnits(List<FundPosition> securities) {
    return securities.stream()
        .flatMap(SebHoldings::unitsOf)
        .collect(toMap(Map.Entry::getKey, Map.Entry::getValue, BigDecimal::add));
  }

  private static Stream<Map.Entry<String, BigDecimal>> unitsOf(FundPosition position) {
    var isin = position.getAccountId();
    var quantity = position.getQuantity();
    return isin == null || quantity == null ? Stream.empty() : Stream.of(Map.entry(isin, quantity));
  }

  private static Set<String> isinsReportedWithoutAQuantity(List<FundPosition> securities) {
    return securities.stream()
        .filter(position -> position.getQuantity() == null)
        .map(FundPosition::getAccountId)
        .filter(Objects::nonNull)
        .collect(toSet());
  }

  boolean everyRowIsRead() {
    return openTrades.unattributedClientNames().isEmpty()
        && !openTrades.fundsWithIncompleteRows().contains(fund)
        && openTrades.of(fund).stream().map(OpenTrade::isin).allMatch(Objects::nonNull);
  }

  Optional<BigDecimal> settledUnitsOf(String isin) {
    var openTradesOfTheInstrument =
        openTrades.of(fund).stream().filter(trade -> isin.equals(trade.isin())).toList();
    if (!everyRowIsRead()
        || isinsReportedWithoutAQuantity.contains(isin)
        || openTradesOfTheInstrument.stream().map(OpenTrade::quantity).anyMatch(Objects::isNull)
        || (openTradesOfTheInstrument.isEmpty() && !positionUnits.containsKey(isin))) {
      return Optional.empty();
    }
    var position = positionUnits.getOrDefault(isin, ZERO);
    var bought = quantity(openTradesOfTheInstrument, BUY);
    var sold = quantity(openTradesOfTheInstrument, SELL);
    var settled = position.subtract(bought).add(sold);
    return Optional.of(
        settled.signum() < 0 && nothingSettledAtTheTradesPrecision(position, bought, sold)
            ? ZERO
            : settled);
  }

  private static boolean nothingSettledAtTheTradesPrecision(
      BigDecimal position, BigDecimal bought, BigDecimal sold) {
    return position
            .round(SIGNIFICANT_DIGITS_SEB_REPORTS_TRADE_QUANTITIES_IN)
            .subtract(bought)
            .add(sold)
            .signum()
        >= 0;
  }

  private static BigDecimal quantity(List<OpenTrade> trades, TransactionType side) {
    return trades.stream()
        .filter(trade -> trade.side() == side)
        .map(OpenTrade::quantity)
        .filter(Objects::nonNull)
        .reduce(ZERO, BigDecimal::add);
  }
}
