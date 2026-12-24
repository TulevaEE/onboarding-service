package ee.tuleva.onboarding.investment.report.publishing.data;

import ee.tuleva.onboarding.investment.report.publishing.FundReportMapping;
import ee.tuleva.onboarding.investment.report.publishing.InvestmentReportRefusedException;
import ee.tuleva.onboarding.investment.report.publishing.pdf.InvestmentReportContext;
import ee.tuleva.onboarding.investment.report.publishing.pdf.InvestmentReportContext.SecuritySection;
import ee.tuleva.onboarding.investment.report.publishing.pdf.InvestmentReportRow;
import ee.tuleva.onboarding.investment.transaction.PortfolioCostBasisService;
import ee.tuleva.onboarding.investment.transaction.PortfolioCostBasisSnapshot;
import ee.tuleva.onboarding.tulevafund.TulevaFund;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;

@Slf4j
@Service
@RequiredArgsConstructor
public class InvestmentReportDataService {

  private static final DateTimeFormatter ESTONIAN_DATE = DateTimeFormatter.ofPattern("dd.MM.yyyy");

  private final NavReportViewRepository navReportRepository;
  private final PortfolioCostBasisService costBasisService;
  private final InvestmentReportRowsBuilder rowsBuilder;

  public Optional<LocalDate> findNavDate(TulevaFund fund, YearMonth month) {
    return Optional.ofNullable(
        navReportRepository.findLatestPublishedNavDate(
            fund.getCode(), month.atDay(1), month.atEndOfMonth()));
  }

  public List<String> validateQuantities(TulevaFund fund, YearMonth month) {
    var startDate = month.atDay(1);
    var endDate = month.atEndOfMonth();
    var navDate =
        navReportRepository.findLatestPublishedNavDate(fund.getCode(), startDate, endDate);
    if (navDate == null) {
      return List.of();
    }

    var navRows =
        navReportRepository.findPublishedByNavDateAndFundCode(navDate, fund.getCode()).stream()
            .filter(r -> "SECURITY".equals(r.getAccountType()))
            .toList();

    var costBasisMap =
        costBasisService.snapshotForFundAndDate(fund, navDate).stream()
            .collect(Collectors.toMap(PortfolioCostBasisSnapshot::instrumentIsin, s -> s));

    var errors = new ArrayList<String>();
    for (var nav : navRows) {
      var isin = nav.getAccountId();
      var snapshot = costBasisMap.get(isin);
      if (snapshot == null) {
        errors.add(
            "%s %s: no cost basis data (NAV quantity=%s)"
                .formatted(fund.getCode(), isin, nav.getQuantity()));
        continue;
      }
      if (nav.getQuantity() != null && nav.getQuantity().compareTo(snapshot.quantity()) != 0) {
        errors.add(
            "%s %s: quantity mismatch — NAV=%s, costBasis=%s"
                .formatted(fund.getCode(), isin, nav.getQuantity(), snapshot.quantity()));
      }
    }
    return errors;
  }

