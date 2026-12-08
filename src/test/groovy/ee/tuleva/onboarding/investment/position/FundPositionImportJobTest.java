package ee.tuleva.onboarding.investment.position;

import static ee.tuleva.onboarding.investment.check.health.HealthCheckResult.ReportPresence.MISSING_FROM_REPORT;
import static ee.tuleva.onboarding.investment.check.health.HealthCheckSeverity.FAIL;
import static ee.tuleva.onboarding.investment.check.health.HealthCheckSeverity.WARNING;
import static ee.tuleva.onboarding.investment.check.health.HealthCheckType.COMPLETENESS;
import static ee.tuleva.onboarding.investment.check.health.HealthCheckType.FUND_IN_REPORT;
import static ee.tuleva.onboarding.investment.check.health.HealthCheckType.ISIN_MATCH;
import static ee.tuleva.onboarding.investment.position.AccountType.CASH;
import static ee.tuleva.onboarding.investment.position.AccountType.SECURITY;
import static ee.tuleva.onboarding.investment.report.ReportProvider.SEB;
import static ee.tuleva.onboarding.investment.report.ReportProvider.SWEDBANK;
import static ee.tuleva.onboarding.investment.report.ReportType.PENDING_TRANSACTIONS;
import static ee.tuleva.onboarding.investment.report.ReportType.POSITIONS;
import static ee.tuleva.onboarding.pipeline.PipelineStep.POSITION_IMPORT;
import static ee.tuleva.onboarding.tulevafund.TulevaFund.TUK00;
import static ee.tuleva.onboarding.tulevafund.TulevaFund.TUK75;
import static ee.tuleva.onboarding.tulevafund.TulevaFund.TUV100;
import static java.util.Map.entry;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.*;

import ee.tuleva.onboarding.investment.SettableClock;
import ee.tuleva.onboarding.investment.check.health.HealthCheckFinding;
import ee.tuleva.onboarding.investment.check.health.HealthCheckNotifier;
import ee.tuleva.onboarding.investment.check.health.HealthCheckResult;
import ee.tuleva.onboarding.investment.check.health.HealthCheckService;
import ee.tuleva.onboarding.investment.event.FundPositionsImported;
import ee.tuleva.onboarding.investment.event.ReportImportCompleted;
import ee.tuleva.onboarding.investment.position.FundPositionImportService.ImportResult;
import ee.tuleva.onboarding.investment.position.parser.SebFundPositionParser;
import ee.tuleva.onboarding.investment.report.InvestmentReport;
import ee.tuleva.onboarding.investment.report.InvestmentReportService;
import ee.tuleva.onboarding.investment.report.SebReportAsOfDate;
import ee.tuleva.onboarding.pipeline.PipelineTracker;
import ee.tuleva.onboarding.savings.fund.nav.NavPositionsUpdated;
import ee.tuleva.onboarding.tulevafund.TulevaFund;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.context.ApplicationEventPublisher;

@ExtendWith(MockitoExtension.class)
class FundPositionImportJobTest {

  @Mock private FundPositionRepository repository;
  @Mock private InvestmentReportService reportService;
  @Mock private FundPositionLedgerService fundPositionLedgerService;
  @Mock private HealthCheckService healthCheckService;
  @Mock private HealthCheckNotifier healthCheckNotifier;
  @Mock private ApplicationEventPublisher eventPublisher;
  @Mock private PipelineTracker pipelineTracker;

  private SebFundPositionParser sebParser;
  private FundPositionImportService importService;
  private FundPositionImportJob job;

  @BeforeEach
  void setUp() {
    sebParser = new SebFundPositionParser(Clock.systemUTC(), new SebReportAsOfDate());
    importService = new FundPositionImportService(repository, Clock.systemUTC());
    lenient().when(healthCheckService.check(any(), anyList(), anyInt())).thenReturn(List.of());
    job =
        new FundPositionImportJob(
            sebParser,
            importService,
            reportService,
            fundPositionLedgerService,
            healthCheckService,
            healthCheckNotifier,
            Clock.systemUTC(),
            eventPublisher,
            pipelineTracker);
  }

