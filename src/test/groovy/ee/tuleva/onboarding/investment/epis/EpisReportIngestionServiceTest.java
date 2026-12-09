package ee.tuleva.onboarding.investment.epis;

import static ee.tuleva.onboarding.investment.report.ReportProvider.EPIS;
import static ee.tuleva.onboarding.investment.report.ReportType.POSITIONS;
import static ee.tuleva.onboarding.investment.report.ReportType.R16_FORECASTED_PAYMENTS;
import static ee.tuleva.onboarding.investment.report.ReportType.R17_PEVA;
import static ee.tuleva.onboarding.investment.report.ReportType.R21_RAVA;
import static ee.tuleva.onboarding.investment.report.ReportType.R45;
import static ee.tuleva.onboarding.tulevafund.TulevaFund.TUK00;
import static ee.tuleva.onboarding.tulevafund.TulevaFund.TUK75;
import static ee.tuleva.onboarding.tulevafund.TulevaFund.TUV100;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.BDDMockito.given;
import static org.springframework.transaction.annotation.Propagation.NOT_SUPPORTED;

import ee.tuleva.onboarding.investment.SettableClock;
import ee.tuleva.onboarding.investment.report.InvestmentReport;
import ee.tuleva.onboarding.investment.report.InvestmentReportRepository;
import ee.tuleva.onboarding.investment.report.LoadSource;
import ee.tuleva.onboarding.investment.report.ReportLoad;
import ee.tuleva.onboarding.savings.FundNavQueryService;
import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.event.ApplicationEvents;
import org.springframework.test.context.event.RecordApplicationEvents;
import org.springframework.transaction.annotation.Transactional;

@DataJpaTest
@Import(EpisReportStackConfiguration.class)
@RecordApplicationEvents
class EpisReportIngestionServiceTest {

  private static final LocalDate TODAY = LocalDate.of(2026, 8, 14);
  private static final String OPERATOR = "operator-a";
  private static final Instant UPLOAD_TIME = Instant.parse("2026-08-14T10:00:00Z");
  private static final LocalDate AUGUST = LocalDate.of(2026, 8, 1);

  @Autowired private EpisReportIngestionService service;
  @Autowired private InvestmentReportRepository reportRepository;
  @Autowired private EpisReportSummaryRepository summaryRepository;
  @Autowired private EpisReportUploadRepository uploadRepository;
  @Autowired private PevaRavaCycleRepository cycleRepository;
  @Autowired private ApplicationEvents events;
  @Autowired private R16FlowCalculationService r16Flows;

  @Autowired private FundNavQueryService fundNavQueryService;

  @Autowired
  private ee.tuleva.onboarding.notification.OperationsNotificationService notificationService;

  @Autowired private SettableClock clock;

  @BeforeEach
  void fixTheClock() {
    clock.fixAt(UPLOAD_TIME, ZoneId.of("Europe/Tallinn"));
  }

  @AfterEach
  void resetTheClock() {
    clock.reset();
  }

  private static final String R17_CSV =
      """
      Staatus;;;;Seisuga;;Valuuta;;
      Netitud;;;;01.08.2026;;EUR;;
      Väärtpaber;NAV;Toiming;PF valitseja/PIK;Hind;Osakud (teenustasuta);Osakud (teenustasuga);Summa;Summa (PF valitseja)
      Tuleva Maailma Aktsiate Pensionifond;0.80;Tagasivõtt;PIK;0.80;40.000;60.000;80.00;0.00
      Tuleva Maailma Aktsiate Pensionifond;0.80;Väljalase;Teine PF valitseja;0.80;80.000;120.000;160.00;0.00
      Tuleva Maailma Võlakirjade Pensionifond;0.70;Tagasivõtt;Teine PF valitseja;0.70;20.000;30.000;35.00;0.00
      """;

  @Test
  void ingestsR17StoringUnitSummariesAndLinkingActiveCycle() {
    EpisReportIngestionResult result = service.ingestReport(R17_PEVA, R17_CSV, OPERATOR);

    assertThat(result.reportType()).isEqualTo(R17_PEVA);
    assertThat(result.reportDate()).isEqualTo(TODAY);
    assertThat(result.fundSummaries()).containsOnlyKeys(TUK75, TUK00);
    assertThat(number(result.fundSummaries().get(TUK75), "pikUnits")).isEqualByComparingTo("100");
    assertThat(number(result.fundSummaries().get(TUK75), "switchingNetUnits"))
        .isEqualByComparingTo("200");
    assertThat(number(result.fundSummaries().get(TUK00), "switchingNetUnits"))
        .isEqualByComparingTo("-50");

    InvestmentReport report = reportRepository.findById(result.reportId()).orElseThrow();
    assertThat(report.getProvider()).isEqualTo(EPIS);
    EpisReportUpload upload = uploadRepository.findById(result.uploadId()).orElseThrow();
    assertThat(upload.contentOf(R17_PEVA)).isEqualTo(R17_CSV);
    assertThat(upload.getInvestmentReportId()).isEqualTo(result.reportId());

    PevaRavaCycleEntity cycle =
        cycleRepository.findByExecDate(LocalDate.of(2026, 9, 1)).orElseThrow();
    assertThat(cycle.getLockDate()).isEqualTo(LocalDate.of(2026, 7, 31));
    assertThat(cycle.getPhase()).isEqualTo(PevaRavaPhase.TUK00_ACTIVE);
    assertThat(upload).extracting("pevaRavaCycleId").isEqualTo(cycle.getId());

    assertThat(events.stream(EpisReportProcessed.class))
        .containsExactly(new EpisReportProcessed(result.reportId(), R17_PEVA, TODAY));
  }

