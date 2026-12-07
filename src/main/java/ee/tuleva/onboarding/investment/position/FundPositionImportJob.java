package ee.tuleva.onboarding.investment.position;

import static ee.tuleva.onboarding.investment.report.ReportProvider.SEB;
import static ee.tuleva.onboarding.investment.report.ReportType.PENDING_TRANSACTIONS;
import static ee.tuleva.onboarding.investment.report.ReportType.POSITIONS;
import static ee.tuleva.onboarding.pipeline.PipelineStep.HEALTH_CHECK;
import static ee.tuleva.onboarding.pipeline.PipelineStep.POSITION_IMPORT;
import static java.util.Objects.requireNonNull;
import static java.util.stream.Collectors.toMap;

import ee.tuleva.onboarding.investment.check.health.HealthCheckNotifier;
import ee.tuleva.onboarding.investment.check.health.HealthCheckResult;
import ee.tuleva.onboarding.investment.check.health.HealthCheckService;
import ee.tuleva.onboarding.investment.event.FundPositionsImported;
import ee.tuleva.onboarding.investment.event.ReportImportCompleted;
import ee.tuleva.onboarding.investment.event.RunFundPositionImportRequested;
import ee.tuleva.onboarding.investment.position.FundPositionImportService.ImportResult;
import ee.tuleva.onboarding.investment.position.parser.SebFundPositionParser;
import ee.tuleva.onboarding.investment.report.InvestmentReport;
import ee.tuleva.onboarding.investment.report.InvestmentReportService;
import ee.tuleva.onboarding.investment.report.ReportProvider;
import ee.tuleva.onboarding.investment.report.SebReportHeaders;
import ee.tuleva.onboarding.pipeline.PipelineTracker;
import ee.tuleva.onboarding.savings.fund.nav.NavPositionsUpdated;
import ee.tuleva.onboarding.tulevafund.TulevaFund;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.IntStream;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.Nullable;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

@Slf4j
@Component
@RequiredArgsConstructor
public class FundPositionImportJob {

  private static final int LOOKBACK_DAYS = 14;

  private final SebFundPositionParser parser;
  private final FundPositionImportService importService;
  private final InvestmentReportService reportService;
  private final FundPositionLedgerService fundPositionLedgerService;
  private final HealthCheckService healthCheckService;
  private final HealthCheckNotifier healthCheckNotifier;
  private final Clock clock;
  private final ApplicationEventPublisher eventPublisher;
  private final PipelineTracker pipelineTracker;

  @EventListener
  public void onReportImportCompleted(ReportImportCompleted event) {
    if (event.reportType() == POSITIONS || correctsTradesOfStoredPositions(event)) {
      runImportPipeline();
    }
  }

  private boolean correctsTradesOfStoredPositions(ReportImportCompleted event) {
    if (event.provider() != SEB || event.reportType() != PENDING_TRANSACTIONS) {
      return false;
    }
    return reportService
        .getReport(SEB, PENDING_TRANSACTIONS, event.reportDate())
        .map(SebReportHeaders::asOfDate)
        .flatMap(asOf -> reportService.getReport(SEB, POSITIONS, asOf))
        .isPresent();
  }

  @EventListener(RunFundPositionImportRequested.class)
  public void onFundPositionImportRequested() {
    runImportPipeline();
  }

  private void runImportPipeline() {
    pipelineTracker.stepStarted(POSITION_IMPORT);
    runImport().reportTo(pipelineTracker);

    pipelineTracker.stepStarted(HEALTH_CHECK);
    if (healthCheckFailed) {
      pipelineTracker.stepFailed(
          HEALTH_CHECK,
          requireNonNull(healthCheckFailureDetail, "Health check failed without a failure detail"));
    } else {
      pipelineTracker.stepCompleted(HEALTH_CHECK);
    }

    eventPublisher.publishEvent(new FundPositionsImported());
  }

  private boolean healthCheckFailed;
  private @Nullable String healthCheckFailureDetail;

  record PositionImportRun(@Nullable String totals, @Nullable String crash) {
    void reportTo(PipelineTracker tracker) {
      if (crash != null) {
        tracker.stepFailed(
            POSITION_IMPORT, totals == null ? crash : crash + ", imported=" + totals);
      } else if (totals == null) {
        tracker.stepCompleted(POSITION_IMPORT);
      } else {
        tracker.stepCompleted(POSITION_IMPORT, totals);
      }
    }
  }