  public InvestmentReportContext getReportData(TulevaFund fund, YearMonth month) {
    var mapping = FundReportMapping.forFund(fund);
    var startDate = month.atDay(1);
    var endDate = month.atEndOfMonth();

    var navDate =
        navReportRepository.findLatestPublishedNavDate(fund.getCode(), startDate, endDate);
    if (navDate == null) {
      throw new InvestmentReportRefusedException(
          "%s has no published NAV in %s, so its report cannot be made"
              .formatted(fund.getCode(), month));
    }

    var currentRows =
        navReportRepository.findPublishedByNavDateAndFundCode(navDate, fund.getCode());
    if (currentRows.isEmpty()) {
      throw new InvestmentReportRefusedException(
          "%s's published NAV of %s has no rows, so its report cannot be made"
              .formatted(fund.getCode(), navDate));
    }

    var fundNav = findFundNav(fund, navDate, currentRows);

    var prevMonth = month.minusMonths(1);
    var prevPctMap = buildPreviousMonthPercentages(fund, prevMonth);

    var securities =
        currentRows.stream().filter(r -> "SECURITY".equals(r.getAccountType())).toList();
    var cashRows =
        currentRows.stream()
            .filter(r -> "CASH".equals(r.getAccountType()))
            .filter(r -> r.getMarketValue() != null && r.getMarketValue().signum() != 0)
            .toList();
    var receivablesTotal =
        currentRows.stream()
            .filter(r -> "RECEIVABLES".equals(r.getAccountType()))
            .filter(r -> !"Total receivables of unsettled transactions".equals(r.getAccountName()))
            .filter(r -> r.getMarketValue() != null && r.getMarketValue().signum() > 0)
            .map(NavReportView::getMarketValue)
            .reduce(BigDecimal.ZERO, BigDecimal::add);

    var costBasisMap =
        costBasisService.snapshotForFundAndDate(fund, navDate).stream()
            .collect(Collectors.toMap(PortfolioCostBasisSnapshot::instrumentIsin, s -> s));

    var rows = rowsBuilder.buildRows(securities, costBasisMap, cashRows, receivablesTotal, fundNav);
    var securityRows = rows.securityRows();
    var secTotalCost = InvestmentReportRowsBuilder.securitiesTotalCostIfComplete(securityRows);
    var secTotalMarketValue =
        securityRows.stream()
            .map(InvestmentReportRow::marketValueTotal)
            .reduce(BigDecimal.ZERO, BigDecimal::add);
    var secTotalNavPercent =
        securityRows.stream()
            .map(InvestmentReportRow::navSharePercent)
            .reduce(BigDecimal.ZERO, BigDecimal::add);
    var secTotalChange =
        prevPctMap.securitiesTotal() != null
            ? secTotalNavPercent.subtract(prevPctMap.securitiesTotal())
            : null;

    var section =
        new SecuritySection(
            mapping.sectionHeading(),
            securityRows,
            secTotalCost,
            secTotalMarketValue,
            secTotalNavPercent,
            secTotalChange);

    var cashReportRows = rows.cashRows();
    var cashTotalMv =
        cashReportRows.stream()
            .map(InvestmentReportRow::marketValueTotal)
            .reduce(BigDecimal.ZERO, BigDecimal::add);
    var cashTotalNavPct =
        cashReportRows.stream()
            .map(InvestmentReportRow::navSharePercent)
            .reduce(BigDecimal.ZERO, BigDecimal::add);
    var cashPrevTotal = sumNullable(prevPctMap.cashTotal(), prevPctMap.receivablesTotal());
    var cashTotalChange = cashPrevTotal != null ? cashTotalNavPct.subtract(cashPrevTotal) : null;

    var totalAssetsMv = secTotalMarketValue.add(cashTotalMv);
    var totalAssetsCost = secTotalCost != null ? secTotalCost.add(cashTotalMv) : null;
    var totalAssetsNavPct =
        fundNav.signum() != 0
            ? totalAssetsMv.divide(fundNav, 6, RoundingMode.HALF_UP)
            : BigDecimal.ZERO;

    return new InvestmentReportContext(
        fund.getDisplayName(),
        navDate.format(ESTONIAN_DATE),
        List.of(section),
        secTotalCost,
        secTotalMarketValue,
        secTotalNavPercent,
        secTotalChange,
        cashReportRows,
        cashTotalMv,
        cashTotalNavPct,
        cashTotalChange,
        totalAssetsMv,
        totalAssetsCost,
        totalAssetsNavPct,
        fundNav);
  }

  private BigDecimal findFundNav(TulevaFund fund, LocalDate navDate, List<NavReportView> rows) {
    var fundNav =
        unitsRowOf(rows)
            .orElseThrow(
                () ->
                    new InvestmentReportRefusedException(
                        "%s's published NAV of %s has no UNITS row, so its report cannot be made"
                            .formatted(fund.getCode(), navDate)))
            .getMarketValue();
    if (fundNav == null || fundNav.signum() <= 0) {
      throw new InvestmentReportRefusedException(
          "%s's NAV on %s is %s, not positive, so its report cannot be made"
              .formatted(fund.getCode(), navDate, fundNav));
    }
    return fundNav;
  }