  private static final List<Map<String, Object>> SAMPLE_RAW_DATA =
      List.of(
          Map.ofEntries(
              entry("Client name", "TUK75"),
              entry("Account", "EE861010220306591229"),
              entry("ISIN", "IE00BFG1TM61"),
              entry("Name", "ISHARES DEV WLD ESG"),
              entry("Quantity", "1000000"),
              entry("Currency", "EUR"),
              entry("Market Value (EUR)", "33500000")),
          Map.ofEntries(
              entry("Client name", "TUK75"),
              entry("Account", "EE861010220306591229"),
              entry("ISIN", ""),
              entry("Name", "Cash account in SEB Pank"),
              entry("Quantity", "5000000"),
              entry("Currency", "EUR"),
              entry("Market Value (EUR)", "5000000")),
          Map.ofEntries(
              entry("Client name", "TUV100"),
              entry("Account", "EE861010220306591230"),
              entry("ISIN", "IE00BFNM3G45"),
              entry("Name", "ISHARES USA ESG"),
              entry("Quantity", "500000"),
              entry("Currency", "EUR"),
              entry("Market Value (EUR)", "6000000")));

  private InvestmentReport createSebReport(LocalDate date) {
    return InvestmentReport.builder()
        .provider(SEB)
        .reportType(POSITIONS)
        .reportDate(date)
        .rawData(SAMPLE_RAW_DATA)
        .metadata(Map.of("asOfDate", date.toString(), "sentDate", date.plusDays(1).toString()))
        .createdAt(Instant.now())
        .build();
  }

  @Test
  void importForProviderAndDate_parsesAndSavesPositions() {
    LocalDate date = LocalDate.of(2026, 1, 5);
    when(reportService.getReport(SEB, POSITIONS, date))
        .thenReturn(Optional.of(createSebReport(date)));
    when(repository.findByNavDateAndFundAndAccountTypeAndAccountName(any(), any(), any(), any()))
        .thenReturn(Optional.empty());

    job.importForProviderAndDate(SEB, date);

    verify(repository, times(3)).save(any(FundPosition.class));
  }

  @Test
  void importForProviderAndDate_skipsExistingPositions() {
    LocalDate date = LocalDate.of(2026, 1, 5);
    when(reportService.getReport(SEB, POSITIONS, date))
        .thenReturn(Optional.of(createSebReport(date)));
    when(repository.findByNavDateAndFundAndAccountTypeAndAccountName(
            eq(LocalDate.of(2026, 1, 5)), eq(TUK75), eq(SECURITY), eq("ISHARES DEV WLD ESG")))
        .thenReturn(
            Optional.of(
                FundPosition.builder()
                    .navDate(date)
                    .fund(TUK75)
                    .accountType(SECURITY)
                    .accountName("ISHARES DEV WLD ESG")
                    .quantity(new java.math.BigDecimal("1000000"))
                    .marketPrice(null)
                    .marketValue(new java.math.BigDecimal("33500000"))
                    .build()));
    when(repository.findByNavDateAndFundAndAccountTypeAndAccountName(
            eq(LocalDate.of(2026, 1, 5)), eq(TUK75), eq(CASH), eq("Cash account in SEB Pank")))
        .thenReturn(Optional.empty());
    when(repository.findByNavDateAndFundAndAccountTypeAndAccountName(
            eq(LocalDate.of(2026, 1, 5)), eq(TUV100), eq(SECURITY), eq("ISHARES USA ESG")))
        .thenReturn(Optional.empty());

    job.importForProviderAndDate(SEB, date);

    verify(repository, times(2)).save(any(FundPosition.class));
  }