  PositionImportRun runImport() {
    healthCheckFailed = false;
    healthCheckFailureDetail = null;
    LocalDate today = LocalDate.now(clock);
    int[] totals = {0, 0};
    List<LocalDate> crashedDates = new ArrayList<>();
    Set<String> crashErrors = new LinkedHashSet<>();
    IntStream.iterate(LOOKBACK_DAYS, i -> i >= 1, i -> i - 1)
        .mapToObj(today::minusDays)
        .forEach(
            date -> {
              try {
                var result = importForProviderAndDate(SEB, date);
                totals[0] += result.imported();
                totals[1] += result.updated();
              } catch (Exception e) {
                log.error("Fund position import failed: provider={}, date={}", SEB, date, e);
                crashedDates.add(date);
                crashErrors.add(e.getClass().getSimpleName());
              }
            });
    var crash =
        crashedDates.isEmpty()
            ? null
            : "Position import crashed, cause in the application log: provider=%s, dates=%s, error=%s"
                .formatted(SEB, crashedDates, String.join(", ", crashErrors));
    var imported =
        totals[0] == 0 && totals[1] == 0
            ? null
            : "%d new, %d updated".formatted(totals[0], totals[1]);
    return new PositionImportRun(imported, crash);
  }

  private Map<TulevaFund, Instant> earlierImportsOfFundsImportingNothing(
      List<HealthCheckResult> healthResults) {
    return healthResults.stream()
        .filter(HealthCheckResult::importsNothing)
        .flatMap(
            result ->
                importService.lastImportedAt(result.fund(), result.checkDate()).stream()
                    .map(importedAt -> Map.entry(result.fund(), importedAt)))
        .collect(toMap(Map.Entry::getKey, Map.Entry::getValue));
  }

  public ImportResult importForProviderAndDate(ReportProvider provider, LocalDate date) {
    log.info("Starting fund position import: provider={}, date={}", provider, date);

    if (provider != SEB) {
      log.warn("No parser configured for provider: provider={}", provider);
      return ImportResult.none();
    }

    var checkedAt = clock.instant();
    Optional<InvestmentReport> report = reportService.getReport(provider, POSITIONS, date);
    if (report.isEmpty()) {
      log.info("No positions report in database: provider={}, date={}", provider, date);
      return ImportResult.none();
    }

    InvestmentReport investmentReport = report.get();
    List<FundPosition> positions =
        parser.parse(
            investmentReport.getRawData(),
            investmentReport.getReportDate(),
            investmentReport.getMetadata());
    log.info(
        "Parsed fund positions: provider={}, date={}, count={}", provider, date, positions.size());

    var navDate =
        parser.navDate(
            investmentReport.getRawData(),
            investmentReport.getReportDate(),
            investmentReport.getMetadata());
    var healthResults =
        healthCheckService.check(
            navDate, positions, parser.positionRows(investmentReport.getRawData()));
    Set<TulevaFund> blockedFunds = HealthCheckResult.blockedFunds(healthResults);
    var earlierImports = earlierImportsOfFundsImportingNothing(healthResults);

    if (!blockedFunds.isEmpty()) {
      healthCheckFailed = true;
      healthCheckFailureDetail =
          "Import blocked: provider=%s, date=%s, funds=%s".formatted(provider, date, blockedFunds);
      log.error(
          "Health check failed, import blocked for these funds: provider={}, date={}, funds={}",
          provider,
          date,
          blockedFunds);
    }

    List<FundPosition> importablePositions =
        positions.stream().filter(position -> !blockedFunds.contains(position.getFund())).toList();
    ImportResult result =
        importablePositions.isEmpty()
            ? ImportResult.none()
            : importService.upsertPositions(importablePositions);

    if (healthCheckNotifier.notify(provider, date, healthResults, earlierImports, checkedAt)) {
      pipelineTracker.markHealthNotificationFired();
    }
    if (importablePositions.isEmpty()) {
      return result;
    }
    if (result.imported() > 0 || result.updated() > 0) {
      pipelineTracker.markChanged();
    }
    log.info(
        "Fund position import completed: provider={}, date={}, imported={}, updated={}, rowCount={}",
        provider,
        date,
        result.imported(),
        result.updated(),
        investmentReport.getRawData().size());

    List<TulevaFund> navFunds =
        importablePositions.stream()
            .map(FundPosition::getFund)
            .filter(TulevaFund::hasNavCalculation)
            .distinct()
            .toList();

    navFunds.forEach(fund -> fundPositionLedgerService.recordPositionsToLedger(fund, date));

    result.changedRowsByFund().entrySet().stream()
        .filter(entry -> entry.getKey().hasNavCalculation())
        .forEach(
            entry -> {
              fundPositionLedgerService.rerecordPositionsFromDate(entry.getKey(), date);
              eventPublisher.publishEvent(
                  new NavPositionsUpdated(entry.getKey(), date, entry.getValue()));
            });

    return result;
  }
}
