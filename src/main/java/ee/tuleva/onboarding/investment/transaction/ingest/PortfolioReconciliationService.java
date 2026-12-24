package ee.tuleva.onboarding.investment.transaction.ingest;

import static ee.tuleva.onboarding.investment.position.AccountType.SECURITY;
import static java.math.BigDecimal.ZERO;

import ee.tuleva.onboarding.investment.position.FundPosition;
import ee.tuleva.onboarding.investment.position.FundPositionRepository;
import ee.tuleva.onboarding.investment.position.SecurityQuantities;
import ee.tuleva.onboarding.investment.transaction.PortfolioCostBasisService;
import ee.tuleva.onboarding.investment.transaction.PortfolioCostBasisSnapshot;
import ee.tuleva.onboarding.investment.transaction.PositionReconciliation;
import ee.tuleva.onboarding.investment.transaction.PositionReconciliationResult;
import ee.tuleva.onboarding.investment.transaction.PositionReconciliationResult.Compared;
import ee.tuleva.onboarding.investment.transaction.PositionReconciliationResult.HoldingDifference;
import ee.tuleva.onboarding.investment.transaction.PositionReconciliationResult.RegistryHasNoHoldings;
import ee.tuleva.onboarding.investment.transaction.PositionReconciliationResult.ReportHasNoSecurities;
import ee.tuleva.onboarding.investment.transaction.PositionReconciliationResult.ReportRowsWithoutQuantity;
import ee.tuleva.onboarding.investment.transaction.ingest.PortfolioReconciliationMismatchEvent.MismatchEntry;
import ee.tuleva.onboarding.investment.transaction.portfolio.CostBasisRefresh;
import ee.tuleva.onboarding.tulevafund.TulevaFund;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeSet;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.Nullable;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;

@Slf4j
@Service
@RequiredArgsConstructor
public class PortfolioReconciliationService implements PositionReconciliation {

  private static final BigDecimal DEFAULT_TOLERANCE = BigDecimal.ONE;

  private final PortfolioCostBasisService costBasisService;
  private final NavReportPositionLookup navReportLookup;
  private final UnexecutedPendingTrades unexecutedPendingTrades;
  private final ApplicationEventPublisher eventPublisher;
  private final FundPositionRepository fundPositionRepository;

  @Value("${transaction-registry.portfolio-reconciliation.tolerance:1.0}")
  private BigDecimal tolerance = DEFAULT_TOLERANCE;

  public void reconcile(TulevaFund fund, LocalDate asOfDate, CostBasisRefresh costBasisRefresh) {
    Map<String, BigDecimal> ourQuantities = readOurQuantities(fund, asOfDate);
    Map<String, BigDecimal> theirQuantities =
        navReportLookup.findSecurityQuantities(fund, asOfDate);

    if (ourQuantities.isEmpty() || theirQuantities.isEmpty()) {
      skip(fund, asOfDate, ourQuantities, theirQuantities, costBasisRefresh);
      return;
    }

    List<MismatchEntry> mismatches = mismatchesBetween(ourQuantities, theirQuantities);

    if (mismatches.isEmpty()) {
      log.info(
          "Portfolio reconciliation OK: fundCode={}, asOfDate={}, isinCount={}",
          fund.getCode(),
          asOfDate,
          isinsOf(ourQuantities, theirQuantities).size());
      return;
    }

    List<MismatchEntry> unexplained = withoutUnexecutedPendingTrades(fund, asOfDate, mismatches);
    if (unexplained.isEmpty()) {
      log.info(
          "Portfolio reconciliation differences are SEB pending trades without an execution yet:"
              + " fundCode={}, asOfDate={}, explainedIsinCount={}",
          fund.getCode(),
          asOfDate,
          mismatches.size());
      return;
    }

    log.warn(
        "Portfolio reconciliation mismatches: fundCode={}, asOfDate={}, mismatchCount={}",
        fund.getCode(),
        asOfDate,
        unexplained.size());
    eventPublisher.publishEvent(
        new PortfolioReconciliationMismatchEvent(fund, asOfDate, unexplained, costBasisRefresh));
  }

  private List<MismatchEntry> withoutUnexecutedPendingTrades(
      TulevaFund fund, LocalDate asOfDate, List<MismatchEntry> mismatches) {
    Map<String, BigDecimal> pending = unexecutedPendingQuantities(fund, asOfDate);
    List<MismatchEntry> withPending =
        mismatches.stream()
            .map(
                entry ->
                    entry.withUnexecutedPendingQuantity(pending.getOrDefault(entry.isin(), ZERO)))
            .toList();
    withPending.stream()
        .filter(entry -> !exceedsTheTolerance(entry.unexplainedDelta()))
        .forEach(
            entry ->
                log.info(
                    "Portfolio reconciliation difference is SEB pending trades without an"
                        + " execution yet: fundCode={}, asOfDate={}, isin={}, delta={},"
                        + " unexecutedPendingQuantity={}",
                    fund.getCode(),
                    asOfDate,
                    entry.isin(),
                    entry.delta(),
                    entry.unexecutedPendingQuantity()));
    return withPending.stream()
        .filter(entry -> exceedsTheTolerance(entry.unexplainedDelta()))
        .toList();
  }

  private Map<String, BigDecimal> unexecutedPendingQuantities(TulevaFund fund, LocalDate asOfDate) {
    try {
      return unexecutedPendingTrades.quantitiesByIsin(fund, asOfDate);
    } catch (RuntimeException e) {
      log.error(
          "Reading SEB pending trades failed, every difference is reported: fundCode={},"
              + " asOfDate={}, error={}",
          fund.getCode(),
          asOfDate,
          e.getMessage(),
          e);
      return Map.of();
    }
  }