  @Test
  void importForProviderAndDate_publishesNavPositionsUpdated_forFundsWithChangedRows() {
    LocalDate date = LocalDate.of(2026, 1, 5);
    given(reportService.getReport(SEB, POSITIONS, date))
        .willReturn(Optional.of(createSebReport(date)));
    given(repository.findByNavDateAndFundAndAccountTypeAndAccountName(any(), any(), any(), any()))
        .willReturn(Optional.empty());
    given(
            repository.findByNavDateAndFundAndAccountTypeAndAccountName(
                eq(date), eq(TUK75), eq(SECURITY), eq("ISHARES DEV WLD ESG")))
        .willReturn(
            Optional.of(
                FundPosition.builder()
                    .navDate(date)
                    .fund(TUK75)
                    .accountType(SECURITY)
                    .accountName("ISHARES DEV WLD ESG")
                    .quantity(new java.math.BigDecimal("999999"))
                    .marketValue(new java.math.BigDecimal("33500000"))
                    .build()));

    job.importForProviderAndDate(SEB, date);

    var inOrder = inOrder(fundPositionLedgerService, eventPublisher);
    inOrder.verify(fundPositionLedgerService).rerecordPositionsFromDate(TUK75, date);
    inOrder.verify(eventPublisher).publishEvent(new NavPositionsUpdated(TUK75, date, 2));
    verify(eventPublisher).publishEvent(new NavPositionsUpdated(TUV100, date, 1));
  }

  @Test
  void importForProviderAndDate_doesNotPublishNavPositionsUpdated_whenNothingChanged() {
    LocalDate date = LocalDate.of(2026, 1, 5);
    given(reportService.getReport(SEB, POSITIONS, date))
        .willReturn(Optional.of(createSebReport(date)));
    given(
            repository.findByNavDateAndFundAndAccountTypeAndAccountName(
                eq(date), eq(TUK75), eq(SECURITY), eq("ISHARES DEV WLD ESG")))
        .willReturn(
            Optional.of(
                existingPosition(
                    date, TUK75, SECURITY, "ISHARES DEV WLD ESG", "1000000", "33500000")));
    given(
            repository.findByNavDateAndFundAndAccountTypeAndAccountName(
                eq(date), eq(TUK75), eq(CASH), eq("Cash account in SEB Pank")))
        .willReturn(
            Optional.of(
                existingPosition(
                    date, TUK75, CASH, "Cash account in SEB Pank", "5000000", "5000000")));
    given(
            repository.findByNavDateAndFundAndAccountTypeAndAccountName(
                eq(date), eq(TUV100), eq(SECURITY), eq("ISHARES USA ESG")))
        .willReturn(
            Optional.of(
                existingPosition(date, TUV100, SECURITY, "ISHARES USA ESG", "500000", "6000000")));

    job.importForProviderAndDate(SEB, date);

    verify(eventPublisher, never()).publishEvent(any(NavPositionsUpdated.class));
    verify(fundPositionLedgerService, never()).rerecordPositionsFromDate(any(), any());
  }

  private static FundPosition existingPosition(
      LocalDate date,
      TulevaFund fund,
      ee.tuleva.onboarding.investment.position.AccountType accountType,
      String accountName,
      String quantity,
      String marketValue) {
    return FundPosition.builder()
        .navDate(date)
        .fund(fund)
        .accountType(accountType)
        .accountName(accountName)
        .quantity(new java.math.BigDecimal(quantity))
        .marketPrice(accountType == CASH ? java.math.BigDecimal.ONE : null)
        .marketValue(new java.math.BigDecimal(marketValue))
        .build();
  }

