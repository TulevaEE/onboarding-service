package ee.tuleva.onboarding.investment.transaction.ingest;

import static ee.tuleva.onboarding.comparisons.fundvalue.ValidationStatus.OK;
import static ee.tuleva.onboarding.investment.report.ReportProvider.SEB;
import static ee.tuleva.onboarding.investment.report.ReportType.PENDING_TRANSACTIONS;
import static ee.tuleva.onboarding.investment.transaction.InstrumentType.FUND;
import static ee.tuleva.onboarding.investment.transaction.TransactionType.BUY;
import static ee.tuleva.onboarding.investment.transaction.ingest.SebFundConfirmationAuditRecorder.ALERTED;
import static ee.tuleva.onboarding.investment.transaction.ingest.SebFundConfirmationAuditRecorder.MISNAMED_ALERTED;
import static ee.tuleva.onboarding.investment.transaction.ingest.SebFundConfirmationAuditRecorder.MISSING_ALERTED;
import static ee.tuleva.onboarding.investment.transaction.ingest.SebFundConfirmationAuditRecorder.VERIFIED;
import static ee.tuleva.onboarding.investment.transaction.ingest.SebFundConfirmationPdfs.buyFields;
import static ee.tuleva.onboarding.investment.transaction.ingest.SebFundConfirmationPdfs.confirmation;
import static ee.tuleva.onboarding.investment.transaction.ingest.SebFundConfirmationPdfs.liberationSansTable;
import static ee.tuleva.onboarding.notification.OperationsNotificationService.Channel.INVESTMENT;
import static ee.tuleva.onboarding.tulevafund.TulevaFund.TUK75;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.then;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;

import ee.tuleva.onboarding.comparisons.fundvalue.PositionPriceResolver;
import ee.tuleva.onboarding.comparisons.fundvalue.ResolvedPrice;
import ee.tuleva.onboarding.instrument.InstrumentReferenceService;
import ee.tuleva.onboarding.investment.MarketDataStackConfiguration;
import ee.tuleva.onboarding.investment.calendar.Target2Calendar;
import ee.tuleva.onboarding.investment.config.InvestmentParameterRepository;
import ee.tuleva.onboarding.investment.report.InvestmentReport;
import ee.tuleva.onboarding.investment.report.InvestmentReportRepository;
import ee.tuleva.onboarding.investment.report.InvestmentReportService;
import ee.tuleva.onboarding.investment.transaction.OrderVenue;
import ee.tuleva.onboarding.investment.transaction.TransactionAuditEventRepository;
import ee.tuleva.onboarding.investment.transaction.TransactionBatch;
import ee.tuleva.onboarding.investment.transaction.TransactionBatchRepository;
import ee.tuleva.onboarding.investment.transaction.TransactionExecution;
import ee.tuleva.onboarding.investment.transaction.TransactionExecutionRepository;
import ee.tuleva.onboarding.investment.transaction.TransactionOrder;
import ee.tuleva.onboarding.investment.transaction.TransactionOrderRepository;
import ee.tuleva.onboarding.notification.OperationsNotificationService;
import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.boot.jpa.test.autoconfigure.TestEntityManager;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.TestPropertySource;
import software.amazon.awssdk.core.ResponseBytes;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.GetObjectRequest;
import software.amazon.awssdk.services.s3.model.GetObjectResponse;
import software.amazon.awssdk.services.s3.model.ListObjectsV2Request;
import software.amazon.awssdk.services.s3.model.ListObjectsV2Response;
import software.amazon.awssdk.services.s3.model.S3Object;

@DataJpaTest
@TestPropertySource(properties = "investment.kid.digest.enabled=true")
@Import(MarketDataStackConfiguration.class)
class SebFundConfirmationImportJobIT {

  private static final String ISIN = "IE00BKPTWY98";
  private static final String NAV_STORAGE_KEY = ISIN + ".BLACKROCK";
  private static final String NAV_TOLERANCE = "SEB_FUND_CONFIRMATION_NAV_TOLERANCE";
  private static final String ISIN_WITH_ITS_OWN_TOLERANCE = "ZZ0000000001";
  private static final Instant NOW = Instant.parse("2026-01-08T10:00:00Z");
  private static final Instant LISTED_AT = NOW.minusSeconds(3600);
  private static final String FIRST_UPLOAD = "seb-confirmations/DLA0000001-001.pdf";
  private static final SebFundConfirmationProperties PROPERTIES =
      new SebFundConfirmationProperties(2, 2, LocalDate.of(2026, 1, 5));

