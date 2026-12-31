package ee.tuleva.onboarding.investment.transaction;

import static ee.tuleva.onboarding.investment.transaction.CalculationWarningType.UNCERTAIN_FUND_FILL;
import static ee.tuleva.onboarding.investment.transaction.InPositionReport.MAYBE_SHOWN_SO_A_PURCHASE_IS_RESERVED_AND_A_SALE_NOT_COUNTED;
import static ee.tuleva.onboarding.investment.transaction.InPositionReport.SHOWN_SO_THE_REPORT_CARRIES_ITS_CASH;
import static ee.tuleva.onboarding.investment.transaction.UnmatchedSettlement.Reason.NOT_CLASSIFIED;
import static ee.tuleva.onboarding.investment.transaction.UnmatchedSettlement.Reason.NO_REGISTERED_TRADE;
import static ee.tuleva.onboarding.investment.transaction.UnmatchedSettlement.Reason.SOLD_UNITS_MAY_STILL_BE_HELD;
import static java.math.BigDecimal.ZERO;
import static java.math.RoundingMode.HALF_UP;
import static java.util.Comparator.comparing;
import static java.util.Comparator.naturalOrder;
import static java.util.Comparator.nullsLast;
import static java.util.stream.Collectors.toUnmodifiableSet;

import ee.tuleva.onboarding.investment.transaction.SettledInTheBalance.AgainstTheReportRows;
import ee.tuleva.onboarding.investment.transaction.SettledInTheBalance.CarriedByAPendingFill;
import ee.tuleva.onboarding.investment.transaction.SettledInTheBalance.NotClassified;
import ee.tuleva.onboarding.investment.transaction.SettledInTheBalance.SoldUnitsMayStillBeHeld;
import ee.tuleva.onboarding.investment.transaction.SettledInTheBalance.Unmatched;
import ee.tuleva.onboarding.ledger.TradeSettlementBooking;
import java.math.BigDecimal;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.function.Predicate;
import java.util.stream.Stream;
import org.jspecify.annotations.NullMarked;

@NullMarked
record TradeSettlementsInTheBalance(List<SettledInTheBalance> settlements) {

  private static final Comparator<TradeSettlementBooking> BY_BOOKING_DATE_AND_REFERENCE =
      comparing(TradeSettlementBooking::bookingDate)
          .thenComparing(TradeSettlementBooking::brokerReference, nullsLast(naturalOrder()));

  Netted<UnsettledTrades> net(UnsettledTrades atReportDate) {
    List<BigDecimal> againstTheReportRows =
        settlements.stream()
            .filter(AgainstTheReportRows.class::isInstance)
            .map(settled -> Objects.requireNonNull(settled.booking().cashAmount()))
            .toList();
    BigDecimal paid = sumOf(againstTheReportRows, amount -> amount.signum() < 0).negate();
    BigDecimal received = sumOf(againstTheReportRows, amount -> amount.signum() > 0);
    return new Netted<>(
        atReportDate,
        new UnsettledTrades(
            ZERO.max(atReportDate.payables().subtract(paid)),
            ZERO.max(atReportDate.receivables().subtract(received))));
  }

  List<CalculationWarning> uncertainSettlementWarnings(UnsettledTrades atReportDate) {
    return Stream.concat(
            purchasesTheReportMayAlreadyCarry(atReportDate), salesTheReportMayLack(atReportDate))
        .toList();
  }

  private Stream<CalculationWarning> purchasesTheReportMayAlreadyCarry(
      UnsettledTrades atReportDate) {
    List<TradeSettlementBooking> uncertainPayments =
        settlements.stream()
            .flatMap(
                settled ->
                    settled instanceof CarriedByAPendingFill carried
                            && carried.cash()
                                == MAYBE_SHOWN_SO_A_PURCHASE_IS_RESERVED_AND_A_SALE_NOT_COUNTED
                        ? Stream.of(carried.booking())
                        : Stream.empty())
            .filter(booking -> cashOf(booking).signum() < 0)
            .toList();
    return heldBack(
        net(atReportDate).after().payables(),
        uncertainPayments,
        "⚠️ SEB paid a fund purchase the position report may already carry, the report's"
            + " payables stay reserved anyway");
  }

