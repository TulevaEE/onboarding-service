package ee.tuleva.onboarding.conversion;

import static java.math.BigDecimal.ZERO;
import static java.math.RoundingMode.HALF_UP;
import static java.util.Comparator.naturalOrder;

import ee.tuleva.onboarding.conversion.ConversionResponse.Amount;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZonedDateTime;
import java.util.List;
import java.util.Optional;
import java.util.function.Predicate;

class CashFlowTotals {

  private final List<ConversionCashFlow> cashFlows;
  private final List<PillarRestart> restarts;
  private final ZonedDateTime now;

  CashFlowTotals(List<ConversionCashFlow> cashFlows, List<PillarRestart> restarts, Clock clock) {
    this.cashFlows = cashFlows;
    this.restarts = restarts;
    this.now = ZonedDateTime.now(clock);
  }

  Amount contribution(int pillar) {
    return amount(pillar, ConversionCashFlow::cashContribution, ConversionCashFlow::contribution);
  }

  Amount subtraction(int pillar) {
    return amount(pillar, ConversionCashFlow::subtraction, ConversionCashFlow::subtraction);
  }

  boolean paymentComplete(int pillar) {
    var sameTimeLastYear = now.minusYears(1).toInstant();
    return cashFlows.stream()
            .filter(cashFlow -> cashFlow.time().isAfter(sameTimeLastYear))
            .filter(ConversionCashFlow::cashContribution)
            .filter(cashFlow -> cashFlow.pillar() == pillar)
            .map(ConversionCashFlow::amount)
            .reduce(ZERO, BigDecimal::add)
            .compareTo(ZERO)
        > 0;
  }

  private Amount amount(
      int pillar,
      Predicate<ConversionCashFlow> countsPerYear,
      Predicate<ConversionCashFlow> countsInTotal) {
    return Amount.builder()
        .yearToDate(sum(pillar, countsPerYear.and(inYear(now.getYear()))))
        .lastYear(sum(pillar, countsPerYear.and(inYear(now.getYear() - 1))))
        .total(sum(pillar, countsInTotal.and(inCurrentSavings(pillar))))
        .build();
  }

  private Predicate<ConversionCashFlow> inCurrentSavings(int pillar) {
    return restarts.stream()
        .filter(restart -> restart.pillar() == pillar)
        .filter(this::hadSavingsBefore)
        .flatMap(restart -> emptyingPayout(restart).stream())
        .max(naturalOrder())
        .<Predicate<ConversionCashFlow>>map(payout -> cashFlow -> cashFlow.time().isAfter(payout))
        .orElse(cashFlow -> true);
  }

  private boolean hadSavingsBefore(PillarRestart restart) {
    return cashFlows.stream()
        .filter(cashFlow -> cashFlow.pillar() == restart.pillar())
        .filter(ConversionCashFlow::contribution)
        .anyMatch(cashFlow -> onADayBefore(restart, cashFlow.time()));
  }

  private Optional<Instant> emptyingPayout(PillarRestart restart) {
    return cashFlows.stream()
        .filter(cashFlow -> cashFlow.pillar() == restart.pillar())
        .filter(ConversionCashFlow::subtraction)
        .map(ConversionCashFlow::time)
        .filter(time -> !onADayAfter(restart, time))
        .max(naturalOrder())
        .filter(payout -> onADayBefore(restart, payout));
  }

  private boolean onADayBefore(PillarRestart restart, Instant time) {
    return dayOf(time).isBefore(dayOf(restart.emptiedBefore()));
  }

  private boolean onADayAfter(PillarRestart restart, Instant time) {
    return dayOf(time).isAfter(dayOf(restart.emptiedBefore()));
  }

  private LocalDate dayOf(Instant time) {
    return LocalDate.ofInstant(time, now.getZone());
  }

  private Predicate<ConversionCashFlow> inYear(int year) {
    return cashFlow -> cashFlow.time().atZone(now.getZone()).getYear() == year;
  }

  private BigDecimal sum(int pillar, Predicate<ConversionCashFlow> filterBy) {
    return cashFlows.stream()
        .filter(filterBy)
        .filter(cashFlow -> cashFlow.pillar() == pillar)
        .map(ConversionCashFlow::amount)
        .reduce(ZERO, BigDecimal::add)
        .setScale(2, HALF_UP);
  }
}
