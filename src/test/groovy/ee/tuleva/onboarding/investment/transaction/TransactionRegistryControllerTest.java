package ee.tuleva.onboarding.investment.transaction;

import static ee.tuleva.onboarding.investment.transaction.BatchStatus.DRAFT;
import static ee.tuleva.onboarding.tulevafund.TulevaFund.TUK00;
import static ee.tuleva.onboarding.tulevafund.TulevaFund.TUK75;
import static java.nio.charset.StandardCharsets.UTF_8;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import ee.tuleva.onboarding.admin.StatedOperator;
import ee.tuleva.onboarding.investment.epis.EpisReportIngestionResult;
import ee.tuleva.onboarding.investment.epis.EpisReportIngestionService;
import ee.tuleva.onboarding.investment.epis.EpisReportPeriod;
import ee.tuleva.onboarding.investment.epis.EpisReportPeriod.DataDate;
import ee.tuleva.onboarding.investment.epis.EpisReportPeriod.DataDateInCycle;
import ee.tuleva.onboarding.investment.epis.EpisReportPeriod.PaymentMonth;
import ee.tuleva.onboarding.investment.epis.EpisReportPeriod.TiedToCycle;
import ee.tuleva.onboarding.investment.epis.EpisReportRefusedException;
import ee.tuleva.onboarding.investment.epis.FundCycleTimeline;
import ee.tuleva.onboarding.investment.epis.PevaRavaCycle;
import ee.tuleva.onboarding.investment.epis.PevaRavaFlows;
import ee.tuleva.onboarding.investment.epis.PevaRavaLimitDates;
import ee.tuleva.onboarding.investment.epis.PevaRavaPaymentLimit;
import ee.tuleva.onboarding.investment.epis.PevaRavaPhase;
import ee.tuleva.onboarding.investment.epis.PevaRavaReportUploads;
import ee.tuleva.onboarding.investment.epis.PevaRavaStatus;
import ee.tuleva.onboarding.investment.epis.PevaRavaStatusService;
import ee.tuleva.onboarding.investment.epis.R16FundStatus;
import ee.tuleva.onboarding.investment.epis.R16Phase;
import ee.tuleva.onboarding.investment.epis.R16StatusService;
import ee.tuleva.onboarding.investment.epis.R45ReportService;
import ee.tuleva.onboarding.investment.epis.R45Result;
import ee.tuleva.onboarding.investment.epis.SettlementTimingWarning;
import ee.tuleva.onboarding.investment.epis.SettlementTimingWarningService;
import ee.tuleva.onboarding.investment.event.RunSebPendingTransactionReconciliationRequested;
import ee.tuleva.onboarding.investment.report.ReportType;
import ee.tuleva.onboarding.investment.transaction.ingest.FtConfirmationVerificationService;
import ee.tuleva.onboarding.investment.transaction.ingest.HistoricalRegistryImportService;
import ee.tuleva.onboarding.investment.transaction.ingest.SebReconciliationAlreadyRunningException;
import ee.tuleva.onboarding.tulevafund.TulevaFund;
import java.math.BigDecimal;
import java.nio.charset.Charset;
import java.time.Instant;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.event.EventListener;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.event.ApplicationEvents;
import org.springframework.test.context.event.RecordApplicationEvents;
import org.springframework.test.web.servlet.MockMvc;

@WebMvcTest(TransactionRegistryController.class)
@TestPropertySource(
    properties = {"admin.api-token=valid-token", "admin.operator-tokens.alice=alice-token"})
@Import({AdminTokenAuthenticator.class, AdminTokenConfiguration.class})
@WithMockUser
@RecordApplicationEvents
class TransactionRegistryControllerTest {

  @Autowired private MockMvc mockMvc;
  @Autowired private ApplicationEvents applicationEvents;
  @Autowired private ReconciliationLockStandIn reconciliationLock;

  @MockitoBean private TransactionAdminService adminService;
  @MockitoBean private FtConfirmationVerificationService ftConfirmationVerificationService;
  @MockitoBean private HistoricalRegistryImportService historicalRegistryImportService;
  @MockitoBean private EpisReportIngestionService episReportIngestionService;
  @MockitoBean private PevaRavaStatusService pevaRavaStatusService;
  @MockitoBean private R45ReportService r45ReportService;
  @MockitoBean private R16StatusService r16StatusService;
  @MockitoBean private SettlementTimingWarningService settlementTimingWarningService;

  private static final EpisReportPeriod JUNE_11 = new DataDate(LocalDate.parse("2026-06-11"));
  private static final EpisReportPeriod APRIL_CYCLE =
      new TiedToCycle(
          new PevaRavaCycle(LocalDate.parse("2026-03-31"), LocalDate.parse("2026-05-01")));

  private static final String FT_CONFIRMATION_JSON =
      """
      {
        "fund": "TUK75",
        "isin": "IE000F60HVH9",
        "tradeDate": "2026-06-08",
        "quantity": 40434,
        "grossPrice": 10.09
      }
      """;

