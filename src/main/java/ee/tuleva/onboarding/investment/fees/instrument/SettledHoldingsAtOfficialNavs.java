package ee.tuleva.onboarding.investment.fees.instrument;

import static ee.tuleva.onboarding.investment.fees.instrument.DayHoldings.INPUTS_AT_MOST_DAYS_BEFORE_THE_DAY;
import static ee.tuleva.onboarding.investment.fees.instrument.UnitsBasis.SETTLED;
import static ee.tuleva.onboarding.investment.fees.instrument.UnitsBasis.TRADE_DATE;
import static ee.tuleva.onboarding.investment.officialnav.UsdPerEurRate.ECB_REFERENCE;
import static java.math.BigDecimal.ZERO;

import ee.tuleva.onboarding.investment.fees.rate.SettledHoldings;
import ee.tuleva.onboarding.investment.fees.rate.ValuedHoldings;
import ee.tuleva.onboarding.investment.officialnav.OfficialNavs;
import ee.tuleva.onboarding.tulevafund.TulevaFund;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

@Slf4j
@Component
@RequiredArgsConstructor
class SettledHoldingsAtOfficialNavs implements SettledHoldings {

  private static final ValuedHoldings NOTHING_HELD = new ValuedHoldings(ZERO, null);

  private final HoldingReader holdingReader;
  private final OfficialNavs officialNavs;

  @Override
  public Optional<ValuedHoldings> valuedOn(Set<String> isins, LocalDate day) {
    var holdings = holdingReader.on(day);
    List<Optional<ValuedHoldings>> valued;
    try {
      valued = isins.stream().map(isin -> valued(isin, holdings, day)).toList();
    } catch (IllegalStateException holdingsUnknown) {
      log.warn(
          "Settled holdings cannot be valued, a fund's holdings are unknown: day={}, isins={}",
          day,
          isins,
          holdingsUnknown);
      return Optional.empty();
    }
    return valued.stream()
        .reduce(Optional.of(NOTHING_HELD), SettledHoldingsAtOfficialNavs::together);
  }

  private Optional<ValuedHoldings> valued(String isin, DayHoldings holdings, LocalDate day) {
    var units =
        Arrays.stream(TulevaFund.values())
            .flatMap(fund -> unitsOf(fund, isin, holdings, day).stream())
            .reduce(ZERO, BigDecimal::add);
    if (units.signum() == 0) {
      return Optional.of(NOTHING_HELD);
    }
    return officialNavs
        .latestInEurOnOrBefore(isin, day, ECB_REFERENCE)
        .filter(nav -> !nav.navDate().isBefore(day.minusDays(INPUTS_AT_MOST_DAYS_BEFORE_THE_DAY)))
        .map(nav -> new ValuedHoldings(units.multiply(nav.nav()), nav.navDate()));
  }

  private static Optional<BigDecimal> unitsOf(
      TulevaFund fund, String isin, DayHoldings holdings, LocalDate day) {
    return holdings
        .of(fund, isin, SETTLED)
        .flatMap(
            settled ->
                settled.units().signum() < 0
                    ? navUnitsInsteadOf(settled, fund, isin, holdings, day)
                    : Optional.of(settled.units()));
  }

  private static Optional<BigDecimal> navUnitsInsteadOf(
      Holding negativeSettled, TulevaFund fund, String isin, DayHoldings holdings, LocalDate day) {
    var navUnits = holdings.of(fund, isin, TRADE_DATE).map(Holding::units);
    log.warn(
        "Settled units are negative, the provider's minimum counts the NAV's units instead:"
            + " fund={}, isin={}, day={}, settledUnits={}, source={}, unitsDate={}, navUnits={}",
        fund,
        isin,
        day,
        negativeSettled.units(),
        negativeSettled.source(),
        negativeSettled.unitsDate(),
        navUnits.orElse(null));
    return navUnits;
  }

  private static Optional<ValuedHoldings> together(
      Optional<ValuedHoldings> some, Optional<ValuedHoldings> others) {
    return some.flatMap(
        first ->
            others.map(
                second ->
                    new ValuedHoldings(
                        first.valueEur().add(second.valueEur()),
                        later(first.navDate(), second.navDate()))));
  }

  private static @Nullable LocalDate later(@Nullable LocalDate one, @Nullable LocalDate other) {
    if (one == null) {
      return other;
    }
    return other == null || one.isAfter(other) ? one : other;
  }
}