  private static Optional<NavReportView> unitsRowOf(List<NavReportView> rows) {
    return rows.stream().filter(row -> "UNITS".equals(row.getAccountType())).findFirst();
  }

  private PrevMonthPercentages buildPreviousMonthPercentages(TulevaFund fund, YearMonth prevMonth) {
    var snapshot = findPreviousNavSnapshot(fund, prevMonth);
    if (snapshot.isEmpty()) {
      return PrevMonthPercentages.empty();
    }
    return accumulatePreviousMonthPercentages(snapshot.get().rows(), snapshot.get().nav());
  }

  private Optional<PreviousNavSnapshot> findPreviousNavSnapshot(
      TulevaFund fund, YearMonth prevMonth) {
    var startDate = prevMonth.atDay(1);
    var endDate = prevMonth.atEndOfMonth();
    var prevNavDate =
        navReportRepository.findLatestPublishedNavDate(fund.getCode(), startDate, endDate);
    if (prevNavDate == null) {
      return Optional.empty();
    }

    var prevRows =
        navReportRepository.findPublishedByNavDateAndFundCode(prevNavDate, fund.getCode());
    if (prevRows.isEmpty()) {
      return Optional.empty();
    }

    var prevNav = unitsRowOf(prevRows).map(NavReportView::getMarketValue).orElse(null);
    if (prevNav == null || prevNav.signum() == 0) {
      return Optional.empty();
    }

    return Optional.of(new PreviousNavSnapshot(prevRows, prevNav));
  }

  private static PrevMonthPercentages accumulatePreviousMonthPercentages(
      List<NavReportView> prevRows, BigDecimal prevNav) {
    var secTotal = BigDecimal.ZERO;
    BigDecimal cashTotal = null;
    BigDecimal recTotal = null;

    for (var r : prevRows) {
      if (isSecurityRowWithMarketValue(r)) {
        secTotal = secTotal.add(percentOfNav(r.getMarketValue(), prevNav));
      } else if (isNonZeroCashRow(r)) {
        var pct = percentOfNav(r.getMarketValue(), prevNav);
        cashTotal = cashTotal != null ? cashTotal.add(pct) : pct;
      } else if (isPositiveReceivablesRow(r)) {
        var pct = percentOfNav(r.getMarketValue(), prevNav);
        recTotal = recTotal != null ? recTotal.add(pct) : pct;
      }
    }

    return new PrevMonthPercentages(secTotal, cashTotal, recTotal);
  }

  private static boolean isSecurityRowWithMarketValue(NavReportView r) {
    return "SECURITY".equals(r.getAccountType()) && r.getMarketValue() != null;
  }

  private static boolean isNonZeroCashRow(NavReportView r) {
    return "CASH".equals(r.getAccountType())
        && r.getMarketValue() != null
        && r.getMarketValue().signum() != 0;
  }

  private static boolean isPositiveReceivablesRow(NavReportView r) {
    return "RECEIVABLES".equals(r.getAccountType())
        && !"Total receivables of unsettled transactions".equals(r.getAccountName())
        && r.getMarketValue() != null
        && r.getMarketValue().signum() > 0;
  }

  private static BigDecimal percentOfNav(BigDecimal marketValue, BigDecimal prevNav) {
    return marketValue.divide(prevNav, 6, RoundingMode.HALF_UP);
  }

  private record PreviousNavSnapshot(List<NavReportView> rows, BigDecimal nav) {}

  private static @Nullable BigDecimal sumNullable(@Nullable BigDecimal a, @Nullable BigDecimal b) {
    if (a == null && b == null) return null;
    if (a == null) return b;
    if (b == null) return a;
    return a.add(b);
  }

  private record PrevMonthPercentages(
      @Nullable BigDecimal securitiesTotal,
      @Nullable BigDecimal cashTotal,
      @Nullable BigDecimal receivablesTotal) {
    static PrevMonthPercentages empty() {
      return new PrevMonthPercentages(null, null, null);
    }
  }
}