  @Test
  void triggerMatch_publishesReconciliationEventAndReturnsAccepted() throws Exception {
    mockMvc
        .perform(
            post("/admin/transaction-registry/match")
                .with(csrf())
                .header("X-Admin-Token", "valid-token"))
        .andExpect(status().isAccepted());

    assertThat(applicationEvents.stream(RunSebPendingTransactionReconciliationRequested.class))
        .hasSize(1);
  }

  @BeforeEach
  void freeReconciliationLock() {
    reconciliationLock.held = false;
  }

  @Test
  void triggerMatch_whileAnotherReconciliationOrTheReplayHoldsTheLock_answersConflict()
      throws Exception {
    reconciliationLock.held = true;

    mockMvc
        .perform(
            post("/admin/transaction-registry/match")
                .with(csrf())
                .header("X-Admin-Token", "valid-token"))
        .andExpect(status().isConflict());
  }

  @Test
  void triggerMatch_withInvalidToken_returnsUnauthorized() throws Exception {
    mockMvc
        .perform(
            post("/admin/transaction-registry/match")
                .with(csrf())
                .header("X-Admin-Token", "wrong-token"))
        .andExpect(status().isUnauthorized());

    assertThat(applicationEvents.stream(RunSebPendingTransactionReconciliationRequested.class))
        .isEmpty();
  }

  @Test
  void triggerMatch_withTokenDifferingInLastCharacter_returnsUnauthorized() throws Exception {
    mockMvc
        .perform(
            post("/admin/transaction-registry/match")
                .with(csrf())
                .header("X-Admin-Token", "valid-tokeX"))
        .andExpect(status().isUnauthorized());

    assertThat(applicationEvents.stream(RunSebPendingTransactionReconciliationRequested.class))
        .isEmpty();
  }