  @Autowired private InvestmentReportService reportService;
  @Autowired private InvestmentReportRepository reportRepository;
  @Autowired private SebPendingTransactionExtractor extractor;
  @Autowired private PositionPriceResolver priceResolver;
  @Autowired private InstrumentReferenceService instrumentReferenceService;
  @Autowired private SebClientNameToFundResolver fundResolver;
  @Autowired private Target2Calendar calendar;
  @Autowired private TransactionAuditEventRepository auditEventRepository;
  @Autowired private JdbcClient jdbcClient;
  @Autowired private TransactionExecutionRepository executionRepository;
  @Autowired private TransactionOrderRepository orderRepository;
  @Autowired private TransactionBatchRepository batchRepository;
  @Autowired private InvestmentParameterRepository parameterRepository;
  @Autowired private TestEntityManager entityManager;

  private final S3Client s3Client = mock(S3Client.class);
  private final OperationsNotificationService notificationService =
      mock(OperationsNotificationService.class);

  private SebFundConfirmationImportJob job;

  @BeforeEach
  void setUp() {
    job = jobWith(PROPERTIES);

    jdbcClient
        .sql("DELETE FROM investment_parameter WHERE parameter_name = :name")
        .param("name", NAV_TOLERANCE)
        .update();
    jdbcClient
        .sql(
            """
            INSERT INTO investment_parameter (parameter_name, fund_code, effective_date, numeric_value)
            VALUES (:name, NULL, :effectiveDate, :value)
            """)
        .param("name", NAV_TOLERANCE)
        .param("effectiveDate", LocalDate.of(2026, 1, 1))
        .param("value", new BigDecimal("0.004"))
        .update();
    jdbcClient
        .sql("DELETE FROM index_values WHERE key = :key")
        .param("key", NAV_STORAGE_KEY)
        .update();
    s3Holds("seb-confirmations/DLA0000001-001.pdf", confirmation(fieldsForFirstTrade()));
  }

  @Test
  void run_alertsOnAPriceFarFromTheNavAndOnAFundTradeWithoutAConfirmation() {
    seedTwoTradesAndANavBelowTheConfirmedPrice();

    job.run();

    then(notificationService)
        .should()
        .sendMessage(
            """
            SEB fonditehingute kinnitused

            TUK75 IE00BKPTWY98 ost 06.01.2026: hind 12.4 erineb fondi NAV-ist 12.3 +0.81%
            Tehing DLA0000001, SEB sai korralduse 05.01.2026 11:48
            Kontrolli hinda SEB-lt ja fondivalitseja lehelt

            TUK75 IE00BKPTWY98 ost 05.01.2026: SEB tehingukinnitust pole 2 tööpäeva järel
            Tehing DLA0000002 on SEB ootel tehingute raportis, kogus 1000
            Kontrolli funds@ postkasti ja küsi kinnitust SEB-lt""",
            INVESTMENT);
    assertThat(auditEventRepository.findByEventTypeAndDedupKey(VERIFIED, "DLA0000001"))
        .singleElement()
        .satisfies(
            event ->
                assertThat(event.getPayload())
                    .containsEntry("pricingDate", "2026-01-06")
                    .containsEntry("orderReceivedAt", "2026-01-05T09:48:17Z")
                    .containsEntry("nav", "12.30000")
                    .containsEntry("deviationPercent", "0.8130"));
  }

  @Test
  void run_judgesAPriceByItsUnderlyingFundsOwnToleranceWhenOneIsSet() {
    insertToleranceFor(ISIN_WITH_ITS_OWN_TOLERANCE, "0.009");

    jobConfirmingATradeInTheFundWithItsOwnTolerance().run();

    then(notificationService).shouldHaveNoInteractions();
  }