  @Override
  public PositionReconciliationResult againstPositionReport(
      TulevaFund fund, LocalDate positionDate, Set<String> excludedIsins) {
    List<FundPosition> wholeReport =
        fundPositionRepository.findByNavDateAndFundAndAccountType(positionDate, fund, SECURITY);
    List<FundPosition> reportRows =
        wholeReport.stream().filter(position -> isNotExcluded(position, excludedIsins)).toList();
    List<String> unquantified = securitiesWithoutQuantity(reportRows);
    if (!unquantified.isEmpty()) {
      return new ReportRowsWithoutQuantity(unquantified);
    }
    Map<String, BigDecimal> registry = new HashMap<>(readOurQuantities(fund, positionDate));
    registry.keySet().removeAll(excludedIsins);
    Map<String, BigDecimal> report = SecurityQuantities.byIsin(reportRows);
    List<HoldingDifference> differences =
        isinsOf(registry, report).stream()
            .filter(isin -> differs(registry.get(isin), report.get(isin)))
            .map(isin -> new HoldingDifference(isin, registry.get(isin), report.get(isin)))
            .toList();
    if (differences.isEmpty()) {
      return new Compared(differences);
    }
    if (holdsNothing(registry)) {
      return new RegistryHasNoHoldings(differences);
    }
    if (holdsNothing(SecurityQuantities.byIsin(wholeReport))) {
      return new ReportHasNoSecurities();
    }
    return new Compared(differences);
  }

  private static boolean holdsNothing(Map<String, BigDecimal> quantities) {
    return quantities.values().stream().allMatch(quantity -> quantity.signum() == 0);
  }

  private static boolean isNotExcluded(FundPosition position, Set<String> excludedIsins) {
    String isin = position.getAccountId();
    return isin == null || !excludedIsins.contains(isin);
  }

  private boolean differs(
      @Nullable BigDecimal registryQuantity, @Nullable BigDecimal reportQuantity) {
    if (registryQuantity == null) {
      return isHeld(reportQuantity);
    }
    if (reportQuantity == null) {
      return isHeld(registryQuantity);
    }
    if (isWholeUnits(registryQuantity) && isWholeUnits(reportQuantity)) {
      return registryQuantity.compareTo(reportQuantity) != 0;
    }
    return registryQuantity.subtract(reportQuantity).abs().compareTo(tolerance) > 0;
  }

  private static boolean isWholeUnits(BigDecimal quantity) {
    return quantity.signum() == 0 || quantity.stripTrailingZeros().scale() <= 0;
  }

  private static boolean isHeld(@Nullable BigDecimal quantity) {
    return quantity != null && quantity.signum() != 0;
  }

  private List<MismatchEntry> mismatchesBetween(
      Map<String, BigDecimal> ourQuantities, Map<String, BigDecimal> theirQuantities) {
    return isinsOf(ourQuantities, theirQuantities).stream()
        .map(isin -> mismatch(isin, ourQuantities.get(isin), theirQuantities.get(isin)))
        .filter(mismatch -> exceedsTheTolerance(mismatch.delta()))
        .toList();
  }

  private static MismatchEntry mismatch(
      String isin, @Nullable BigDecimal ourQuantity, @Nullable BigDecimal theirQuantity) {
    BigDecimal delta = heldUnits(ourQuantity).subtract(heldUnits(theirQuantity));
    return new MismatchEntry(isin, ourQuantity, theirQuantity, delta, ZERO);
  }

  private static BigDecimal heldUnits(@Nullable BigDecimal quantity) {
    return quantity == null ? ZERO : quantity;
  }

  private static Set<String> isinsOf(
      Map<String, BigDecimal> ourQuantities, Map<String, BigDecimal> theirQuantities) {
    Set<String> allIsins = new TreeSet<>();
    allIsins.addAll(ourQuantities.keySet());
    allIsins.addAll(theirQuantities.keySet());
    return allIsins;
  }

  private static List<String> securitiesWithoutQuantity(List<FundPosition> reportRows) {
    return reportRows.stream()
        .filter(position -> position.getQuantity() == null)
        .map(FundPosition::getAccountId)
        .filter(Objects::nonNull)
        .distinct()
        .sorted()
        .toList();
  }

  private void skip(
      TulevaFund fund,
      LocalDate asOfDate,
      Map<String, BigDecimal> ourQuantities,
      Map<String, BigDecimal> theirQuantities,
      CostBasisRefresh costBasisRefresh) {
    if (ourQuantities.isEmpty() && theirQuantities.isEmpty()) {
      log.warn(
          "Portfolio reconciliation had nothing to compare: fundCode={}, asOfDate={}",
          fund.getCode(),
          asOfDate);
      return;
    }
    log.warn(
        "Portfolio reconciliation skipped, one side is empty: fundCode={}, asOfDate={}, ourIsinCount={}, theirIsinCount={}",
        fund.getCode(),
        asOfDate,
        ourQuantities.size(),
        theirQuantities.size());
    eventPublisher.publishEvent(
        new PortfolioReconciliationSkippedEvent(
            fund, asOfDate, ourQuantities, theirQuantities, costBasisRefresh));
  }

  private boolean exceedsTheTolerance(BigDecimal delta) {
    return delta.abs().compareTo(tolerance) > 0;
  }

  private Map<String, BigDecimal> readOurQuantities(TulevaFund fund, LocalDate asOfDate) {
    List<PortfolioCostBasisSnapshot> snapshots =
        costBasisService.snapshotForFundAndDate(fund, asOfDate);
    Map<String, BigDecimal> result = new HashMap<>();
    snapshots.forEach(snapshot -> result.put(snapshot.instrumentIsin(), snapshot.quantity()));
    return result;
  }

  void setTolerance(BigDecimal tolerance) {
    this.tolerance = tolerance;
  }
}