  @Test
  void dailySummary_returnsPerFundSummary() throws Exception {
    given(adminService.dailySummary())
        .willReturn(
            new TransactionDailySummary(
                LocalDate.parse("2026-06-11"),
                List.of(
                    new TransactionDailySummary.FundSummary(
                        TUK75,
                        2,
                        new BigDecimal("15000.00"),
                        10L,
                        DRAFT,
                        Instant.parse("2026-06-11T07:00:00Z")),
                    new TransactionDailySummary.FundSummary(
                        TUK00, 0, BigDecimal.ZERO, null, null, null))));

    mockMvc
        .perform(get("/admin/dashboard/daily-summary").header("X-Admin-Token", "valid-token"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.date").value("2026-06-11"))
        .andExpect(jsonPath("$.funds[0].fund").value("TUK75"))
        .andExpect(jsonPath("$.funds[0].unsettledOrderCount").value(2))
        .andExpect(jsonPath("$.funds[0].unsettledOrderAmount").value(15000.00))
        .andExpect(jsonPath("$.funds[0].latestBatchStatus").value("DRAFT"))
        .andExpect(jsonPath("$.funds[1].latestBatchId").doesNotExist());
  }

  @Test
  void dailySummary_withInvalidToken_returnsUnauthorized() throws Exception {
    mockMvc
        .perform(get("/admin/dashboard/daily-summary").header("X-Admin-Token", "wrong-token"))
        .andExpect(status().isUnauthorized());
  }

  @Test
  void ftConfirmation_returnsVerificationResult() throws Exception {
    given(
            ftConfirmationVerificationService.verify(
                new FtConfirmation(
                    TUK75,
                    "IE000F60HVH9",
                    LocalDate.parse("2026-06-08"),
                    new BigDecimal("40434"),
                    new BigDecimal("10.09"))))
        .willReturn(
            new FtConfirmationResult(
                FtVerificationStatus.OK,
                FtVerificationStatus.PENDING_NAV,
                Map.of("orderQuantity", "40434")));

    mockMvc
        .perform(
            post("/admin/transaction-registry/ft-confirmation")
                .with(csrf())
                .header("X-Admin-Token", "valid-token")
                .contentType("application/json")
                .content(FT_CONFIRMATION_JSON))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.quantityStatus").value("OK"))
        .andExpect(jsonPath("$.priceStatus").value("PENDING_NAV"))
        .andExpect(jsonPath("$.details.orderQuantity").value("40434"));
  }

  @Test
  void ftConfirmation_cancellation_passesTypeAndAccount() throws Exception {
    given(
            ftConfirmationVerificationService.verify(
                new FtConfirmation(
                    TUK75,
                    "IE000F60HVH9",
                    LocalDate.parse("2026-06-08"),
                    new BigDecimal("40434"),
                    new BigDecimal("10.09"),
                    FtConfirmationType.CANCELLATION,
                    "FT-ACC")))
        .willReturn(
            new FtConfirmationResult(
                FtVerificationStatus.CANCELLED,
                FtVerificationStatus.CANCELLED,
                Map.of("cancellationSignature", "sig")));

    mockMvc
        .perform(
            post("/admin/transaction-registry/ft-confirmation")
                .with(csrf())
                .header("X-Admin-Token", "valid-token")
                .contentType("application/json")
                .content(
                    """
                    {
                      "fund": "TUK75",
                      "isin": "IE000F60HVH9",
                      "tradeDate": "2026-06-08",
                      "quantity": 40434,
                      "grossPrice": 10.09,
                      "type": "CANCELLATION",
                      "account": "FT-ACC"
                    }
                    """))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.quantityStatus").value("CANCELLED"))
        .andExpect(jsonPath("$.priceStatus").value("CANCELLED"));
  }

  @Test
  void ftConfirmation_suppressed_passesSuppressedFlag() throws Exception {
    given(
            ftConfirmationVerificationService.verify(
                new FtConfirmation(
                    TUK75,
                    "IE000F60HVH9",
                    LocalDate.parse("2026-06-08"),
                    new BigDecimal("40434"),
                    new BigDecimal("10.09"),
                    FtConfirmationType.NORMAL,
                    null,
                    true)))
        .willReturn(
            new FtConfirmationResult(
                FtVerificationStatus.IGNORED,
                FtVerificationStatus.IGNORED,
                Map.of("ignoreReason", "manually suppressed false positive")));

    mockMvc
        .perform(
            post("/admin/transaction-registry/ft-confirmation")
                .with(csrf())
                .header("X-Admin-Token", "valid-token")
                .contentType("application/json")
                .content(
                    """
                    {
                      "fund": "TUK75",
                      "isin": "IE000F60HVH9",
                      "tradeDate": "2026-06-08",
                      "quantity": 40434,
                      "grossPrice": 10.09,
                      "suppressed": true
                    }
                    """))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.quantityStatus").value("IGNORED"))
        .andExpect(jsonPath("$.priceStatus").value("IGNORED"));
  }

  @Test
  void ftConfirmation_orderNotFound_returnsOrphanResult() throws Exception {
    given(ftConfirmationVerificationService.verify(any()))
        .willReturn(
            new FtConfirmationResult(
                FtVerificationStatus.ORPHAN,
                FtVerificationStatus.ORPHAN,
                Map.of("orphanReason", "no matching order in registry")));

    mockMvc
        .perform(
            post("/admin/transaction-registry/ft-confirmation")
                .with(csrf())
                .header("X-Admin-Token", "valid-token")
                .contentType("application/json")
                .content(FT_CONFIRMATION_JSON))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.quantityStatus").value("ORPHAN"))
        .andExpect(jsonPath("$.priceStatus").value("ORPHAN"));
  }

  @Test
  void ftConfirmations_batch_returnsResultPerRow() throws Exception {
    given(ftConfirmationVerificationService.verifyAll(any(), eq("shared-admin-token")))
        .willReturn(
            List.of(
                FtConfirmationBatchResult.verified(
                    0,
                    "IE000F60HVH9",
                    new FtConfirmationResult(
                        FtVerificationStatus.OK, FtVerificationStatus.OK, Map.of())),
                FtConfirmationBatchResult.failed(1, "BAD", "boom")));

    mockMvc
        .perform(
            post("/admin/transaction-registry/ft-confirmations")
                .with(csrf())
                .header("X-Admin-Token", "valid-token")
                .contentType("application/json")
                .content("[" + FT_CONFIRMATION_JSON + "]"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$[0].index").value(0))
        .andExpect(jsonPath("$[0].isin").value("IE000F60HVH9"))
        .andExpect(jsonPath("$[0].result.quantityStatus").value("OK"))
        .andExpect(jsonPath("$[1].error").value("boom"));
  }

  @Test
  void ftConfirmations_passesAdminActorHeader() throws Exception {
    given(ftConfirmationVerificationService.verifyAll(any(), eq("alice"))).willReturn(List.of());

    mockMvc
        .perform(
            post("/admin/transaction-registry/ft-confirmations")
                .with(csrf())
                .header("X-Admin-Token", "alice-token")
                .contentType("application/json")
                .content("[]"))
        .andExpect(status().isOk());
  }

  @Test
  void ftConfirmations_withInvalidToken_returnsUnauthorized() throws Exception {
    mockMvc
        .perform(
            post("/admin/transaction-registry/ft-confirmations")
                .with(csrf())
                .header("X-Admin-Token", "wrong-token")
                .contentType("application/json")
                .content("[" + FT_CONFIRMATION_JSON + "]"))
        .andExpect(status().isUnauthorized());

    verifyNoInteractions(ftConfirmationVerificationService);
  }

  @Test
  void ftConfirmation_withInvalidToken_returnsUnauthorized() throws Exception {
    mockMvc
        .perform(
            post("/admin/transaction-registry/ft-confirmation")
                .with(csrf())
                .header("X-Admin-Token", "wrong-token")
                .contentType("application/json")
                .content(FT_CONFIRMATION_JSON))
        .andExpect(status().isUnauthorized());

    verifyNoInteractions(ftConfirmationVerificationService);
  }

  @Test
  void importHistory_textBody_returnsSummary() throws Exception {
    String csv = "order_id,fund_isin\nGAS-1,EE3600109435\n";
    given(historicalRegistryImportService.importCsv(csv))
        .willReturn(
            new HistoricalImportResult(
                1, 1, 1, 1, 0, List.of(), Map.of(TUK75, new BigDecimal("25025.00"))));

    mockMvc
        .perform(
            post("/admin/transaction-registry/import-history")
                .with(csrf())
                .header("X-Admin-Token", "valid-token")
                .contentType("text/plain")
                .content(csv))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.rowCount").value(1))
        .andExpect(jsonPath("$.ordersCreated").value(1))
        .andExpect(jsonPath("$.executionsCreated").value(1))
        .andExpect(jsonPath("$.settlementsCreated").value(1))
        .andExpect(jsonPath("$.skippedExisting").value(0))
        .andExpect(jsonPath("$.errors").isEmpty())
        .andExpect(jsonPath("$.totalAmountByFund.TUK75").value(25025.00));
  }

  @Test
  void importHistory_multipartFile_returnsSummary() throws Exception {
    String csv = "order_id,fund_isin\nGAS-1,EE3600109435\n";
    given(historicalRegistryImportService.importCsv(csv))
        .willReturn(new HistoricalImportResult(1, 0, 0, 0, 1, List.of(), Map.of()));

    mockMvc
        .perform(
            multipart("/admin/transaction-registry/import-history")
                .file(new MockMultipartFile("file", "registry.csv", "text/csv", csv.getBytes()))
                .with(csrf())
                .header("X-Admin-Token", "valid-token"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.rowCount").value(1))
        .andExpect(jsonPath("$.skippedExisting").value(1));
  }

  @Test
  void importHistory_rowErrors_returnedInSummary() throws Exception {
    given(historicalRegistryImportService.importCsv(any()))
        .willReturn(
            new HistoricalImportResult(
                2,
                0,
                0,
                0,
                0,
                List.of(new HistoricalImportResult.RowError(3, "Unknown fund: fundIsin=XX")),
                Map.of()));

    mockMvc
        .perform(
            post("/admin/transaction-registry/import-history")
                .with(csrf())
                .header("X-Admin-Token", "valid-token")
                .contentType("text/plain")
                .content("order_id,fund_isin\nGAS-1,XX\n"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.errors[0].rowNumber").value(3))
        .andExpect(jsonPath("$.errors[0].reason").value("Unknown fund: fundIsin=XX"));
  }

  @Test
  void importHistory_missingHeaders_returnsBadRequestWithRequiredHeaders() throws Exception {
    given(historicalRegistryImportService.importCsv(any()))
        .willThrow(
            new HistoricalImportFormatException(
                List.of("order_id"), List.of("order_id", "fund_isin")));

    mockMvc
        .perform(
            post("/admin/transaction-registry/import-history")
                .with(csrf())
                .header("X-Admin-Token", "valid-token")
                .contentType("text/plain")
                .content("not,a,registry,csv"))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.missingHeaders[0]").value("order_id"))
        .andExpect(jsonPath("$.requiredHeaders[0]").value("order_id"))
        .andExpect(jsonPath("$.requiredHeaders[1]").value("fund_isin"));
  }

  @Test
  void importHistory_withInvalidToken_returnsUnauthorized() throws Exception {
    mockMvc
        .perform(
            post("/admin/transaction-registry/import-history")
                .with(csrf())
                .header("X-Admin-Token", "wrong-token")
                .contentType("text/plain")
                .content("order_id,fund_isin\n"))
        .andExpect(status().isUnauthorized());

    verifyNoInteractions(historicalRegistryImportService);
  }

  @Test
  void importReport_textBody_returnsIngestionResult() throws Exception {
    String csv = "Tehingu liik;Summa\nSUB;100,00\n";
    given(episReportIngestionService.ingestReport(ReportType.R45, csv, "alice"))
        .willReturn(
            new EpisReportIngestionResult(
                7L,
                107L,
                ReportType.R45,
                LocalDate.parse("2026-06-11"),
                new DataDate(LocalDate.parse("2026-06-11")),
                Map.of(TUK75, Map.of("netEur", new BigDecimal("-80000.00")))));

    mockMvc
        .perform(
            post("/admin/transaction-registry/import-report")
                .queryParam("type", "R45")
                .with(csrf())
                .header("X-Admin-Token", "alice-token")
                .contentType("text/plain")
                .content(csv))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.reportId").value(7))
        .andExpect(jsonPath("$.uploadId").value(107))
        .andExpect(jsonPath("$.reportType").value("R45"))
        .andExpect(jsonPath("$.reportDate").value("2026-06-11"))
        .andExpect(jsonPath("$.period.kind").value("DATA_DATE"))
        .andExpect(jsonPath("$.period.dataDate").value("2026-06-11"))
        .andExpect(jsonPath("$.fundSummaries.TUK75.netEur").value(-80000.00));
  }

  @Test
  void importReport_multipartFile_returnsIngestionResultNamingTheR17sDataDateAndCycle()
      throws Exception {
    String csv = "Väärtpaber;Osakuid\n";
    given(episReportIngestionService.ingestReport(ReportType.R17_PEVA, csv, "alice"))
        .willReturn(
            new EpisReportIngestionResult(
                8L,
                108L,
                ReportType.R17_PEVA,
                LocalDate.parse("2026-06-11"),
                new DataDateInCycle(
                    LocalDate.parse("2026-04-01"),
                    new PevaRavaCycle(
                        LocalDate.parse("2026-03-31"), LocalDate.parse("2026-05-01"))),
                Map.of(TUK00, Map.of("pikUnits", new BigDecimal("1234.567890")))));

    mockMvc
        .perform(
            multipart("/admin/transaction-registry/import-report")
                .file(new MockMultipartFile("file", "r17.csv", "text/csv", csv.getBytes(UTF_8)))
                .queryParam("type", "R17_PEVA")
                .with(csrf())
                .header("X-Admin-Token", "alice-token"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.reportId").value(8))
        .andExpect(jsonPath("$.uploadId").value(108))
        .andExpect(jsonPath("$.period.kind").value("DATA_DATE_IN_PEVA_RAVA_CYCLE"))
        .andExpect(jsonPath("$.period.dataDate").value("2026-04-01"))
        .andExpect(jsonPath("$.period.cycle.lockDate").value("2026-03-31"))
        .andExpect(jsonPath("$.period.cycle.execDate").value("2026-05-01"))
        .andExpect(jsonPath("$.fundSummaries.TUK00.pikUnits").value(1234.567890));
  }

  @Test
  void importReport_windowsBalticFile_reachesTheServiceWithItsEstonianLetters() throws Exception {
    String csv = "Väärtpaber;Osakud\n";
    given(episReportIngestionService.ingestReport(ReportType.R21_RAVA, csv, "shared-admin-token"))
        .willReturn(
            new EpisReportIngestionResult(
                9L,
                109L,
                ReportType.R21_RAVA,
                LocalDate.parse("2026-06-11"),
                APRIL_CYCLE,
                Map.of()));

    mockMvc
        .perform(
            multipart("/admin/transaction-registry/import-report")
                .file(
                    new MockMultipartFile(
                        "file",
                        "r21.csv",
                        "text/csv",
                        csv.getBytes(Charset.forName("windows-1257"))))
                .queryParam("type", "R21_RAVA")
                .with(csrf())
                .header("X-Admin-Token", "valid-token"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.reportId").value(9))
        .andExpect(jsonPath("$.period.kind").value("PEVA_RAVA_CYCLE"))
        .andExpect(jsonPath("$.period.cycle.lockDate").value("2026-03-31"))
        .andExpect(jsonPath("$.period.cycle.execDate").value("2026-05-01"));
  }

  @Test
  void importReport_textBodyWithAByteOrderMark_reachesTheServiceWithoutIt() throws Exception {
    String csv = "Tehingu liik;Täitmise kuupäev\nSUB;15.06.2026\n";
    given(episReportIngestionService.ingestReport(ReportType.R45, csv, "shared-admin-token"))
        .willReturn(
            new EpisReportIngestionResult(
                10L, 110L, ReportType.R45, LocalDate.parse("2026-06-11"), JUNE_11, Map.of()));

    mockMvc
        .perform(
            post("/admin/transaction-registry/import-report")
                .queryParam("type", "R45")
                .with(csrf())
                .header("X-Admin-Token", "valid-token")
                .contentType("text/plain")
                .content(("\uFEFF" + csv).getBytes(UTF_8)))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.reportId").value(10));
  }

  @Test
  void importReport_fileInItsDeclaredCharset_reachesTheServiceInThatCharset() throws Exception {
    String csv = "Väärtpaber;Osakud\n";
    given(episReportIngestionService.ingestReport(ReportType.R21_RAVA, csv, "shared-admin-token"))
        .willReturn(
            new EpisReportIngestionResult(
                12L,
                112L,
                ReportType.R21_RAVA,
                LocalDate.parse("2026-06-11"),
                APRIL_CYCLE,
                Map.of()));

    mockMvc
        .perform(
            multipart("/admin/transaction-registry/import-report")
                .file(
                    new MockMultipartFile(
                        "file",
                        "r21.csv",
                        "text/csv;charset=UTF-16",
                        csv.getBytes(Charset.forName("UTF-16"))))
                .queryParam("type", "R21_RAVA")
                .with(csrf())
                .header("X-Admin-Token", "valid-token"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.reportId").value(12));
  }

  @Test
  void importReport_textBodyInItsDeclaredCharset_reachesTheServiceInThatCharset() throws Exception {
    String csv = "Väärtpaber;Osakud\n";
    given(episReportIngestionService.ingestReport(ReportType.R21_RAVA, csv, "shared-admin-token"))
        .willReturn(
            new EpisReportIngestionResult(
                11L,
                111L,
                ReportType.R21_RAVA,
                LocalDate.parse("2026-06-11"),
                APRIL_CYCLE,
                Map.of()));

    mockMvc
        .perform(
            post("/admin/transaction-registry/import-report")
                .queryParam("type", "R21_RAVA")
                .with(csrf())
                .header("X-Admin-Token", "valid-token")
                .contentType("text/plain;charset=UTF-16")
                .content(csv.getBytes(Charset.forName("UTF-16"))))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.reportId").value(11));
  }

  @Test
  void importReport_unknownType_returnsBadRequest() throws Exception {
    mockMvc
        .perform(
            post("/admin/transaction-registry/import-report")
                .queryParam("type", "R99")
                .with(csrf())
                .header("X-Admin-Token", "valid-token")
                .contentType("text/plain")
                .content("csv"))
        .andExpect(status().isBadRequest());

    verifyNoInteractions(episReportIngestionService);
  }

  @Test
  void importReport_rejectedByService_returnsBadRequestWithMessage() throws Exception {
    given(episReportIngestionService.ingestReport(any(), any(), any()))
        .willThrow(
            new IllegalArgumentException("Unsupported EPIS report type: reportType=POSITIONS"));

    mockMvc
        .perform(
            post("/admin/transaction-registry/import-report")
                .queryParam("type", "POSITIONS")
                .with(csrf())
                .header("X-Admin-Token", "valid-token")
                .contentType("text/plain")
                .content("csv"))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.error").exists());
  }

  @Test
  void importReport_anR16_namesThePaymentMonthItWasLoadedUnder() throws Exception {
    String csv = "Kuu: 2026 07\n";
    given(
            episReportIngestionService.ingestReport(
                ReportType.R16_FORECASTED_PAYMENTS, csv, "shared-admin-token"))
        .willReturn(
            new EpisReportIngestionResult(
                13L,
                113L,
                ReportType.R16_FORECASTED_PAYMENTS,
                LocalDate.parse("2026-06-11"),
                new PaymentMonth(YearMonth.of(2026, 7)),
                Map.of()));

    mockMvc
        .perform(
            post("/admin/transaction-registry/import-report")
                .queryParam("type", "R16_FORECASTED_PAYMENTS")
                .with(csrf())
                .header("X-Admin-Token", "valid-token")
                .contentType("text/plain")
                .content(csv))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.period.kind").value("PAYMENT_MONTH"))
        .andExpect(jsonPath("$.period.paymentMonth").value("2026-07"));
  }

  @Test
  void importReport_anEmptyTextBody_isRefusedAsAnEmptyFile() throws Exception {
    mockMvc
        .perform(
            post("/admin/transaction-registry/import-report")
                .queryParam("type", "R45")
                .with(csrf())
                .header("X-Admin-Token", "valid-token")
                .contentType("text/plain")
                .content(new byte[0]))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.error").value("EPIS report file is empty: type=R45"));

    verifyNoInteractions(episReportIngestionService);
  }

  @Test
  void importReport_anEmptyMultipartFile_isRefusedAsAnEmptyFile() throws Exception {
    mockMvc
        .perform(
            multipart("/admin/transaction-registry/import-report")
                .file(new MockMultipartFile("file", "r16.csv", "text/csv", new byte[0]))
                .queryParam("type", "R16_FORECASTED_PAYMENTS")
                .with(csrf())
                .header("X-Admin-Token", "valid-token"))
        .andExpect(status().isBadRequest())
        .andExpect(
            jsonPath("$.error").value("EPIS report file is empty: type=R16_FORECASTED_PAYMENTS"));

    verifyNoInteractions(episReportIngestionService);
  }

  @Test
  void importReport_refusedForTheServersCurrentState_returnsConflictWithTheReason()
      throws Exception {
    given(episReportIngestionService.ingestReport(ReportType.R21_RAVA, "csv", "shared-admin-token"))
        .willThrow(
            new EpisReportRefusedException("No active PEVA/RAVA cycle found: today=2026-06-11"));

    mockMvc
        .perform(
            post("/admin/transaction-registry/import-report")
                .queryParam("type", "R21_RAVA")
                .with(csrf())
                .header("X-Admin-Token", "valid-token")
                .contentType("text/plain")
                .content("csv"))
        .andExpect(status().isConflict())
        .andExpect(jsonPath("$.error").value("No active PEVA/RAVA cycle found: today=2026-06-11"));
  }

  @Test
  void importReport_withInvalidToken_returnsUnauthorized() throws Exception {
    mockMvc
        .perform(
            post("/admin/transaction-registry/import-report")
                .queryParam("type", "R45")
                .with(csrf())
                .header("X-Admin-Token", "wrong-token")
                .contentType("text/plain")
                .content("csv"))
        .andExpect(status().isUnauthorized());

    verifyNoInteractions(episReportIngestionService);
  }

  @Test
  void pevaRavaStatus_returnsPhaseCycleTimelinesAndFlows() throws Exception {
    given(pevaRavaStatusService.status())
        .willReturn(
            new PevaRavaStatus(
                PevaRavaPhase.TUK00_ACTIVE,
                new PevaRavaCycle(LocalDate.parse("2026-03-31"), LocalDate.parse("2026-05-01")),
                new FundCycleTimeline(
                    LocalDate.parse("2026-04-22"), LocalDate.parse("2026-04-27"), false, false),
                new FundCycleTimeline(
                    LocalDate.parse("2026-04-14"), LocalDate.parse("2026-04-23"), true, false),
                Map.of(
                    TUK00,
                    new PevaRavaFlows(
                        new BigDecimal("100.00"),
                        new BigDecimal("-50.00"),
                        new BigDecimal("200.00"),
                        new BigDecimal("350.00"),
                        new BigDecimal("350.00"),
                        new BigDecimal("355000"),
                        new BigDecimal("360000"))),
                new PevaRavaLimitDates(
                    LocalDate.parse("2026-05-04"),
                    LocalDate.parse("2026-04-21"),
                    LocalDate.parse("2026-04-22"),
                    LocalDate.parse("2026-04-30"),
                    LocalDate.parse("2026-05-05"),
                    LocalDate.parse("2026-04-15")),
                new PevaRavaReportUploads(LocalDate.parse("2026-04-16"), null),
                Map.of(
                    TUK00,
                    new PevaRavaPaymentLimit(
                        new BigDecimal("150.00"),
                        new BigDecimal("200.00"),
                        new BigDecimal("355000")))));

    mockMvc
        .perform(
            get("/admin/transaction-registry/peva-rava/status")
                .header("X-Admin-Token", "valid-token"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.phase").value("TUK00_ACTIVE"))
        .andExpect(jsonPath("$.cycle.lockDate").value("2026-03-31"))
        .andExpect(jsonPath("$.cycle.execDate").value("2026-05-01"))
        .andExpect(jsonPath("$.tuk75.dActiveDate").value("2026-04-22"))
        .andExpect(jsonPath("$.tuk00.sellByDate").value("2026-04-23"))
        .andExpect(jsonPath("$.tuk00.dActive").value(true))
        .andExpect(jsonPath("$.flows.TUK00.liquidityRequired").value(350.00))
        .andExpect(jsonPath("$.limitDates.noticeDay").value("2026-04-22"))
        .andExpect(jsonPath("$.limitDates.deadline").value("2026-04-30"))
        .andExpect(jsonPath("$.uploads.r17UploadedOn").value("2026-04-16"))
        .andExpect(jsonPath("$.uploads.r21UploadedOn").doesNotExist())
        .andExpect(jsonPath("$.paymentLimits.TUK00.executionDayOutflow").value(150.00))
        .andExpect(jsonPath("$.paymentLimits.TUK00.limit").value(355000));
  }

  @Test
  void pevaRavaStatus_answersThePersonTheDashboardStated() throws Exception {
    given(pevaRavaStatusService.status())
        .willReturn(
            new PevaRavaStatus(
                PevaRavaPhase.IGNORE, null, null, null, Map.of(), null, null, Map.of()));

    mockMvc
        .perform(
            get("/admin/transaction-registry/peva-rava/status")
                .requestAttr(
                    StatedOperator.ATTRIBUTE,
                    new StatedOperator("operator@tuleva.ee", "Test Operator", "statement-1")))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.phase").value("IGNORE"));
  }

  @Test
  void pevaRavaStatus_withNeitherATokenNorAStatedOperator_isUnauthorized() throws Exception {
    mockMvc
        .perform(get("/admin/transaction-registry/peva-rava/status"))
        .andExpect(status().isUnauthorized());

    verifyNoInteractions(pevaRavaStatusService);
  }

  @Test
  void pevaRavaStatus_withInvalidToken_returnsUnauthorized() throws Exception {
    mockMvc
        .perform(
            get("/admin/transaction-registry/peva-rava/status")
                .header("X-Admin-Token", "wrong-token"))
        .andExpect(status().isUnauthorized());

    verifyNoInteractions(pevaRavaStatusService);
  }

  @Test
  void pevaRavaCalculate_returnsRecalculatedFlows() throws Exception {
    given(pevaRavaStatusService.recalculate())
        .willReturn(
            Map.of(
                TUK75,
                new PevaRavaFlows(
                    new BigDecimal("10.00"),
                    new BigDecimal("5.00"),
                    new BigDecimal("20.00"),
                    new BigDecimal("25.00"),
                    new BigDecimal("25.00"),
                    new BigDecimal("30000"),
                    new BigDecimal("30000"))));

    mockMvc
        .perform(
            post("/admin/transaction-registry/peva-rava/calculate")
                .with(csrf())
                .header("X-Admin-Token", "valid-token"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.TUK75.pikEur").value(10.00))
        .andExpect(jsonPath("$.TUK75.paymentLimit").value(30000));
  }

  @Test
  void r45Latest_returnsLatestPerFundFlows() throws Exception {
    given(r45ReportService.getLatestFlows())
        .willReturn(
            Map.of(
                TUK75,
                new R45Result(
                    new BigDecimal("150000.00"),
                    new BigDecimal("230000.00"),
                    new BigDecimal("-80000.00"))));

    mockMvc
        .perform(
            get("/admin/transaction-registry/r45/latest").header("X-Admin-Token", "valid-token"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.TUK75.inflowEur").value(150000.00))
        .andExpect(jsonPath("$.TUK75.outflowEur").value(230000.00))
        .andExpect(jsonPath("$.TUK75.netEur").value(-80000.00));
  }

  @Test
  void r16Status_returnsPerFundStatuses() throws Exception {
    given(r16StatusService.status())
        .willReturn(
            List.of(
                new R16FundStatus(
                    TUK75,
                    R16Phase.ACTIVE,
                    new BigDecimal("1000"),
                    new BigDecimal("500"),
                    new BigDecimal("1200.00"),
                    LocalDate.parse("2026-06-01"),
                    LocalDate.parse("2026-06-15"),
                    LocalDate.parse("2026-06-08"),
                    false),
                new R16FundStatus(
                    TulevaFund.TUV100, R16Phase.IGNORE, null, null, null, null, null, null, true)));

    mockMvc
        .perform(
            get("/admin/transaction-registry/r16/status").header("X-Admin-Token", "valid-token"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$[0].fund").value("TUK75"))
        .andExpect(jsonPath("$[0].phase").value("ACTIVE"))
        .andExpect(jsonPath("$[0].totalOutflowEur").value(1200.00))
        .andExpect(jsonPath("$[0].paymentDeadline").value("2026-06-15"))
        .andExpect(jsonPath("$[0].sellByDate").value("2026-06-08"))
        .andExpect(jsonPath("$[0].suppressedByR45").value(false))
        .andExpect(jsonPath("$[1].fund").value("TUV100"))
        .andExpect(jsonPath("$[1].phase").value("IGNORE"))
        .andExpect(jsonPath("$[1].suppressedByR45").value(true));
  }

  @Test
  void settlementWarnings_returnsActiveWarnings() throws Exception {
    given(settlementTimingWarningService.activeWarnings())
        .willReturn(
            List.of(
                new SettlementTimingWarning(
                    SettlementTimingWarning.Type.PEVA_DEADLINE_MISS,
                    TUK00,
                    LocalDate.parse("2026-05-04"),
                    LocalDate.parse("2026-05-01"),
                    "FUND sell placed today settles after PEVA/RAVA execution: fund=TUK00,"
                        + " sellSettlementDate=2026-05-04, execDate=2026-05-01")));

    mockMvc
        .perform(get("/admin/dashboard/settlement-warnings").header("X-Admin-Token", "valid-token"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$[0].type").value("PEVA_DEADLINE_MISS"))
        .andExpect(jsonPath("$[0].fund").value("TUK00"))
        .andExpect(jsonPath("$[0].sellSettlementDate").value("2026-05-04"))
        .andExpect(jsonPath("$[0].deadlineDate").value("2026-05-01"));
  }

  @Test
  void settlementWarnings_withInvalidToken_returnsUnauthorized() throws Exception {
    mockMvc
        .perform(get("/admin/dashboard/settlement-warnings").header("X-Admin-Token", "wrong-token"))
        .andExpect(status().isUnauthorized());

    verifyNoInteractions(settlementTimingWarningService);
  }

  @Test
  void ftConfirmation_withMissingField_returnsBadRequest() throws Exception {
    mockMvc
        .perform(
            post("/admin/transaction-registry/ft-confirmation")
                .with(csrf())
                .header("X-Admin-Token", "valid-token")
                .contentType("application/json")
                .content(
                    """
                    {
                      "fund": "TUK75",
                      "isin": "IE000F60HVH9",
                      "tradeDate": "2026-06-08"
                    }
                    """))
        .andExpect(status().isBadRequest());

    verifyNoInteractions(ftConfirmationVerificationService);
  }

  @TestConfiguration
  static class ReconciliationLockConfiguration {

    @Bean
    ReconciliationLockStandIn reconciliationLockStandIn() {
      return new ReconciliationLockStandIn();
    }
  }

  static class ReconciliationLockStandIn {

    private boolean held;

    @EventListener(RunSebPendingTransactionReconciliationRequested.class)
    void onMatchingRequested() {
      if (held) {
        throw new SebReconciliationAlreadyRunningException(
            "SebPendingTransactionReconciliationJob");
      }
    }
  }

  @Test
  void importReport_textBody_recordsThePersonTheDashboardStatedAsTheUploader() throws Exception {
    String csv = "Tehingu liik;Täitmise kuupäev\nSUB;15.06.2026\n";
    given(episReportIngestionService.ingestReport(ReportType.R45, csv, "operator@tuleva.ee"))
        .willReturn(
            new EpisReportIngestionResult(
                11L, 111L, ReportType.R45, LocalDate.parse("2026-06-11"), JUNE_11, Map.of()));

    mockMvc
        .perform(
            post("/admin/transaction-registry/import-report")
                .queryParam("type", "R45")
                .with(csrf())
                .requestAttr(
                    StatedOperator.ATTRIBUTE,
                    new StatedOperator("operator@tuleva.ee", "Test Operator", "statement-1"))
                .contentType("text/plain;charset=UTF-8")
                .content(csv.getBytes(UTF_8)))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.reportId").value(11));
  }

  @Test
  void importReport_textBodyWithNeitherATokenNorAStatedOperator_isUnauthorized() throws Exception {
    mockMvc
        .perform(
            post("/admin/transaction-registry/import-report")
                .queryParam("type", "R45")
                .with(csrf())
                .contentType("text/plain")
                .content("Tehingu liik\n"))
        .andExpect(status().isUnauthorized());

    verifyNoInteractions(episReportIngestionService);
  }
}