  @Test
  void run_judgesTheSamePriceByTheDefaultToleranceUntilTheUnderlyingFundHasItsOwn() {
    jobConfirmingATradeInTheFundWithItsOwnTolerance().run();

    then(notificationService)
        .should()
        .sendMessage(
            """
            SEB fonditehingute kinnitused

            TUK75 ZZ0000000001 ost 06.01.2026: hind 12.4 erineb fondi NAV-ist 12.3 +0.81%
            Tehing DLA0000001, SEB sai korralduse 05.01.2026 11:48
            Kontrolli hinda SEB-lt ja fondivalitseja lehelt""",
            INVESTMENT);
  }

  @Test
  void run_judgesAPriceByTheDefaultToleranceWhenOnlyAnotherUnderlyingFundHasItsOwn() {
    insertToleranceFor(ISIN_WITH_ITS_OWN_TOLERANCE, "0.009");
    seedTwoTradesAndANavBelowTheConfirmedPrice();

    job.run();

    then(notificationService)
        .should()
        .sendMessage(
            """
            SEB fonditehingute kinnitused

            TUK75 IE00BKPTWY98 ost 06.01.2026: hind 12.4 erineb fondi NAV-ist 12.3 +0.81%
            Tehing DLA0000001, SEB sai korralduse 05.01.2026 11:48
            Kontrolli hinda SEB-lt ja fondivalitseja lehelt

            TUK75 IE00BKPTWY98 ost 05.01.2026: SEB tehingukinnitust pole 2 tööpäeva järel
            Tehing DLA0000002 on SEB ootel tehingute raportis, kogus 1000
            Kontrolli funds@ postkasti ja küsi kinnitust SEB-lt""",
            INVESTMENT);
  }

  @Test
  void run_doesNotRepeatAlertsItHasAlreadySent() {
    seedTwoTradesAndANavBelowTheConfirmedPrice();

    job.run();
    runAgainFromWhatTheDatabaseHolds();

    then(notificationService).should(times(1)).sendMessage(any(), any());
    assertThat(auditEventRepository.findByEventTypeAndDedupKey(VERIFIED, "DLA0000001")).hasSize(1);
    assertThat(auditEventRepository.findByEventTypeAndDedupKey(ALERTED, "DLA0000001")).hasSize(1);
    assertThat(auditEventRepository.findByEventTypeAndDedupKey(MISSING_ALERTED, "DLA0000002"))
        .hasSize(1);
  }

  @Test
  void run_doesNotRepeatAPriceAlertWhenTheReportRowArrivesLater() {
    insertNav(LocalDate.of(2026, 1, 6), "12.3000");

    job.run();
    saveReport(LocalDate.of(2026, 1, 7), List.of(pendingRow("DLA0000001", "12.40000000")));
    runAgainFromWhatTheDatabaseHolds();

    then(notificationService).should(times(1)).sendMessage(any(), any());
    assertThat(auditEventRepository.findByEventTypeAndDedupKey(VERIFIED, "DLA0000001"))
        .extracting(event -> event.getPayload().get("status"))
        .containsExactlyInAnyOrder(
            "[PENDING, FAR_FROM_NAV, ON_TIME]", "[MATCH, FAR_FROM_NAV, ON_TIME]");
    assertThat(auditEventRepository.findByEventTypeAndDedupKey(ALERTED, "DLA0000001"))
        .singleElement()
        .satisfies(
            event ->
                assertThat(event.getPayload()).containsEntry("findings", List.of("FAR_FROM_NAV")));
  }

  @Test
  void run_alertsAgainWhenACorrectedConfirmationBringsBackAFindingAnEarlierOneCleared() {
    insertNav(LocalDate.of(2026, 1, 6), "12.3000");

    job.run();
    s3Holds(
        "seb-confirmations/DLA0000001-002.pdf",
        confirmation(fieldsForFirstTradeAt("12.3", "12,300.00")));
    runAgainFromWhatTheDatabaseHolds();
    s3Holds(
        "seb-confirmations/DLA0000001-003.pdf",
        confirmation(fieldsForFirstTradeAt("12.5", "12,500.00")));
    runAgainFromWhatTheDatabaseHolds();

    then(notificationService).should(times(2)).sendMessage(any(), any());
    then(notificationService)
        .should()
        .sendMessage(
            """
            SEB fonditehingute kinnitused

            TUK75 IE00BKPTWY98 ost 06.01.2026: hind 12.5 erineb fondi NAV-ist 12.3 +1.63%
            Tehing DLA0000001, SEB sai korralduse 05.01.2026 11:48
            Kontrolli hinda SEB-lt ja fondivalitseja lehelt""",
            INVESTMENT);
  }