  @Test
  void ingestsR21TyingItToTheSameCycleAsR17() {
    EpisReportIngestionResult r17 = service.ingestReport(R17_PEVA, R17_CSV, OPERATOR);
    String r21Csv =
        """
        Maksete kuu: 202609;;;;
        ;;;;
        Väärtpaber;Jooksev NAV;Osakud;Summa;Valuuta
        Tuleva Maailma Aktsiate Pensionifond;0,80;150,000;120,00;EUR
        """;

    EpisReportIngestionResult result = service.ingestReport(R21_RAVA, r21Csv, OPERATOR);

    assertThat(number(result.fundSummaries().get(TUK75), "ravaUnits")).isEqualByComparingTo("150");
    assertThat(cycleRepository.findAll()).hasSize(1);
    PevaRavaCycleEntity cycle =
        cycleRepository.findByExecDate(LocalDate.of(2026, 9, 1)).orElseThrow();
    assertThat(cycleRepository.findReportsByExecDate(cycle.getExecDate()))
        .contains(new PevaRavaCycleReports(r17.uploadId(), result.uploadId()));
  }

  @Test
  void reuploadingR16ForTheSameMonthKeepsEachUploadsSummaries() {
    EpisReportIngestionResult first =
        service.ingestReport(R16_FORECASTED_PAYMENTS, r16Csv("1000,000"), OPERATOR);
    EpisReportIngestionResult second =
        service.ingestReport(R16_FORECASTED_PAYMENTS, r16Csv("2000,000"), OPERATOR);

    assertThat(summaryRepository.findByUploadId(first.uploadId()))
        .extracting(summary -> number(summary.getData(), "fondimaksedUnits").intValueExact())
        .containsExactly(1000);
    assertThat(summaryRepository.findByUploadId(second.uploadId()))
        .extracting(EpisReportSummary::getReportDate)
        .containsExactly(AUGUST);
    assertThat(number(second.fundSummaries().get(TUK75), "fondimaksedUnits"))
        .isEqualByComparingTo("2000");
  }

  @Test
  void anR16ForAnotherMonthOnTheSameDayKeepsTheFirstMonthUnderTheSameDaysReport() {
    EpisReportIngestionResult first =
        service.ingestReport(R16_FORECASTED_PAYMENTS, r16Csv("2026 08", "1000,000"), OPERATOR);
    EpisReportIngestionResult second =
        service.ingestReport(R16_FORECASTED_PAYMENTS, r16Csv("2026 09", "2000,000"), OPERATOR);

    assertThat(second.reportId()).isEqualTo(first.reportId());
    assertThat(summaryRepository.findByUploadId(first.uploadId()))
        .extracting(EpisReportSummary::getReportDate)
        .containsExactly(AUGUST);
    assertThat(summaryRepository.findByUploadId(second.uploadId()))
        .extracting(EpisReportSummary::getReportDate)
        .containsExactly(LocalDate.of(2026, 9, 1));
    assertThat(r16Flows.isLoaded(YearMonth.of(2026, 8))).isTrue();
  }

  @Test
  void aMonthCorrectedAndThenAnotherMonthUploadedOnTheSameDayKeepsTheCorrection() {
    service.ingestReport(R16_FORECASTED_PAYMENTS, r16Csv("2026 08", "1000,000"), OPERATOR);
    clock.fixAt(UPLOAD_TIME.plus(Duration.ofDays(1)), ZoneId.of("Europe/Tallinn"));
    service.ingestReport(R16_FORECASTED_PAYMENTS, r16Csv("2026 08", "3000,000"), OPERATOR);
    service.ingestReport(R16_FORECASTED_PAYMENTS, r16Csv("2026 09", "2000,000"), OPERATOR);
    givenTuk75Nav(LocalDate.of(2026, 8, 15));

    assertThat(r16Flows.calculateThisMonthsFlows(TUK75, LocalDate.of(2026, 8, 15)))
        .map(R16FundFlow::fondimaksedUnits)
        .hasValueSatisfying(units -> assertThat(units).isEqualByComparingTo("3000"));
  }

