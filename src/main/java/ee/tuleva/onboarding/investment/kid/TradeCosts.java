package ee.tuleva.onboarding.investment.kid;

import static ee.tuleva.onboarding.investment.transaction.InstrumentType.ETF;
import static java.math.BigDecimal.ZERO;
import static java.math.MathContext.DECIMAL64;
import static java.util.Comparator.naturalOrder;
import static java.util.stream.Collectors.groupingBy;
import static java.util.stream.Collectors.reducing;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.function.Function;

record TradeCosts(List<TradeCost> trades) {

  TradeCosts {
    trades = List.copyOf(trades);
  }

  TradeCosts between(LocalDate from, LocalDate to) {
    return new TradeCosts(
        trades.stream()
            .filter(trade -> !trade.tradeDate().isBefore(from) && !trade.tradeDate().isAfter(to))
            .toList());
  }

  PeriodTransactionCost over(LocalDate from, LocalDate to, BigDecimal averageNetAssets) {
    var inThePeriod = between(from, to).trades;
    if (inThePeriod.isEmpty()) {
      throw new KidCalculationRefusedException(
          "No trades in the period: from=%s, to=%s".formatted(from, to));
    }
    return new PeriodTransactionCost(
        from,
        to,
        sum(inThePeriod, TradeCost::implicitCost),
        sum(inThePeriod, TradeCost::directFees),
        sum(inThePeriod, TradeCost::tradedValue),
        averageNetAssets);
  }

  BigDecimal estimatedCostPerTradedValue(
      LocalDate actualFrom, LocalDate actualTo, LocalDate lastYearFrom, LocalDate lastYearTo) {
    var actual = between(actualFrom, actualTo).trades;
    var tradedValue = sum(actual, TradeCost::tradedValue);
    if (tradedValue.signum() == 0) {
      throw new KidCalculationRefusedException(
          "No trades to estimate the cost per trade from: from=%s, to=%s"
              .formatted(actualFrom, actualTo));
    }
    var lastYear = between(lastYearFrom, lastYearTo);
    var etfCosts =
        sum(
            actual.stream().filter(trade -> trade.instrumentType() == ETF).toList(),
            TradeCost::costCountingOnlyCosts);
    var fundCosts =
        actual.stream()
            .filter(trade -> trade.instrumentType() != ETF)
            .collect(
                groupingBy(
                    TradeCost::isin, reducing(ZERO, TradeCost::tradedValue, BigDecimal::add)))
            .entrySet()
            .stream()
            .map(
                fund ->
                    fund.getValue()
                        .multiply(
                            lastYear.annexVIP21CLargestCostPerTradedValue(
                                fund.getKey(), lastYearFrom, lastYearTo)))
            .reduce(ZERO, BigDecimal::add);
    return etfCosts.add(fundCosts).divide(tradedValue, DECIMAL64);
  }

  private BigDecimal annexVIP21CLargestCostPerTradedValue(
      String isin, LocalDate lastYearFrom, LocalDate lastYearTo) {
    return trades.stream()
        .filter(trade -> trade.isin().equals(isin))
        .map(TradeCost::costPerTradedValue)
        .max(naturalOrder())
        .orElseThrow(
            () ->
                new KidCalculationRefusedException(
                    "No trade of the fund in the last year to take its largest cost from:"
                        + " isin=%s, from=%s, to=%s".formatted(isin, lastYearFrom, lastYearTo)));
  }

  private static BigDecimal sum(List<TradeCost> trades, Function<TradeCost, BigDecimal> amount) {
    return trades.stream().map(amount).reduce(ZERO, BigDecimal::add);
  }
}