  private Stream<CalculationWarning> salesTheReportMayLack(UnsettledTrades atReportDate) {
    return heldBack(
        ZERO.max(
            atReportDate
                .receivables()
                .subtract(total(credits(cash -> cash == SHOWN_SO_THE_REPORT_CARRIES_ITS_CASH)))),
        credits(cash -> cash == MAYBE_SHOWN_SO_A_PURCHASE_IS_RESERVED_AND_A_SALE_NOT_COUNTED),
        "⚠️ SEB credited a fund sale the position report may not show yet, the credit is netted"
            + " against the report's receivables anyway");
  }

  private static Stream<CalculationWarning> heldBack(
      BigDecimal reportRowsLeft, List<TradeSettlementBooking> uncertain, String whatWasDone) {
    BigDecimal heldBack = reportRowsLeft.min(total(uncertain));
    if (heldBack.signum() <= 0) {
      return Stream.empty();
    }
    return Stream.of(
        new CalculationWarning(
            UNCERTAIN_FUND_FILL,
            (whatWasDone
                    + ", so the cash after the trades may be understated by up to the amount:"
                    + " fund=%s, references=%s, amount=%s")
                .formatted(
                    uncertain.getFirst().fund(),
                    uncertain.stream().map(TradeSettlementBooking::brokerReference).toList(),
                    heldBack.setScale(2, HALF_UP).toPlainString())));
  }

  private List<TradeSettlementBooking> credits(Predicate<InPositionReport> cashInTheReport) {
    return settlements.stream()
        .flatMap(
            settled ->
                settled instanceof AgainstTheReportRows against
                        && cashInTheReport.test(against.cash())
                    ? Stream.of(against.booking())
                    : Stream.empty())
        .filter(booking -> cashOf(booking).signum() > 0)
        .toList();
  }

  private static BigDecimal total(List<TradeSettlementBooking> bookings) {
    return bookings.stream().map(booking -> cashOf(booking).abs()).reduce(ZERO, BigDecimal::add);
  }

  private static BigDecimal cashOf(TradeSettlementBooking booking) {
    return Objects.requireNonNull(booking.cashAmount());
  }

  List<UnmatchedSettlement> unmatched() {
    return settlements.stream()
        .flatMap(TradeSettlementsInTheBalance::unmatched)
        .sorted(
            comparing(UnmatchedSettlement::booking, BY_BOOKING_DATE_AND_REFERENCE)
                .thenComparing(UnmatchedSettlement::reason))
        .toList();
  }

  private static Stream<UnmatchedSettlement> unmatched(SettledInTheBalance settled) {
    return switch (settled) {
      case Unmatched unmatched ->
          Stream.of(new UnmatchedSettlement(unmatched.booking(), NO_REGISTERED_TRADE));
      case NotClassified notClassified ->
          Stream.of(new UnmatchedSettlement(notClassified.booking(), NOT_CLASSIFIED));
      case SoldUnitsMayStillBeHeld withheld ->
          Stream.of(new UnmatchedSettlement(withheld.booking(), SOLD_UNITS_MAY_STILL_BE_HELD));
      case AgainstTheReportRows _, CarriedByAPendingFill _ -> Stream.empty();
    };
  }

  BigDecimal unmatchedInflows() {
    return unmatched().stream()
        .map(UnmatchedSettlement::excludedFromTheBalance)
        .reduce(ZERO, BigDecimal::add);
  }

  Set<Long> carriedByPendingFills() {
    return settlements.stream()
        .filter(CarriedByAPendingFill.class::isInstance)
        .map(settled -> ((CarriedByAPendingFill) settled).executionId())
        .collect(toUnmodifiableSet());
  }

  Set<Long> settledByTheBank() {
    return settlements.stream()
        .flatMap(TradeSettlementsInTheBalance::settledFill)
        .collect(toUnmodifiableSet());
  }

  private static Stream<Long> settledFill(SettledInTheBalance settled) {
    return switch (settled) {
      case AgainstTheReportRows against -> Stream.of(against.executionId());
      case CarriedByAPendingFill carried -> Stream.of(carried.executionId());
      case SoldUnitsMayStillBeHeld withheld -> Stream.of(withheld.executionId());
      case Unmatched _, NotClassified _ -> Stream.empty();
    };
  }

  private static BigDecimal sumOf(List<BigDecimal> amounts, Predicate<BigDecimal> side) {
    return amounts.stream().filter(side).reduce(ZERO, BigDecimal::add);
  }
}