  @Test
  void run_doesNotRepeatAnAlertWhenSebResendsTheSameConfirmationWithMoreDecimals() {
    insertNav(LocalDate.of(2026, 1, 6), "12.3000");

    job.run();
    s3Holds(
        "seb-confirmations/DLA0000001-002.pdf",
        confirmation(fieldsForFirstTradeAt("12.4000", "12,400.0000")));
    runAgainFromWhatTheDatabaseHolds();

    then(notificationService).should(times(1)).sendMessage(any(), any());
  }

  @Test
  void run_recordsAChangedResultEvenWhenItsStatusStaysTheSame() {
    seedTwoTradesAndANavBelowTheConfirmedPrice();

    job.run();
    jdbcClient
        .sql("UPDATE index_values SET value = :value WHERE key = :key AND date = :date")
        .param("value", new BigDecimal("12.2000"))
        .param("key", NAV_STORAGE_KEY)
        .param("date", LocalDate.of(2026, 1, 6))
        .update();
    runAgainFromWhatTheDatabaseHolds();

    assertThat(auditEventRepository.findByEventTypeAndDedupKey(VERIFIED, "DLA0000001"))
        .extracting(event -> event.getPayload().get("nav"))
        .containsExactlyInAnyOrder("12.30000", "12.20000");
    assertThat(auditEventRepository.findByEventTypeAndDedupKey(ALERTED, "DLA0000001")).hasSize(1);
  }

  @Test
  void run_reportsAFundTradeWithoutAConfirmationEvenWhenNoPdfArrivesAtAll() {
    given(s3Client.listObjectsV2(any(ListObjectsV2Request.class)))
        .willReturn(ListObjectsV2Response.builder().isTruncated(false).build());
    saveReport(LocalDate.of(2026, 1, 7), List.of(pendingRow("DLA0000002", "12.30000000")));

    job.run();

    then(notificationService)
        .should()
        .sendMessage(
            """
            SEB fonditehingute kinnitused

            TUK75 IE00BKPTWY98 ost 05.01.2026: SEB tehingukinnitust pole 2 tööpäeva järel
            Tehing DLA0000002 on SEB ootel tehingute raportis, kogus 1000
            Kontrolli funds@ postkasti ja küsi kinnitust SEB-lt""",
            INVESTMENT);
  }

  @Test
  void run_countsAConfirmationForTheTradeItsPdfHoldsAndSaysWhenTheFileNameDisagrees() {
    s3Holds("seb-confirmations/DLA0000002-001.pdf", confirmation(fieldsForFirstTrade()));
    insertNav(LocalDate.of(2026, 1, 6), "12.4000");
    saveReport(
        LocalDate.of(2026, 1, 7),
        List.of(pendingRow("DLA0000001", "12.40000000"), pendingRow("DLA0000002", "12.30000000")));

    job.run();

    then(notificationService)
        .should()
        .sendMessage(
            """
            SEB fonditehingute kinnitused

            TUK75 IE00BKPTWY98 ost 05.01.2026: SEB tehingukinnitust pole 2 tööpäeva järel
            Tehing DLA0000002 on SEB ootel tehingute raportis, kogus 1000
            Kontrolli funds@ postkasti ja küsi kinnitust SEB-lt

            SEB tehingukinnituse failinimi ja sisu ei klapi: seb-confirmations/DLA0000002-001.pdf
            Failinimi viitab tehingule DLA0000002, PDF-is on tehing DLA0000001
            Kontrolli funds@ postkastist, kas tehingu DLA0000002 kinnitus on olemas""",
            INVESTMENT);
    assertThat(auditEventRepository.findByEventTypeAndDedupKey(VERIFIED, "DLA0000001"))
        .singleElement()
        .satisfies(
            event ->
                assertThat(event.getPayload())
                    .containsEntry("status", "[MATCH, WITHIN_TOLERANCE, ON_TIME]"));
  }