  @Test
  void importForProviderAndDate_stillImports_whenTheReportCarriesNoAsOfDate() {
    LocalDate date = LocalDate.of(2026, 1, 5);
    var report =
        InvestmentReport.builder()
            .provider(SEB)
            .reportType(POSITIONS)
            .reportDate(date)
            .rawData(
                List.of(
                    Map.of(
                        "Client name", "TKF100",
                        "Account", "EE861010220306591229",
                        "Name", "Cash account in SEB Pank",
                        "Quantity", "1000",
                        "Currency", "EUR",
                        "Market Value (EUR)", "1000")))
            .metadata(Map.of())
            .createdAt(Instant.now())
            .build();
    given(reportService.getReport(SEB, POSITIONS, date)).willReturn(Optional.of(report));
    given(repository.findByNavDateAndFundAndAccountTypeAndAccountName(any(), any(), any(), any()))
        .willReturn(Optional.empty());

    var result = job.importForProviderAndDate(SEB, date);

    assertThat(result.imported()).isEqualTo(1);
  }

  @Test
  void importForProviderAndDate_handlesNoReportInDatabase() {
    LocalDate date = LocalDate.of(2026, 1, 5);
    when(reportService.getReport(SEB, POSITIONS, date)).thenReturn(Optional.empty());

    job.importForProviderAndDate(SEB, date);

    verify(repository, never()).save(any());
  }

  @Test
  void runsTheFullPositionPipelineWhenSebCorrectsATradeListForPositionsAlreadyStored() {
    var asOf = LocalDate.now(ZoneOffset.UTC).minusDays(1);
    var storedUnder = asOf.plusDays(1);
    lenient().when(reportService.getReport(any(), any(), any())).thenReturn(Optional.empty());
    when(reportService.getReport(SEB, PENDING_TRANSACTIONS, storedUnder))
        .thenReturn(Optional.of(tradeList(asOf, storedUnder)));
    when(reportService.getReport(SEB, POSITIONS, asOf))
        .thenReturn(Optional.of(createSebReport(asOf)));
    when(repository.findByNavDateAndFundAndAccountTypeAndAccountName(any(), any(), any(), any()))
        .thenReturn(Optional.empty());

    job.onReportImportCompleted(
        new ReportImportCompleted(SEB, PENDING_TRANSACTIONS, storedUnder, 7));

    verify(healthCheckService).check(any(), anyList(), anyInt());
    verify(eventPublisher).publishEvent(any(FundPositionsImported.class));
  }

  @Test
  void checksAReportUnderItsAsOfDateWithTheCountOfItsPositionRows() {
    var date = LocalDate.of(2026, 1, 5);
    var asOf = LocalDate.of(2026, 1, 2);
    when(reportService.getReport(SEB, POSITIONS, date))
        .thenReturn(
            Optional.of(
                positionsReport(
                    date,
                    asOf,
                    List.of(
                        Map.of("Fund Management Company:", "Sent:", "Tuleva Fondid AS", "x"),
                        Map.of("Client name", "Some Other Fund", "Name", "Cash account"),
                        Map.of("Client name", "TUK75", "Account", "EE861010220306591229")))));

    job.importForProviderAndDate(SEB, date);

    verify(healthCheckService).check(asOf, List.of(), 1);
  }

  @Test
  void checksAReportWithNoDataRowsAsHavingNoPositionRows() {
    var date = LocalDate.of(2026, 1, 5);
    var asOf = LocalDate.of(2026, 1, 2);
    when(reportService.getReport(SEB, POSITIONS, date))
        .thenReturn(Optional.of(positionsReport(date, asOf, List.of())));

    job.importForProviderAndDate(SEB, date);

    verify(healthCheckService).check(asOf, List.of(), 0);
  }

  private static InvestmentReport positionsReport(
      LocalDate date, LocalDate asOf, List<Map<String, Object>> rawData) {
    return InvestmentReport.builder()
        .provider(SEB)
        .reportType(POSITIONS)
        .reportDate(date)
        .rawData(rawData)
        .metadata(Map.of("asOfDate", asOf.toString(), "sentDate", date.toString()))
        .createdAt(Instant.now())
        .build();
  }

