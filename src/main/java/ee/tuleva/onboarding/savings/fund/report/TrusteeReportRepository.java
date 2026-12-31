package ee.tuleva.onboarding.savings.fund.report;

import static ee.tuleva.onboarding.tulevafund.TulevaFund.TKF100;

import ee.tuleva.onboarding.comparisons.fundvalue.FundValueQueries;
import ee.tuleva.onboarding.ledger.DailyUnitMovement;
import ee.tuleva.onboarding.ledger.DailyUnitMovementRepository;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.NavigableMap;
import java.util.TreeMap;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Repository;

@Repository
@RequiredArgsConstructor
class TrusteeReportRepository {

  private final DailyUnitMovementRepository dailyUnitMovements;
  private final FundValueQueries fundValueQueries;

  List<TrusteeReportRow> findAll() {
    var movements = dailyUnitMovements.findSavingsFundMovementsLatestFirst();
    if (movements.isEmpty()) {
      return List.of();
    }
    var navs = navsUntil(movements.getFirst().date());
    return movements.stream().map(movement -> row(movement, navs)).toList();
  }

  private NavigableMap<LocalDate, BigDecimal> navsUntil(LocalDate latestReportDate) {
    var navs = new TreeMap<LocalDate, BigDecimal>();
    fundValueQueries
        .findValuesBetweenDates(TKF100.getIsin(), LocalDate.EPOCH, latestReportDate)
        .forEach(nav -> navs.put(nav.date(), nav.value()));
    return navs;
  }

  private static TrusteeReportRow row(
      DailyUnitMovement movement, NavigableMap<LocalDate, BigDecimal> navs) {
    return TrusteeReportRow.builder()
        .reportDate(movement.date())
        .nav(lastNavBefore(movement.date(), navs))
        .issuedUnits(movement.issuedUnits())
        .issuedAmount(movement.issuedAmount())
        .redeemedUnits(movement.redeemedUnits())
        .redeemedAmount(movement.redeemedAmount())
        .totalOutstandingUnits(movement.unitsOutstanding())
        .build();
  }

  private static BigDecimal lastNavBefore(
      LocalDate reportDate, NavigableMap<LocalDate, BigDecimal> navs) {
    var nav = navs.lowerEntry(reportDate);
    if (nav == null) {
      throw new IllegalStateException(
          "No NAV before the trustee report date: reportDate=" + reportDate);
    }
    return nav.getValue();
  }
}