  @Test
  void run_saysOnceThatAFileNameDisagreesWithItsPdf() {
    s3Holds("seb-confirmations/DLA0000002-001.pdf", confirmation(fieldsForFirstTrade()));
    insertNav(LocalDate.of(2026, 1, 6), "12.4000");

    job.run();
    runAgainFromWhatTheDatabaseHolds();

    then(notificationService).should(times(1)).sendMessage(any(), any());
    assertThat(
            auditEventRepository.findByEventTypeAndDedupKey(
                MISNAMED_ALERTED, "seb-confirmations/DLA0000002-001.pdf"))
        .hasSize(1);
  }

  @Test
  void run_saysThePriceCannotBeCheckedUntilTheNavToleranceIsSet() {
    jdbcClient
        .sql("DELETE FROM investment_parameter WHERE parameter_name = :name")
        .param("name", NAV_TOLERANCE)
        .update();
    insertNav(LocalDate.of(2026, 1, 6), "12.4000");
    saveReport(LocalDate.of(2026, 1, 7), List.of(pendingRow("DLA0000001", "12.40000000")));

    job.run();

    then(notificationService)
        .should()
        .sendMessage(
            """
            SEB fonditehingute kinnitused

            SEB tehingukinnituste kontroll jäi pooleli: tehingu DLA0000001 kontroll
            Põhjus: No investment parameter found: parameter=SEB_FUND_CONFIRMATION_NAV_TOLERANCE, fund=GLOBAL, isin=IE00BKPTWY98, asOf=2026-01-06
            Teavita IT-d ja kontrolli seda osa seni käsitsi""",
            INVESTMENT);
  }

  @Test
  void run_reportsAPartOfTheCheckThatCouldNotRunOnceADay() {
    given(s3Client.listObjectsV2(any(ListObjectsV2Request.class)))
        .willThrow(new IllegalStateException("S3 unavailable"));

    job.run();
    runAgainFromWhatTheDatabaseHolds();

    then(notificationService)
        .should(times(1))
        .sendMessage(
            """
            SEB fonditehingute kinnitused

            SEB tehingukinnituste kontroll jäi pooleli: kinnituste nimekirja lugemine S3-st
            Põhjus: S3 unavailable
            Teavita IT-d ja kontrolli seda osa seni käsitsi""",
            INVESTMENT);
  }

  @Test
  void
      run_staysQuietWhenTheConfirmationAgreesWithTheReportAndTheNavAndTheTradeIsNotInTheRegistry() {
    insertNav(LocalDate.of(2026, 1, 6), "12.4000");
    saveReport(LocalDate.of(2026, 1, 7), List.of(pendingRow("DLA0000001", "12.40000000")));

    job.run();

    then(notificationService).shouldHaveNoInteractions();
    assertThat(auditEventRepository.findByEventTypeAndDedupKey(VERIFIED, "DLA0000001"))
        .singleElement()
        .satisfies(
            event ->
                assertThat(event.getPayload())
                    .containsEntry("status", "[MATCH, WITHIN_TOLERANCE, ON_TIME]")
                    .containsEntry("registryStatus", "NOT_IN_REGISTRY"));
  }

  @Test
  void run_alertsWhenTheRegistryHoldsOtherFiguresThanAConfirmationTheReportAgreesWith() {
    insertNav(LocalDate.of(2026, 1, 6), "12.4000");
    saveReport(LocalDate.of(2026, 1, 7), List.of(pendingRow("DLA0000001", "12.40000000")));
    registerExecution("DLA0000001", "12.30000000", "12300.00");

    job.run();

    then(notificationService)
        .should()
        .sendMessage(
            """
            SEB fonditehingute kinnitused

            TUK75 IE00BKPTWY98 ost 06.01.2026: SEB tehingukinnitus ei klapi tehinguregistriga (hind 12.4 vs 12.3; kogumaksumus 12400 vs 12300)
            Tehing DLA0000001, SEB sai korralduse 05.01.2026 11:48
            Kontrolli, kumb on õige, ja paranda täitmine tehinguregistris või küsi SEB-lt parandust""",
            INVESTMENT);
  }