  @Test
  void leavesTheMorningsPositionsImportToRunOnceWhenTheTradeListArrivesFirst() {
    var date = LocalDate.now(ZoneOffset.UTC);
    when(reportService.getReport(SEB, PENDING_TRANSACTIONS, date))
        .thenReturn(Optional.of(tradeList(date, date)));
    when(reportService.getReport(SEB, POSITIONS, date)).thenReturn(Optional.empty());

    job.onReportImportCompleted(new ReportImportCompleted(SEB, PENDING_TRANSACTIONS, date, 7));

    verifyNoInteractions(healthCheckService);
    verify(eventPublisher, never()).publishEvent(any());
  }

  private InvestmentReport tradeList(LocalDate asOf, LocalDate storedUnder) {
    return InvestmentReport.builder()
        .provider(SEB)
        .reportType(PENDING_TRANSACTIONS)
        .reportDate(storedUnder)
        .metadata(Map.of("asOfDate", asOf.toString()))
        .createdAt(Instant.now())
        .build();
  }

  @Test
  void runImport_looksUpOnlySebPositionsForTheLookbackWindow() {
    when(reportService.getReport(any(), any(), any())).thenReturn(Optional.empty());

    job.runImport();

    verify(reportService, times(14)).getReport(eq(SEB), eq(POSITIONS), any());
    verify(reportService, times(14)).getReport(any(), any(), any());
  }

  @Test
  void failsThePositionImportStepWhenADaysImportCrashes() {
    var crashedDate = LocalDate.now(ZoneOffset.UTC).minusDays(2);
    given(reportService.getReport(any(), any(), any())).willReturn(Optional.empty());
    given(reportService.getReport(SEB, POSITIONS, crashedDate))
        .willThrow(new IllegalStateException("unparseable row"));

    job.onFundPositionImportRequested();

    verify(pipelineTracker)
        .stepFailed(
            POSITION_IMPORT,
            "Position import crashed, cause in the application log: provider=SEB, dates=["
                + crashedDate
                + "], error=IllegalStateException");
    verify(pipelineTracker, never()).stepCompleted(eq(POSITION_IMPORT));
    verify(pipelineTracker, never()).stepCompleted(eq(POSITION_IMPORT), anyString());
    verify(eventPublisher).publishEvent(any(FundPositionsImported.class));
  }

  @Test
  void aCrashedDaysFailureAlsoSaysWhatTheOtherDaysImported() {
    var crashedDate = LocalDate.now(ZoneOffset.UTC).minusDays(2);
    var importedDate = LocalDate.now(ZoneOffset.UTC).minusDays(1);
    given(reportService.getReport(any(), any(), any())).willReturn(Optional.empty());
    given(reportService.getReport(SEB, POSITIONS, crashedDate))
        .willThrow(new IllegalStateException("unparseable row"));
    given(reportService.getReport(SEB, POSITIONS, importedDate))
        .willReturn(Optional.of(createSebReport(importedDate)));
    given(repository.findByNavDateAndFundAndAccountTypeAndAccountName(any(), any(), any(), any()))
        .willReturn(Optional.empty());

    job.onFundPositionImportRequested();

    verify(pipelineTracker)
        .stepFailed(
            POSITION_IMPORT,
            "Position import crashed, cause in the application log: provider=SEB, dates=["
                + crashedDate
                + "], error=IllegalStateException, imported=3 new, 0 updated");
  }

  @Test
  void completesThePositionImportStepWithTheTotalsWhenDaysImportWithoutACrash() {
    var importedDate = LocalDate.now(ZoneOffset.UTC).minusDays(1);
    given(reportService.getReport(any(), any(), any())).willReturn(Optional.empty());
    given(reportService.getReport(SEB, POSITIONS, importedDate))
        .willReturn(Optional.of(createSebReport(importedDate)));
    given(repository.findByNavDateAndFundAndAccountTypeAndAccountName(any(), any(), any(), any()))
        .willReturn(Optional.empty());

    job.onFundPositionImportRequested();

    verify(pipelineTracker).stepCompleted(POSITION_IMPORT, "3 new, 0 updated");
    verify(pipelineTracker, never()).stepFailed(eq(POSITION_IMPORT), any());
  }