  @Test
  void aMonthReuploadedOnALaterDayIsWhatTheR16ReadersTakeWhileTheEarlierDayKeepsItsRows() {
    service.ingestReport(R16_FORECASTED_PAYMENTS, r16Csv("2026 08", "1000,000"), OPERATOR);
    clock.fixAt(UPLOAD_TIME.plus(Duration.ofDays(1)), ZoneId.of("Europe/Tallinn"));
    service.ingestReport(R16_FORECASTED_PAYMENTS, r16Csv("2026 08", "3000,000"), OPERATOR);
    LocalDate asOfDate = LocalDate.of(2026, 8, 15);
    givenTuk75Nav(asOfDate);

    assertThat(summaryRepository.findAll())
        .extracting(summary -> number(summary.getData(), "fondimaksedUnits").intValueExact())
        .containsExactlyInAnyOrder(1000, 3000);
    assertThat(r16Flows.calculateThisMonthsFlows(TUK75, asOfDate))
        .map(R16FundFlow::fondimaksedUnits)
        .hasValueSatisfying(units -> assertThat(units).isEqualByComparingTo("3000"));
    assertThat(r16Flows.calculateFlows(TUK75, asOfDate))
        .map(R16FundFlow::fondimaksedUnits)
        .hasValueSatisfying(units -> assertThat(units).isEqualByComparingTo("3000"));
  }

  @Test
  void aSameDayReuploadIsKeptAsAnUploadOfItsOwnUnderTheDaysReport() {
    EpisReportIngestionResult first = service.ingestReport(R17_PEVA, R17_CSV, OPERATOR);
    EpisReportIngestionResult second = service.ingestReport(R17_PEVA, R17_CSV, OPERATOR);

    assertThat(second.reportId()).isEqualTo(first.reportId());
    assertThat(second.uploadId()).isNotEqualTo(first.uploadId());
    assertThat(reportRepository.findAllByProviderAndReportType(EPIS, R17_PEVA)).hasSize(1);
    assertThat(summaryRepository.findByUploadId(first.uploadId())).hasSize(2);
    assertThat(summaryRepository.findByUploadId(second.uploadId())).hasSize(2);
  }

  @Test
  void ingestsR45StoringFlowsAndRedRowSettlementDates() {
    String r45Csv =
        """
        Tehtud: 14.08.2026;;;;;
        ;;;;;
        Tehingu liik;ISIN;NAV;Osakuid;Summa;Täitmise kuupäev
        SUB;EE3600109435;0.80000;0;1500.00;17.08.2026
        RED;EE3600001707;0.90000;0;300.00;18.08.2026
        """;

    EpisReportIngestionResult result = service.ingestReport(R45, r45Csv, OPERATOR);

    assertThat(result.fundSummaries()).containsOnlyKeys(TUK75, TUV100);
    assertThat(number(result.fundSummaries().get(TUV100), "outflowEur"))
        .isEqualByComparingTo("300.00");
    assertThat(result.fundSummaries().get(TUV100).get("redRowSettlementDates"))
        .isEqualTo(List.of("2026-08-18"));
  }

  private static final String R45_CSV =
      """
      Tehtud: 14.08.2026;;;;;
      Tehingu liik;ISIN;NAV;Osakuid;Summa;Täitmise kuupäev
      SUB;EE3600109435;0.80000;0;1500.00;18.08.2026
      """;

  @Test
  void anR45UploadRecordsWhoUploadedItWhenAndItsTehtudDateAsTheDataDate() {
    EpisReportIngestionResult result = service.ingestReport(R45, R45_CSV, OPERATOR);

    assertThat(reportRepository.findById(result.reportId()).orElseThrow().load())
        .contains(new ReportLoad(LoadSource.upload(OPERATOR), UPLOAD_TIME, TODAY));
  }

  @Test
  void anR17UploadRecordsItsSeisugaDateAsTheDataDate() {
    EpisReportIngestionResult result = service.ingestReport(R17_PEVA, R17_CSV, OPERATOR);

    assertThat(reportRepository.findById(result.reportId()).orElseThrow().load())
        .contains(
            new ReportLoad(LoadSource.upload(OPERATOR), UPLOAD_TIME, LocalDate.of(2026, 8, 1)));
  }

  @Test
  void anR16UploadCarriesOnlyAPaymentMonthSoRecordsNoDataDate() {
    EpisReportIngestionResult result =
        service.ingestReport(R16_FORECASTED_PAYMENTS, r16Csv("1000,000"), OPERATOR);

    assertThat(reportRepository.findById(result.reportId()).orElseThrow().load())
        .contains(new ReportLoad(LoadSource.upload(OPERATOR), UPLOAD_TIME, null));
  }

