package ee.tuleva.onboarding.investment.transaction.ingest;

import ee.tuleva.onboarding.investment.transaction.PortfolioCostBasisService;
import ee.tuleva.onboarding.investment.transaction.PortfolioCostBasisSnapshot;
import ee.tuleva.onboarding.investment.transaction.ingest.PortfolioReconciliationMismatchEvent.MismatchEntry;
import ee.tuleva.onboarding.investment.transaction.portfolio.CostBasisRefresh;
import ee.tuleva.onboarding.tulevafund.TulevaFund;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;

@Slf4j
@Service
@RequiredArgsConstructor
public class PortfolioReconciliationService {

  private static final BigDecimal DEFAULT_TOLERANCE = BigDecimal.ONE;

  private final PortfolioCostBasisService costBasisService;
  private final NavReportPositionLookup navReportLookup;
  private final UnexecutedPendingTrades unexecutedPendingTrades;
  private final ApplicationEventPublisher eventPublisher;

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

    Set<String> allIsins = new TreeSet<>();
    allIsins.addAll(ourQuantities.keySet());
    allIsins.addAll(theirQuantities.keySet());

    List<MismatchEntry> mismatches = new ArrayList<>();
    for (String isin : allIsins) {
      BigDecimal ourQty = ourQuantities.get(isin);
      BigDecimal theirQty = theirQuantities.get(isin);
      BigDecimal ourEffective = ourQty == null ? BigDecimal.ZERO : ourQty;
      BigDecimal theirEffective = theirQty == null ? BigDecimal.ZERO : theirQty;
      BigDecimal delta = ourEffective.subtract(theirEffective);

      if (exceedsTheTolerance(delta)) {
        mismatches.add(new MismatchEntry(isin, ourQty, theirQty, delta, BigDecimal.ZERO));
      }
    }

    if (mismatches.isEmpty()) {
      log.info(
          "Portfolio reconciliation OK: fundCode={}, asOfDate={}, isinCount={}",
          fund.getCode(),
          asOfDate,
          allIsins.size());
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
                    entry.withUnexecutedPendingQuantity(
                        pending.getOrDefault(entry.isin(), BigDecimal.ZERO)))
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