  @Test
  void completesThePositionImportStepWhenNoDayCrashes() {
    given(reportService.getReport(any(), any(), any())).willReturn(Optional.empty());

    job.onFundPositionImportRequested();

    verify(pipelineTracker).stepCompleted(POSITION_IMPORT);
    verify(pipelineTracker, never()).stepFailed(eq(POSITION_IMPORT), any());
  }

  @Test
  void runImport_continuesOnError() {
    when(reportService.getReport(any(), any(), any())).thenThrow(new RuntimeException("DB error"));

    job.runImport();

    verify(reportService, times(14)).getReport(any(), any(), any());
  }

  @Test
  void importForProviderAndDate_recordsToLedgerForNavCalculationFunds() {
    LocalDate date = LocalDate.of(2026, 1, 5);
    when(reportService.getReport(SEB, POSITIONS, date))
        .thenReturn(Optional.of(createSebReport(date)));
    when(repository.findByNavDateAndFundAndAccountTypeAndAccountName(any(), any(), any(), any()))
        .thenReturn(Optional.empty());

    job.importForProviderAndDate(SEB, date);

    verify(fundPositionLedgerService).recordPositionsToLedger(TUK75, date);
    verify(fundPositionLedgerService).recordPositionsToLedger(TUV100, date);
  }

  @Test
  void importForProviderAndDate_doesNotRecordToLedger_whenNoReportFound() {
    LocalDate date = LocalDate.of(2026, 1, 5);
    when(reportService.getReport(SEB, POSITIONS, date)).thenReturn(Optional.empty());

    job.importForProviderAndDate(SEB, date);

    verify(fundPositionLedgerService, never())
        .recordPositionsToLedger(any(TulevaFund.class), any());
  }

  @Test
  void importForProviderAndDate_blocksOnlyTheFailingFund() {
    LocalDate date = LocalDate.of(2026, 1, 5);
    when(reportService.getReport(SEB, POSITIONS, date))
        .thenReturn(Optional.of(createSebReport(date)));
    when(healthCheckService.check(any(), anyList(), anyInt()))
        .thenReturn(List.of(isinMatchFail(TUK75, date)));

    var result = job.importForProviderAndDate(SEB, date);

    assertThat(result.changedRowsByFund()).containsOnlyKeys(TUV100);
    verify(repository, times(1)).save(any(FundPosition.class));
    verify(healthCheckNotifier).notify(eq(SEB), eq(date), anyList(), eq(Map.of()), any());

    verify(fundPositionLedgerService).recordPositionsToLedger(TUV100, date);
    verify(eventPublisher).publishEvent(new NavPositionsUpdated(TUV100, date, 1));
    verify(fundPositionLedgerService, never()).recordPositionsToLedger(TUK75, date);
    verify(fundPositionLedgerService, never()).rerecordPositionsFromDate(TUK75, date);
  }

  @Test
  void importForProviderAndDate_tellsTheNotifierWhenItStartedReadingTheReportNotWhenItWasRead() {
    LocalDate date = LocalDate.of(2026, 1, 5);
    var startedAt = Instant.parse("2026-01-06T07:10:00Z");
    var clock = new SettableClock();
    clock.fixAt(startedAt, ZoneOffset.UTC);
    var results = List.of(isinMatchFail(TUK75, date));
    given(reportService.getReport(SEB, POSITIONS, date))
        .willAnswer(
            reading -> {
              clock.fixAt(startedAt.plusSeconds(5), ZoneOffset.UTC);
              return Optional.of(createSebReport(date));
            });
    given(healthCheckService.check(any(), anyList(), anyInt())).willReturn(results);
    var jobWithAClockTheReportReadMovesOn =
        new FundPositionImportJob(
            sebParser,
            importService,
            reportService,
            fundPositionLedgerService,
            healthCheckService,
            healthCheckNotifier,
            clock,
            eventPublisher,
            pipelineTracker);

    jobWithAClockTheReportReadMovesOn.importForProviderAndDate(SEB, date);

    verify(healthCheckNotifier).notify(SEB, date, results, Map.of(), startedAt);
  }