  @Test
  void aSameDayReuploadRecordsTheLaterUploaderAndTime() {
    service.ingestReport(R45, R45_CSV, OPERATOR);
    Instant laterUpload = Instant.parse("2026-08-14T12:30:00Z");
    clock.fixAt(laterUpload, ZoneId.of("Europe/Tallinn"));

    EpisReportIngestionResult second = service.ingestReport(R45, R45_CSV, "operator-b");

    assertThat(reportRepository.findById(second.reportId()).orElseThrow().load())
        .contains(new ReportLoad(LoadSource.upload("operator-b"), laterUpload, TODAY));
  }

  @Test
  void anUploadOnADayWhoseReportStillHoldsAFileFromBeforeUploadsWereKeptClearsThatCopy() {
    reportRepository.save(
        InvestmentReport.builder()
            .provider(EPIS)
            .reportType(R45)
            .reportDate(TODAY)
            .rawData(List.of(Map.of("csv", "an earlier R45")))
            .createdAt(UPLOAD_TIME)
            .build());

    EpisReportIngestionResult result = service.ingestReport(R45, R45_CSV, OPERATOR);

    assertThat(reportRepository.findById(result.reportId()).orElseThrow().getRawData()).isEmpty();
  }

  @Test
  void rejectsUnsupportedReportType() {
    assertThatThrownBy(() -> service.ingestReport(POSITIONS, "csv", OPERATOR))
        .isInstanceOf(IllegalArgumentException.class);
  }

  private void givenTuk75Nav(LocalDate asOfDate) {
    given(fundNavQueryService.findLatestPublishedNavDateOnOrBefore(TUK75.getCode(), asOfDate))
        .willReturn(Optional.of(TODAY));
    given(fundNavQueryService.findPublishedNavPerUnit(TUK75.getCode(), TODAY))
        .willReturn(Optional.of(new BigDecimal("0.80")));
  }

  private String r16Csv(String fondimaksedUnits) {
    return r16Csv("2026 08", fondimaksedUnits);
  }

  private String r16Csv(String paymentMonth, String fondimaksedUnits) {
    return """
        Fondivalitseja: Tuleva Fondid AS;;;;;;
        Kuu: %s;;;;;;
        Väärtpaber;Jooksev NAV;                       Fondimaksed;;                       Ühekordsed maksed;;Valuuta
        ;;Osakud;Summa;Osakud;Summa;
        EE3600109435;0,80;%s;800,00;0;0;EUR
        """
        .formatted(paymentMonth, fondimaksedUnits);
  }

  private BigDecimal number(Map<String, Object> data, String key) {
    return new BigDecimal(String.valueOf(data.get(key)));
  }

  @Test
  @Transactional(propagation = NOT_SUPPORTED)
  void aRefusedR45LeavesTheDaysStoredR45AsItWas() {
    String stored =
        """
        Tehtud: 14.08.2026;;;;;
        Tehingu liik;ISIN;NAV;Osakuid;Summa;Täitmise kuupäev
        SUB;EE3600109435;0.80000;0;1500.00;18.08.2026
        """;
    String refused =
        """
        Tehtud: 14.08.2026;;;;;
        Tehingu liik;ISIN;NAV;Osakuid;Summa;Täitmise kuupäev
        SUB;EE3600109435;0.80000;0;2500.00;18.08.2026
        RED;;0.90000;0;300.00;31.02.2026
        """;
    try {
      service.ingestReport(R45, stored, OPERATOR);

      assertThatThrownBy(() -> service.ingestReport(R45, refused, OPERATOR))
          .isInstanceOf(IllegalArgumentException.class);

      assertThat(uploadRepository.findAll())
          .extracting(upload -> upload.contentOf(R45))
          .containsExactly(stored);
      assertThat(summaryRepository.findAll())
          .extracting(summary -> new BigDecimal(String.valueOf(summary.getData().get("inflowEur"))))
          .usingElementComparator(BigDecimal::compareTo)
          .containsExactly(new BigDecimal("1500.00"));
    } finally {
      reportRepository
          .findByProviderAndReportTypeAndReportDate(EPIS, R45, TODAY)
          .ifPresent(this::deleteWithItsUploads);
    }
  }

  private void deleteWithItsUploads(InvestmentReport report) {
    uploadRepository.findAll().stream()
        .filter(upload -> upload.getInvestmentReportId().equals(report.getId()))
        .forEach(
            upload -> {
              summaryRepository.deleteAll(summaryRepository.findByUploadId(upload.getId()));
              uploadRepository.delete(upload);
            });
    reportRepository.delete(report);
  }
}