  @Test
  void run_recordsEachConfirmationUnderItsTradeReferenceWithThePdfItCameFrom() {
    job.run();

    assertThat(confirmationRepository().findByTradeReference("DLA0000001"))
        .contains(
            new RecordedSebFundConfirmation(
                "DLA0000001",
                TUK75,
                ISIN,
                BUY,
                Instant.parse("2026-01-05T09:48:17Z"),
                LocalDate.of(2026, 1, 6),
                "seb-confirmations/DLA0000001-001.pdf",
                NOW.minusSeconds(3600)));
  }

  @Test
  void run_recordsAPdfOverwrittenAfterItWasListedWithTheUploadTimeOfTheRevisionItDownloaded() {
    Instant overwrittenAt = LISTED_AT.plusSeconds(300);
    s3Serves(FIRST_UPLOAD, confirmation(fieldsForFirstTrade()), overwrittenAt);

    job.run();

    assertThat(confirmationRepository().findByTradeReference("DLA0000001"))
        .hasValueSatisfying(
            confirmation -> assertThat(confirmation.sourceUploadedAt()).isEqualTo(overwrittenAt));
  }

  @Test
  void run_recordsTheRevisionUploadedLastWhenAPdfWasOverwrittenAfterItWasListed() {
    String resentUpload = "seb-confirmations/DLA0000001-002.pdf";
    Instant overwrittenAt = LISTED_AT.plusSeconds(300);
    s3Lists(listed(FIRST_UPLOAD, LISTED_AT), listed(resentUpload, LISTED_AT.plusSeconds(60)));
    s3Serves(FIRST_UPLOAD, confirmation(fieldsForFirstTradeAt("12.5", "12,500.00")), overwrittenAt);
    s3Serves(resentUpload, confirmation(fieldsForFirstTrade()), LISTED_AT.plusSeconds(60));

    job.run();

    assertThat(confirmationRepository().findByTradeReference("DLA0000001"))
        .hasValueSatisfying(
            confirmation -> {
              assertThat(confirmation.sourceFileKey()).isEqualTo(FIRST_UPLOAD);
              assertThat(confirmation.sourceUploadedAt()).isEqualTo(overwrittenAt);
            });
  }

  @Test
  void run_checksAConfirmationReceivedBeforeAlertsFromOnlyAgainstTheRegistry() {
    job = jobWith(new SebFundConfirmationProperties(2, 2, LocalDate.of(2026, 1, 6)));
    seedTwoTradesAndANavBelowTheConfirmedPrice();
    jdbcClient
        .sql("DELETE FROM investment_parameter WHERE parameter_name = :name")
        .param("name", NAV_TOLERANCE)
        .update();
    registerExecution("DLA0000001", "12.40000000", "12400.00");

    job.run();

    then(notificationService).shouldHaveNoInteractions();
    assertThat(executionRepository.findByBrokerTransactionId("DLA0000001"))
        .hasValueSatisfying(
            execution -> assertThat(execution.getNavDate()).isEqualTo(LocalDate.of(2026, 1, 6)));
    assertThat(auditEventRepository.findByEventTypeAndDedupKey(VERIFIED, "DLA0000001"))
        .singleElement()
        .satisfies(
            event ->
                assertThat(event.getPayload())
                    .containsEntry("status", "[NOT_CHECKED, NOT_CHECKED, NOT_CHECKED]")
                    .containsEntry("registryStatus", "MATCH")
                    .doesNotContainKey("navDatesAfterReceipt"));
  }

  @Test
  void run_alertsOnARegistryDifferenceInAConfirmationReceivedBeforeAlertsFrom() {
    job = jobWith(new SebFundConfirmationProperties(2, 2, LocalDate.of(2026, 1, 6)));
    jdbcClient
        .sql("DELETE FROM investment_parameter WHERE parameter_name = :name")
        .param("name", NAV_TOLERANCE)
        .update();
    registerExecution("DLA0000001", "12.30000000", "12300.00");

    job.run();

    then(notificationService)
        .should()
        .sendMessage(
            """
            SEB fonditehingute kinnitused

            TUK75 IE00BKPTWY98 ost 06.01.2026: SEB tehingukinnitus ei klapi tehinguregistriga (hind 12.4 vs 12.3; kogumaksumus 12400 vs 12300)
            Tehing DLA0000001, SEB sai korralduse 05.01.2026 11:48
            Kontrolli, kumb on õige, ja paranda täitmine tehinguregistris või küsi SEB-lt parandust""",
            INVESTMENT);
  }