  @Test
  void
      importForProviderAndDate_tellsTheNotifierWhenItBlocksAFundWhosePositionsAreAlreadyImported() {
    LocalDate date = LocalDate.of(2026, 1, 5);
    var importedAt = Instant.parse("2026-01-06T07:10:00Z");
    var results = List.of(isinMatchFail(TUK75, date));
    given(reportService.getReport(SEB, POSITIONS, date))
        .willReturn(Optional.of(createSebReport(date)));
    given(healthCheckService.check(any(), anyList(), anyInt())).willReturn(results);
    given(repository.findLastImportedAt(TUK75, date)).willReturn(Optional.of(importedAt));

    job.importForProviderAndDate(SEB, date);

    verify(healthCheckNotifier)
        .notify(eq(SEB), eq(date), eq(results), eq(Map.of(TUK75, importedAt)), any());
  }

  @Test
  void
      importForProviderAndDate_tellsTheNotifierWhenAFundMissingFromTheReportHasPositionsImportedEarlier() {
    LocalDate date = LocalDate.of(2026, 1, 5);
    var importedAt = Instant.parse("2026-01-06T07:10:00Z");
    var results =
        List.of(
            new HealthCheckResult(
                TUK00,
                date,
                List.of(
                    new HealthCheckFinding(
                        TUK00, FUND_IN_REPORT, WARNING, "TUK00: not in SEB's position report")),
                MISSING_FROM_REPORT));
    given(reportService.getReport(SEB, POSITIONS, date))
        .willReturn(Optional.of(createSebReport(date)));
    given(healthCheckService.check(any(), anyList(), anyInt())).willReturn(results);
    given(repository.findLastImportedAt(TUK00, date)).willReturn(Optional.of(importedAt));

    job.importForProviderAndDate(SEB, date);

    verify(healthCheckNotifier)
        .notify(eq(SEB), eq(date), eq(results), eq(Map.of(TUK00, importedAt)), any());
  }

  @Test
  void importForProviderAndDate_importsNothing_whenEveryFundFails() {
    LocalDate date = LocalDate.of(2026, 1, 5);
    when(reportService.getReport(SEB, POSITIONS, date))
        .thenReturn(Optional.of(createSebReport(date)));
    when(healthCheckService.check(any(), anyList(), anyInt()))
        .thenReturn(List.of(isinMatchFail(TUK75, date), isinMatchFail(TUV100, date)));

    var result = job.importForProviderAndDate(SEB, date);

    assertThat(result.imported()).isEqualTo(0);
    assertThat(result.updated()).isEqualTo(0);
    verify(repository, never()).save(any(FundPosition.class));
    verify(healthCheckNotifier).notify(eq(SEB), eq(date), anyList(), eq(Map.of()), any());
  }

  @Test
  void importForProviderAndDate_blocksTheFundWithANegativeSecurityQuantity() {
    LocalDate date = LocalDate.of(2026, 1, 5);
    when(reportService.getReport(SEB, POSITIONS, date))
        .thenReturn(Optional.of(createSebReport(date)));
    when(healthCheckService.check(any(), anyList(), anyInt()))
        .thenReturn(
            List.of(
                new HealthCheckResult(
                    TUK75,
                    date,
                    List.of(
                        new HealthCheckFinding(
                            TUK75,
                            COMPLETENESS,
                            FAIL,
                            "TUK75: negative SECURITY quantity -50 for ISIN IE00BFG1TM61")))));

    var result = job.importForProviderAndDate(SEB, date);

    assertThat(result.changedRowsByFund()).containsOnlyKeys(TUV100);
  }

