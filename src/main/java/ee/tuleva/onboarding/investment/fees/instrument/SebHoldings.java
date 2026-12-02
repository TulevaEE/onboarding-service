package ee.tuleva.onboarding.investment.fees.instrument;

import static ee.tuleva.onboarding.investment.transaction.TransactionType.BUY;
import static ee.tuleva.onboarding.investment.transaction.TransactionType.SELL;
import static java.math.BigDecimal.ONE;
import static java.math.BigDecimal.ZERO;
import static java.util.stream.Collectors.toMap;
import static java.util.stream.Collectors.toSet;

import ee.tuleva.onboarding.investment.position.FundPosition;
import ee.tuleva.onboarding.investment.transaction.OpenTrade;
import ee.tuleva.onboarding.investment.transaction.OpenTrades;
import ee.tuleva.onboarding.investment.transaction.TransactionType;
import ee.tuleva.onboarding.tulevafund.TulevaFund;
import java.math.BigDecimal;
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

  private static final int SIGNIFICANT_DIGITS_SEB_REPORTS_PENDING_QUANTITIES_IN = 10;
  private static final BigDecimal HALF = new BigDecimal("0.5");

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
    var settled =
        positionUnits
            .getOrDefault(isin, ZERO)
            .subtract(quantity(openTradesOfTheInstrument, BUY))
            .add(quantity(openTradesOfTheInstrument, SELL));
    return Optional.of(
        settled.abs().compareTo(sebsRoundingOf(openTradesOfTheInstrument)) <= 0 ? ZERO : settled);
  }

  private static BigDecimal sebsRoundingOf(List<OpenTrade> trades) {
    return trades.stream()
        .map(OpenTrade::quantity)
        .filter(Objects::nonNull)
        .map(SebHoldings::halfOfTheLastDigitSebReports)
        .reduce(ZERO, BigDecimal::add);
  }

  private static BigDecimal halfOfTheLastDigitSebReports(BigDecimal quantity) {
    var integerDigits = quantity.precision() - quantity.scale();
    return ONE.movePointLeft(SIGNIFICANT_DIGITS_SEB_REPORTS_PENDING_QUANTITIES_IN - integerDigits)
        .multiply(HALF);
  }

  private static BigDecimal quantity(List<OpenTrade> trades, TransactionType side) {
    return trades.stream()
        .filter(trade -> trade.side() == side)
        .map(OpenTrade::quantity)
        .filter(Objects::nonNull)
        .reduce(ZERO, BigDecimal::add);
  }
}