  private SebFundConfirmationImportJob jobConfirmingATradeInTheFundWithItsOwnTolerance() {
    Map<String, List<String>> fields = fieldsForFirstTrade();
    fields.put("ISIN kood", List.of(ISIN_WITH_ITS_OWN_TOLERANCE));
    s3Holds("seb-confirmations/DLA0000001-001.pdf", confirmation(fields));
    LocalDate pricingDate = LocalDate.of(2026, 1, 6);
    PositionPriceResolver navs = mock(PositionPriceResolver.class);
    given(navs.resolve(any(), any())).willReturn(Optional.empty());
    given(navs.resolve(ISIN_WITH_ITS_OWN_TOLERANCE, pricingDate))
        .willReturn(
            Optional.of(
                ResolvedPrice.builder()
                    .usedPrice(new BigDecimal("12.3000"))
                    .validationStatus(OK)
                    .priceDate(pricingDate)
                    .storageKey(ISIN_WITH_ITS_OWN_TOLERANCE + ".BLACKROCK")
                    .build()));
    return jobWith(PROPERTIES, navs);
  }

  private void insertToleranceFor(String isin, String value) {
    jdbcClient
        .sql(
            """
            INSERT INTO investment_parameter (parameter_name, isin, effective_date, numeric_value)
            VALUES (:name, :isin, :effectiveDate, :value)
            """)
        .param("name", NAV_TOLERANCE)
        .param("isin", isin)
        .param("effectiveDate", LocalDate.of(2026, 1, 1))
        .param("value", new BigDecimal(value))
        .update();
  }

  private SebFundConfirmationImportJob jobWith(SebFundConfirmationProperties properties) {
    return jobWith(properties, priceResolver);
  }

  private SebFundConfirmationImportJob jobWith(
      SebFundConfirmationProperties properties, PositionPriceResolver navs) {
    Clock clock = Clock.fixed(NOW, ZoneOffset.UTC);
    SebFundConfirmationAuditRecorder auditRecorder =
        new SebFundConfirmationAuditRecorder(auditEventRepository, clock);
    return new SebFundConfirmationImportJob(
        new SebFundConfirmationS3Source(s3Client, clock),
        new SebFundConfirmationPdfParser(fundResolver, liberationSansTable()),
        new SebFundConfirmationVerificationService(
            reportService,
            extractor,
            navs,
            parameterRepository,
            new SebFundConfirmationRegistryCheck(
                executionRepository, orderRepository, new ReportedQuantityNormalizer()),
            clock,
            properties),
        new SebFundConfirmationMissingFinder(
            reportService,
            extractor,
            instrumentReferenceService,
            fundResolver,
            calendar,
            clock,
            properties),
        auditRecorder,
        new SebFundConfirmationPricingDateKeeper(
            new SebFundConfirmationRecorder(confirmationRepository(), auditRecorder, clock),
            new SebFundConfirmationNavDateWriter(
                confirmationRepository(), executionRepository, orderRepository, auditRecorder)),
        new SebFundConfirmationDigest(notificationService, auditRecorder, properties));
  }

  private SebFundConfirmationRepository confirmationRepository() {
    return new SebFundConfirmationRepository(jdbcClient);
  }

  private void registerExecution(String reference, String price, String total) {
    TransactionBatch batch =
        batchRepository.save(TransactionBatch.builder().fund(TUK75).createdBy("test-user").build());
    TransactionOrder order =
        orderRepository.save(
            TransactionOrder.builder()
                .batch(batch)
                .fund(TUK75)
                .instrumentIsin(ISIN)
                .transactionType(BUY)
                .instrumentType(FUND)
                .orderQuantity(new BigDecimal("1000"))
                .orderVenue(OrderVenue.SEB)
                .orderUuid(UUID.randomUUID())
                .build());
    executionRepository.save(
        TransactionExecution.builder()
            .orderId(order.getId())
            .brokerTransactionId(reference)
            .executionTimestamp(Instant.parse("2026-01-05T12:48:00Z"))
            .executedQuantity(new BigDecimal("1000"))
            .unitPrice(new BigDecimal(price))
            .totalConsideration(new BigDecimal(total))
            .source("SEB_OOTEL")
            .build());
    entityManager.flush();
  }

