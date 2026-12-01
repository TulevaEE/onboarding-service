package ee.tuleva.onboarding.investment.fees.instrument;

import static ee.tuleva.onboarding.investment.fees.instrument.UnitsSource.NAV_REPORT;
import static ee.tuleva.onboarding.investment.fees.instrument.UnitsSource.NAV_REPORT_SEB_REPORTS_INCOMPLETE;
import static ee.tuleva.onboarding.investment.fees.instrument.UnitsSource.NAV_REPORT_WITHOUT_SEB_REPORTS;
import static ee.tuleva.onboarding.investment.fees.instrument.UnitsSource.SEB_POSITION_REPORT;
import static ee.tuleva.onboarding.investment.fees.instrument.UnitsSource.SETTLED;
import static ee.tuleva.onboarding.investment.position.AccountType.SECURITY;

import ee.tuleva.onboarding.investment.position.FundPositionRepository;
import ee.tuleva.onboarding.investment.transaction.OpenTradeSource;
import ee.tuleva.onboarding.investment.transaction.OpenTrades;
import ee.tuleva.onboarding.savings.FundNavQueryService;
import ee.tuleva.onboarding.tulevafund.TulevaFund;
import java.time.LocalDate;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.Nullable;

@Slf4j
@RequiredArgsConstructor
class DayHoldings {

  static final int INPUTS_AT_MOST_DAYS_BEFORE_THE_DAY = 7;

  private final LocalDate day;
  private final FundNavQueryService navQueries;
  private final FundPositionRepository positions;
  private final OpenTradeSource openTradeSource;
  private final Map<TulevaFund, Optional<NavHoldings>> navHoldings =
      new EnumMap<>(TulevaFund.class);
  private final Map<TulevaFund, Optional<SebPositions>> sebPositions =
      new EnumMap<>(TulevaFund.class);
  private final Map<TulevaFund, Optional<SebHoldings>> sebHoldings =
      new EnumMap<>(TulevaFund.class);
  private final Map<LocalDate, Optional<OpenTrades>> openTradesByPositionDate = new HashMap<>();

  Optional<Holding> of(TulevaFund fund, String isin, UnitsBasis basis) {
    if (day.isBefore(fund.getInceptionDate())) {
      return Optional.empty();
    }
    return Optional.of(
        navHoldingsOf(fund)
            .map(nav -> holdingIn(nav, fund, isin, basis))
            .orElseGet(() -> holdingInSebsReports(fund, isin, basis)));
  }

  private Holding holdingIn(NavHoldings nav, TulevaFund fund, String isin, UnitsBasis basis) {
    var navPrice = nav.priceOf(isin).orElse(null);
    return switch (basis) {
      case TRADE_DATE -> new Holding(nav.unitsOf(isin), nav.navDate(), NAV_REPORT, navPrice);
      case SETTLED -> settled(fund, isin, nav, navPrice);
    };
  }

  private Holding settled(
      TulevaFund fund, String isin, NavHoldings nav, @Nullable InstrumentPrice navPrice) {
    var seb = sebHoldingsOf(fund);
    var fallbackSource =
        seb.isPresent() ? NAV_REPORT_SEB_REPORTS_INCOMPLETE : NAV_REPORT_WITHOUT_SEB_REPORTS;
    return seb.flatMap(
            holdings ->
                holdings
                    .settledUnitsOf(isin)
                    .map(units -> new Holding(units, holdings.positionDate(), SETTLED, navPrice)))
        .orElseGet(() -> new Holding(nav.unitsOf(isin), nav.navDate(), fallbackSource, navPrice));
  }

  private Holding holdingInSebsReports(TulevaFund fund, String isin, UnitsBasis basis) {
    var holding =
        switch (basis) {
          case TRADE_DATE ->
              sebPositionsOf(fund)
                  .flatMap(
                      positions ->
                          positions
                              .unitsOf(isin)
                              .map(
                                  units ->
                                      new Holding(
                                          units,
                                          positions.positionDate(),
                                          SEB_POSITION_REPORT,
                                          null)));
          case SETTLED ->
              sebHoldingsOf(fund)
                  .flatMap(
                      holdings ->
                          holdings
                              .settledUnitsTakingAnUnreportedInstrumentAsNotHeld(isin)
                              .map(
                                  units ->
                                      new Holding(units, holdings.positionDate(), SETTLED, null)));
        };
    return holding.orElseThrow(() -> holdingsUnknown(fund, isin, basis));
  }

  private IllegalStateException holdingsUnknown(TulevaFund fund, String isin, UnitsBasis basis) {
    return new IllegalStateException(
        "Holding unknown, the fund has no published NAV in the week before the day and SEB's"
            + " reports do not give it: fund="
            + fund
            + ", isin="
            + isin
            + ", basis="
            + basis
            + ", day="
            + day);
  }

  private Optional<NavHoldings> navHoldingsOf(TulevaFund fund) {
    return navHoldings.computeIfAbsent(fund, this::readNavHoldings);
  }

  private Optional<NavHoldings> readNavHoldings(TulevaFund fund) {
    return navQueries
        .findLatestPublishedNavDateOnOrBefore(fund.getCode(), day)
        .filter(this::recentEnough)
        .flatMap(
            navDate ->
                navQueries
                    .findPublishedCalculation(fund.getCode(), navDate)
                    .map(calculation -> new NavHoldings(navDate, calculation.securityLines())));
  }

  private Optional<SebPositions> sebPositionsOf(TulevaFund fund) {
    return sebPositions.computeIfAbsent(fund, this::readSebPositions);
  }

  private Optional<SebPositions> readSebPositions(TulevaFund fund) {
    return positions
        .findLatestNavDateByFundAndAsOfDate(fund, day)
        .filter(this::recentEnough)
        .map(
            positionDate ->
                SebPositions.of(
                    positionDate,
                    positions.findByNavDateAndFundAndAccountType(positionDate, fund, SECURITY)));
  }

  private Optional<SebHoldings> sebHoldingsOf(TulevaFund fund) {
    return sebHoldings.computeIfAbsent(fund, this::readSebHoldings);
  }

  private Optional<SebHoldings> readSebHoldings(TulevaFund fund) {
    var holdings =
        sebPositionsOf(fund)
            .flatMap(
                positions ->
                    openTradesOn(positions.positionDate())
                        .map(openTrades -> new SebHoldings(fund, positions, openTrades)));
    holdings
        .filter(seb -> !seb.everyRowIsRead())
        .ifPresent(
            seb ->
                log.warn(
                    "Pending report rows could not all be read, settled units fall back to the"
                        + " NAV's units, or are unknown without a NAV: fund={}, positionDate={},"
                        + " day={}, unattributedClientNames={}",
                    fund,
                    seb.positionDate(),
                    day,
                    seb.openTrades().unattributedClientNames().size()));
    return holdings;
  }

  private Optional<OpenTrades> openTradesOn(LocalDate positionDate) {
    return openTradesByPositionDate.computeIfAbsent(positionDate, openTradeSource::openTrades);
  }

  private boolean recentEnough(LocalDate inputDate) {
    return !inputDate.isBefore(day.minusDays(INPUTS_AT_MOST_DAYS_BEFORE_THE_DAY));
  }
}
