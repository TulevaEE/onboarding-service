package ee.tuleva.onboarding.investment.transaction;

import static ee.tuleva.onboarding.investment.transaction.InPositionReport.MAYBE_SHOWN_SO_A_PURCHASE_IS_RESERVED_AND_A_SALE_NOT_COUNTED;
import static ee.tuleva.onboarding.investment.transaction.InPositionReport.NOT_YET_SHOWN_SO_THE_ORDER_CARRIES_ITS_CASH;
import static ee.tuleva.onboarding.investment.transaction.InPositionReport.SHOWN_SO_THE_REPORT_CARRIES_ITS_CASH;
import static ee.tuleva.onboarding.investment.transaction.TransactionType.BUY;
import static java.math.BigDecimal.ZERO;
import static java.util.function.Function.identity;
import static java.util.stream.Collectors.toMap;
import static java.util.stream.Collectors.toSet;

import ee.tuleva.onboarding.tulevafund.TulevaFund;
import java.math.BigDecimal;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.IntStream;
import java.util.stream.Stream;
import org.jspecify.annotations.NullMarked;

@NullMarked
final class CashBookingAttribution {

  private static final BigDecimal A_CENT = new BigDecimal("0.01");
  private static final int MOST_TRADES_A_DAYS_GAP_IS_SEARCHED_AMONG = 16;

  private CashBookingAttribution() {}

  static Map<Long, InPositionReport> of(
      TulevaFund fund,
      List<FundFill> fills,
      Optional<OpenTrades> tradeList,
      UnsettledTrades booked) {
    Map<Long, InPositionReport> bookings = new HashMap<>();
    Stream.of(TransactionType.values())
        .forEach(
            side ->
                bookings.putAll(
                    ofSide(
                        fills.stream().filter(fill -> fill.side() == side).toList(),
                        tradeList
                            .filter(list -> everyRowOfTheFundIsKnown(list, fund))
                            .map(list -> tradesOf(list, fund, side)),
                        side == BUY ? booked.payables() : booked.receivables())));
    return Map.copyOf(bookings);
  }

  private static boolean everyRowOfTheFundIsKnown(OpenTrades list, TulevaFund fund) {
    return !list.fundsWithIncompleteRows().contains(fund)
        && list.unattributedClientNames().isEmpty();
  }

  private static List<OpenTrade> tradesOf(OpenTrades list, TulevaFund fund, TransactionType side) {
    return list.of(fund).stream().filter(trade -> trade.side() == side).toList();
  }

  private static Map<Long, InPositionReport> ofSide(
      List<FundFill> fills, Optional<List<OpenTrade>> listed, BigDecimal booked) {
    if (fills.isEmpty()) {
      return Map.of();
    }
    Optional<Map<FundFill, Integer>> listedPlaces =
        listed.flatMap(trades -> placesOf(fills, trades));
    if (listedPlaces.isEmpty()) {
      return all(fills, MAYBE_SHOWN_SO_A_PURCHASE_IS_RESERVED_AND_A_SALE_NOT_COUNTED);
    }
    List<OpenTrade> trades = listed.orElseThrow();
    BigDecimal notYetBooked =
        trades.stream().map(OpenTrade::total).reduce(ZERO, BigDecimal::add).subtract(booked);
    if (withinACent(notYetBooked, ZERO)) {
      return all(fills, SHOWN_SO_THE_REPORT_CARRIES_ITS_CASH);
    }
    return theOnlyTradesAddingUpTo(notYetBooked, trades)
        .map(missing -> splitBy(listedPlaces.get(), missing))
        .orElseGet(() -> all(fills, MAYBE_SHOWN_SO_A_PURCHASE_IS_RESERVED_AND_A_SALE_NOT_COUNTED));
  }

  private static Optional<Map<FundFill, Integer>> placesOf(
      List<FundFill> fills, List<OpenTrade> trades) {
    Map<FundFill, List<Integer>> listedAt =
        fills.stream()
            .collect(
                toMap(
                    identity(),
                    fill ->
                        IntStream.range(0, trades.size())
                            .filter(place -> isListedAs(fill, trades.get(place)))
                            .boxed()
                            .toList()));
    return eachFillIsAListedTradeOfItsOwn(listedAt)
        ? Optional.of(
            listedAt.entrySet().stream()
                .collect(toMap(Map.Entry::getKey, entry -> entry.getValue().getFirst())))
        : Optional.empty();
  }

  private static boolean eachFillIsAListedTradeOfItsOwn(Map<FundFill, List<Integer>> listedAt) {
    return listedAt.values().stream().allMatch(places -> places.size() == 1)
        && listedAt.values().stream().map(List::getFirst).distinct().count() == listedAt.size();
  }

  private static Optional<Set<Integer>> theOnlyTradesAddingUpTo(
      BigDecimal notYetBooked, List<OpenTrade> trades) {
    if (notYetBooked.signum() < 0 || trades.size() > MOST_TRADES_A_DAYS_GAP_IS_SEARCHED_AMONG) {
      return Optional.empty();
    }
    List<Set<Integer>> matches =
        IntStream.range(1, 1 << trades.size())
            .mapToObj(subset -> placesIn(subset, trades.size()))
            .filter(
                chosen ->
                    withinACent(
                        chosen.stream()
                            .map(place -> trades.get(place).total())
                            .reduce(ZERO, BigDecimal::add),
                        notYetBooked))
            .limit(2)
            .toList();
    return matches.size() == 1 ? Optional.of(matches.getFirst()) : Optional.empty();
  }

  private static Set<Integer> placesIn(int subset, int tradeCount) {
    return IntStream.range(0, tradeCount)
        .filter(place -> (subset & 1 << place) != 0)
        .boxed()
        .collect(toSet());
  }

  private static Map<Long, InPositionReport> splitBy(
      Map<FundFill, Integer> listedPlaces, Set<Integer> missing) {
    return listedPlaces.entrySet().stream()
        .collect(
            toMap(
                entry -> entry.getKey().executionId(),
                entry ->
                    missing.contains(entry.getValue())
                        ? NOT_YET_SHOWN_SO_THE_ORDER_CARRIES_ITS_CASH
                        : SHOWN_SO_THE_REPORT_CARRIES_ITS_CASH));
  }

  private static Map<Long, InPositionReport> all(List<FundFill> fills, InPositionReport booking) {
    return fills.stream().map(FundFill::executionId).collect(toMap(identity(), id -> booking));
  }

  private static boolean isListedAs(FundFill fill, OpenTrade trade) {
    BigDecimal cash = fill.cash();
    return fill.reference() != null
        && fill.reference().equals(trade.reference())
        && cash != null
        && withinACent(cash, trade.total());
  }

  private static boolean withinACent(BigDecimal amount, BigDecimal other) {
    return amount.subtract(other).abs().compareTo(A_CENT) <= 0;
  }
}