  private void runAgainFromWhatTheDatabaseHolds() {
    entityManager.flush();
    entityManager.clear();
    job.run();
  }

  private void seedTwoTradesAndANavBelowTheConfirmedPrice() {
    insertNav(LocalDate.of(2026, 1, 6), "12.3000");
    saveReport(
        LocalDate.of(2026, 1, 7),
        List.of(pendingRow("DLA0000001", "12.40000000"), pendingRow("DLA0000002", "12.30000000")));
  }

  private static Map<String, List<String>> fieldsForFirstTrade() {
    return fieldsForFirstTradeAt("12.4", "12,400.00");
  }

  private static Map<String, List<String>> fieldsForFirstTradeAt(String price, String total) {
    Map<String, List<String>> fields = buyFields();
    fields.put("Tehingu nr", List.of("DLA0000001"));
    fields.put("Hind", List.of(price, "EUR"));
    fields.put("Kokkulepitud tehingusumma", List.of(total, "EUR"));
    fields.put("Kogumaksumus", List.of(total, "EUR"));
    return fields;
  }

  private void s3Holds(String key, byte[] pdf) {
    s3Lists(listed(key, LISTED_AT));
    given(s3Client.getObjectAsBytes(any(GetObjectRequest.class)))
        .willReturn(revisionUploadedAt(LISTED_AT, pdf));
  }

  private void s3Lists(S3Object... objectsOldestFirst) {
    given(s3Client.listObjectsV2(any(ListObjectsV2Request.class)))
        .willReturn(
            ListObjectsV2Response.builder()
                .contents(objectsOldestFirst)
                .isTruncated(false)
                .build());
  }

  private static S3Object listed(String key, Instant lastModified) {
    return S3Object.builder().key(key).lastModified(lastModified).build();
  }

  private void s3Serves(String key, byte[] pdf, Instant lastModified) {
    given(
            s3Client.getObjectAsBytes(
                GetObjectRequest.builder().bucket("tuleva-investment-reports").key(key).build()))
        .willReturn(revisionUploadedAt(lastModified, pdf));
  }

  private static ResponseBytes<GetObjectResponse> revisionUploadedAt(
      Instant lastModified, byte[] pdf) {
    return ResponseBytes.fromByteArray(
        GetObjectResponse.builder().lastModified(lastModified).build(), pdf);
  }

  private void insertNav(LocalDate date, String value) {
    jdbcClient
        .sql(
            """
            INSERT INTO index_values (key, date, value, provider, updated_at)
            VALUES (:key, :date, :value, 'BLACKROCK', :updatedAt)
            """)
        .param("key", NAV_STORAGE_KEY)
        .param("date", date)
        .param("value", new BigDecimal(value))
        .param("updatedAt", Timestamp.from(NOW.minusSeconds(86_400)))
        .update();
  }

  private void saveReport(LocalDate reportDate, List<Map<String, Object>> rows) {
    reportRepository.save(
        InvestmentReport.builder()
            .provider(SEB)
            .reportType(PENDING_TRANSACTIONS)
            .reportDate(reportDate)
            .rawData(rows)
            .metadata(Map.of("source", "fixture"))
            .createdAt(NOW)
            .build());
  }

  private static Map<String, Object> pendingRow(String reference, String price) {
    Map<String, Object> row = new HashMap<>();
    row.put("Our ref", reference);
    row.put("ISIN", ISIN);
    row.put("Quantity", "1000");
    row.put("Price", price);
    row.put("Total", "12400.00");
    row.put("Buy/Sell", "BUY");
    row.put("Trade date", "2026-01-05T12:48:00Z");
    row.put("Settlement date", "2026-01-09");
    row.put("Client name", "Tuleva Maailma Aktsiate Pensionifond");
    return row;
  }
}