  @Test
  void importForProviderAndDate_importsAFundThatHasNoHealthResultOfItsOwn() {
    LocalDate date = LocalDate.of(2026, 1, 5);
    when(reportService.getReport(SEB, POSITIONS, date))
        .thenReturn(Optional.of(createSebReport(date)));
    when(healthCheckService.check(any(), anyList(), anyInt()))
        .thenReturn(List.of(isinMatchFail(TUK75, date)));

    var result = job.importForProviderAndDate(SEB, date);

    assertThat(result.changedRowsByFund()).containsOnlyKeys(TUV100);
    verify(fundPositionLedgerService).recordPositionsToLedger(TUV100, date);
  }

  private static HealthCheckResult isinMatchFail(TulevaFund fund, LocalDate date) {
    return new HealthCheckResult(
        fund, date, List.of(new HealthCheckFinding(fund, ISIN_MATCH, FAIL, "unknown ISIN")));
  }

  // A check that could not run is not a check that failed. The nav flow check reports NOT_RUN for a
  // missing threshold row or an exit it cannot price, and the day's positions must still import.
  @Test
  void importForProviderAndDate_proceedsAndNotifiesOnNotRun() {
    LocalDate date = LocalDate.of(2026, 1, 5);
    when(reportService.getReport(SEB, POSITIONS, date))
        .thenReturn(Optional.of(createSebReport(date)));
    when(repository.findByNavDateAndFundAndAccountTypeAndAccountName(any(), any(), any(), any()))
        .thenReturn(Optional.empty());
    var notRunResult =
        new HealthCheckResult(
            TUK75,
            date,
            List.of(
                new ee.tuleva.onboarding.investment.check.health.HealthCheckFinding(
                    TUK75,
                    ee.tuleva.onboarding.investment.check.health.HealthCheckType
                        .NAV_FLOW_CONSISTENCY,
                    ee.tuleva.onboarding.investment.check.health.HealthCheckSeverity.NOT_RUN,
                    "NAV flow could not be reconciled: NAV_FLOW_CONSISTENCY_THRESHOLD is not"
                        + " configured yet")));
    when(healthCheckService.check(any(), anyList(), anyInt())).thenReturn(List.of(notRunResult));

    job.importForProviderAndDate(SEB, date);

    verify(repository, times(3)).save(any(FundPosition.class));
    verify(healthCheckNotifier).notify(eq(SEB), eq(date), anyList(), eq(Map.of()), any());
  }

  @Test
  void importForProviderAndDate_proceedsAndNotifiesOnWarning() {
    LocalDate date = LocalDate.of(2026, 1, 5);
    when(reportService.getReport(SEB, POSITIONS, date))
        .thenReturn(Optional.of(createSebReport(date)));
    when(repository.findByNavDateAndFundAndAccountTypeAndAccountName(any(), any(), any(), any()))
        .thenReturn(Optional.empty());
    var warningResult =
        new HealthCheckResult(
            TUK75,
            date,
            List.of(
                new ee.tuleva.onboarding.investment.check.health.HealthCheckFinding(
                    TUK75,
                    ee.tuleva.onboarding.investment.check.health.HealthCheckType.COMPLETENESS,
                    ee.tuleva.onboarding.investment.check.health.HealthCheckSeverity.WARNING,
                    "no CASH")));
    when(healthCheckService.check(any(), anyList(), anyInt())).thenReturn(List.of(warningResult));

    job.importForProviderAndDate(SEB, date);

    verify(repository, times(3)).save(any(FundPosition.class));
    verify(healthCheckNotifier).notify(eq(SEB), eq(date), anyList(), eq(Map.of()), any());
  }

  @Test
  void importForProviderAndDate_importsNothing_forAProviderWithoutAParser() {
    LocalDate date = LocalDate.of(2026, 1, 5);

    var result = job.importForProviderAndDate(SWEDBANK, date);

    assertThat(result).isEqualTo(ImportResult.none());
    verify(reportService, never()).getReport(any(), any(), any());
    verify(repository, never()).save(any());
  }
}
