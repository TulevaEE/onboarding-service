package ee.tuleva.onboarding.investment.epis;

import static ee.tuleva.onboarding.investment.report.ReportType.R16_FORECASTED_PAYMENTS;
import static ee.tuleva.onboarding.investment.report.ReportType.R17_PEVA;
import static ee.tuleva.onboarding.investment.report.ReportType.R21_RAVA;
import static ee.tuleva.onboarding.investment.report.ReportType.R45;
import static ee.tuleva.onboarding.tulevafund.TulevaFund.TUK00;
import static ee.tuleva.onboarding.tulevafund.TulevaFund.TUK75;
import static ee.tuleva.onboarding.tulevafund.TulevaFund.TUV100;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.BDDMockito.given;

import ee.tuleva.onboarding.investment.SettableClock;
import ee.tuleva.onboarding.investment.config.InvestmentParameter;
import ee.tuleva.onboarding.investment.config.InvestmentParameterRepository;
import ee.tuleva.onboarding.investment.report.InvestmentReportRepository;
import ee.tuleva.onboarding.investment.report.ReportType;
import ee.tuleva.onboarding.savings.FundNavQueryService;
import ee.tuleva.onboarding.tulevafund.TulevaFund;
import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.ZoneId;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.context.annotation.Import;

@DataJpaTest
@Import({EpisReportStackConfiguration.class, PevaRavaFlowService.class, R16StatusService.class})
class EpisReportUploadsIT {

  private static final ZoneId TALLINN = ZoneId.of("Europe/Tallinn");
  private static final Instant FIRST_UPLOAD = Instant.parse("2026-08-14T07:00:00Z");
  private static final Instant SECOND_UPLOAD = Instant.parse("2026-08-14T09:30:00Z");
  private static final LocalDate TODAY = LocalDate.of(2026, 8, 14);
  private static final LocalDate AS_OF = LocalDate.of(2026, 8, 17);
  private static final BigDecimal NAV = new BigDecimal("0.80");

  @Autowired private EpisReportIngestionService service;
  @Autowired private EpisReportUploadRepository uploadRepository;
  @Autowired private InvestmentReportRepository reportRepository;
  @Autowired private R16FlowCalculationService r16Flows;
  @Autowired private R16StatusService r16Status;
  @Autowired private R45ReportService r45Reports;
  @Autowired private PevaRavaFlowService pevaRavaFlows;
  @Autowired private FundNavQueryService fundNavQueryService;
  @Autowired private InvestmentParameterRepository parameterRepository;
  @Autowired private SettableClock clock;

  @BeforeEach
  void fixTheClockAndTheNavs() {
    clock.fixAt(FIRST_UPLOAD, TALLINN);
    given(fundNavQueryService.findLatestPublishedNavDateOnOrBefore(anyString(), any()))
        .willReturn(Optional.of(TODAY));
    given(fundNavQueryService.findPublishedNavPerUnit(anyString(), any()))
        .willReturn(Optional.of(NAV));
  }

  @AfterEach
  void resetTheClock() {
    clock.reset();
  }

  @Test
  void twoR16UploadsOfTheSameMonthAreBothKeptAndTheR16ReadersTakeTheNewer() {
    EpisReportIngestionResult first =
        service.ingestReport(R16_FORECASTED_PAYMENTS, r16Csv("2026 08", "1000,000"), "operator-a");
    clock.fixAt(SECOND_UPLOAD, TALLINN);
    EpisReportIngestionResult second =
        service.ingestReport(R16_FORECASTED_PAYMENTS, r16Csv("2026 08", "2000,000"), "operator-b");

    assertThat(uploadsOf(R16_FORECASTED_PAYMENTS))
        .extracting("id", "content", "paymentMonthStart", "uploadedBy", "uploadedAt")
        .containsExactly(
            tuple(
                first.uploadId(),
                r16Csv("2026 08", "1000,000"),
                LocalDate.of(2026, 8, 1),
                "operator-a",
                FIRST_UPLOAD),
            tuple(
                second.uploadId(),
                r16Csv("2026 08", "2000,000"),
                LocalDate.of(2026, 8, 1),
                "operator-b",
                SECOND_UPLOAD));
    assertThat(fondimaksedUnits(r16Flows.calculateThisMonthsFlows(TUK75, AS_OF))).contains(2000);
  }

  @Test
  void theNewerR16UploadOfAMonthIsReadAsAWholeSoAFundItLeavesOutHasNoFigureForThatMonth() {
    service.ingestReport(
        R16_FORECASTED_PAYMENTS,
        r16Csv("2026 08", "1000,000", "EE3600109435", "EE3600109443"),
        "operator-a");
    clock.fixAt(SECOND_UPLOAD, TALLINN);
    service.ingestReport(R16_FORECASTED_PAYMENTS, r16Csv("2026 08", "2000,000"), "operator-a");

    assertThat(r16Flows.calculateThisMonthsFlows(TUK00, AS_OF)).isEmpty();
    assertThat(fondimaksedUnits(r16Flows.calculateThisMonthsFlows(TUK75, AS_OF))).contains(2000);
  }

  @Test
  void reuploadingAnOlderR16MonthKeepsItWithoutChangingTheCurrentMonthsFigures() {
    service.ingestReport(R16_FORECASTED_PAYMENTS, r16Csv("2026 08", "1000,000"), "operator-a");
    clock.fixAt(SECOND_UPLOAD.plus(Duration.ofDays(1)), TALLINN);
    service.ingestReport(R16_FORECASTED_PAYMENTS, r16Csv("2026 07", "5000,000"), "operator-a");

    assertThat(uploadsOf(R16_FORECASTED_PAYMENTS))
        .extracting("paymentMonthStart")
        .containsExactly(LocalDate.of(2026, 8, 1), LocalDate.of(2026, 7, 1));
    assertThat(fondimaksedUnits(r16Flows.calculateThisMonthsFlows(TUK75, AS_OF))).contains(1000);
    assertThat(r16Flows.newestLoadedPaymentMonth()).contains(YearMonth.of(2026, 8));
    assertThat(r16Flows.isLoaded(YearMonth.of(2026, 7))).isTrue();
    assertThat(r16Flows.isLoaded(YearMonth.of(2026, 8))).isTrue();
  }

  @Test
  void anEarlierMonthsR16UploadedThisMonthIsNotShownAsThisMonthsAndThisMonthsIsNamedMissing() {
    clock.fixAt(Instant.parse("2026-12-09T08:00:00Z"), TALLINN);
    service.ingestReport(R16_FORECASTED_PAYMENTS, r16Csv("2026 08", "1000,000"), "operator-a");

    assertThat(r16Status.status())
        .extracting(R16FundStatus::totalOutflowEur, R16FundStatus::paymentDeadline)
        .containsOnly(tuple(null, null));
    assertThat(r16Status.missingThisMonthsR16())
        .contains(new MissingThisMonthsR16(YearMonth.of(2026, 12), YearMonth.of(2026, 8)));
  }

  @Test
  void thisMonthsR16IsShownWhileANewerMonthIsAlsoLoadedAndNothingIsMissing() {
    service.ingestReport(R16_FORECASTED_PAYMENTS, r16Csv("2026 08", "1000,000"), "operator-a");
    service.ingestReport(R16_FORECASTED_PAYMENTS, r16Csv("2026 09", "2000,000"), "operator-a");

    R16FundStatus tuk75 =
        r16Status.status().stream()
            .filter(status -> status.fund() == TUK75)
            .findFirst()
            .orElseThrow();
    assertThat(tuk75.fondimaksedUnits()).isEqualByComparingTo("1000");
    assertThat(tuk75.paymentDeadline()).isEqualTo(LocalDate.of(2026, 8, 17));
    assertThat(r16Status.missingThisMonthsR16()).isEmpty();
  }

  @Test
  void afterThisMonthsPaymentWindowClosesTheStatusShowsNextMonthsR16() {
    service.ingestReport(R16_FORECASTED_PAYMENTS, r16Csv("2026 08", "1000,000"), "operator-a");
    service.ingestReport(R16_FORECASTED_PAYMENTS, r16Csv("2026 09", "2000,000"), "operator-a");
    clock.fixAt(Instant.parse("2026-08-21T14:30:00Z"), TALLINN);

    R16FundStatus tuk75 =
        r16Status.status().stream()
            .filter(status -> status.fund() == TUK75)
            .findFirst()
            .orElseThrow();
    assertThat(tuk75.fondimaksedUnits()).isEqualByComparingTo("2000");
    assertThat(tuk75.paymentDeadline()).isEqualTo(LocalDate.of(2026, 9, 15));
    assertThat(r16Status.missingThisMonthsR16()).isEmpty();
  }

  @Test
  void twoR45UploadsOfTheSameDayAreBothKeptAndTheR45ReadersTakeTheNewer() {
    service.ingestReport(R45, r45Csv("300.00"), "operator-a");
    clock.fixAt(SECOND_UPLOAD, TALLINN);
    EpisReportIngestionResult second = service.ingestReport(R45, r45Csv("450.00"), "operator-b");

    assertThat(uploadsOf(R45))
        .extracting(EpisReportUpload::requiredDataDate)
        .containsExactly(TODAY, TODAY);
    assertThat(r45Reports.getFlowsOn(TODAY).get(TUV100).outflowEur())
        .isEqualByComparingTo("450.00");
    assertThat(r45Reports.getLatestFlows().get(TUV100).outflowEur()).isEqualByComparingTo("450.00");
    assertThat(r45Reports.uploadIdOn(TODAY)).contains(second.uploadId());
  }

  @Test
  void twoR17UploadsForTheActiveCycleAreBothKeptAndThePevaRavaFlowsTakeTheNewer() {
    givenThePevaRavaParameters();
    service.ingestReport(R17_PEVA, r17Csv("01.08.2026", "60.000", "48.00"), "operator-a");
    clock.fixAt(SECOND_UPLOAD, TALLINN);
    EpisReportIngestionResult second =
        service.ingestReport(R17_PEVA, r17Csv("01.08.2026", "100.000", "80.00"), "operator-b");

    assertThat(uploadsOf(R17_PEVA)).hasSize(2);
    assertThat(pevaRavaFlows.calculateFlows(AS_OF).get(TUK75).pikEur())
        .isEqualByComparingTo("80.00");
    assertThat(pevaRavaFlows.activeCycleReports(AS_OF))
        .map(PevaRavaCycleReports::r17UploadId)
        .contains(second.uploadId());
  }

  @Test
  void anR17WhoseSeisugaDateFallsInAnotherCycleIsRefusedAndNothingIsKept() {
    assertThatThrownBy(
            () ->
                service.ingestReport(
                    R17_PEVA, r17Csv("01.04.2026", "100.000", "80.00"), "operator-a"))
        .isInstanceOf(IllegalArgumentException.class);

    assertThat(uploadRepository.findAll()).isEmpty();
    assertThat(reportRepository.findAll()).isEmpty();
  }

  @Test
  void anR21ForAnotherCyclesExecutionMonthIsRefusedAndNothingIsKept() {
    assertThatThrownBy(() -> service.ingestReport(R21_RAVA, r21Csv("202605"), "operator-a"))
        .isInstanceOf(IllegalArgumentException.class);

    assertThat(uploadRepository.findAll()).isEmpty();
    assertThat(reportRepository.findAll()).isEmpty();
  }

  @Test
  void anR16WhoseYearIsImplausibleIsRefusedAndNothingIsKept() {
    assertThatThrownBy(
            () ->
                service.ingestReport(
                    R16_FORECASTED_PAYMENTS, r16Csv("0000 08", "1000,000"), "operator-a"))
        .isInstanceOf(IllegalArgumentException.class);

    assertThat(uploadRepository.findAll()).isEmpty();
    assertThat(reportRepository.findAll()).isEmpty();
  }

  @Test
  void anR16ForAPaymentMonthThirteenMonthsBeforeOrAfterTheUploadMonthIsRefused() {
    assertThatThrownBy(
            () ->
                service.ingestReport(
                    R16_FORECASTED_PAYMENTS, r16Csv("2025 07", "1000,000"), "operator-a"))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(
            () ->
                service.ingestReport(
                    R16_FORECASTED_PAYMENTS, r16Csv("2027 09", "1000,000"), "operator-a"))
        .isInstanceOf(IllegalArgumentException.class);

    assertThat(uploadRepository.findAll()).isEmpty();
  }

  @Test
  void anR16ForAPaymentMonthTwelveMonthsBeforeOrAfterTheUploadMonthIsKept() {
    service.ingestReport(R16_FORECASTED_PAYMENTS, r16Csv("2025 08", "1000,000"), "operator-a");
    service.ingestReport(R16_FORECASTED_PAYMENTS, r16Csv("2027 08", "1000,000"), "operator-a");

    assertThat(uploadsOf(R16_FORECASTED_PAYMENTS))
        .extracting("paymentMonthStart")
        .containsExactly(LocalDate.of(2025, 8, 1), LocalDate.of(2027, 8, 1));
  }

  private List<EpisReportUpload> uploadsOf(ReportType reportType) {
    return uploadRepository.findAll().stream()
        .filter(upload -> upload.getReportType() == reportType)
        .sorted((a, b) -> a.getId().compareTo(b.getId()))
        .toList();
  }

  private void givenThePevaRavaParameters() {
    given(
            parameterRepository.findLatestValue(
                any(InvestmentParameter.class), any(TulevaFund.class), any(LocalDate.class)))
        .willReturn(new BigDecimal("500000"));
    given(parameterRepository.findLatestValue(any(InvestmentParameter.class), any(LocalDate.class)))
        .willReturn(new BigDecimal("1000"));
  }

  private static Optional<Integer> fondimaksedUnits(Optional<R16FundFlow> flow) {
    return flow.map(fundFlow -> fundFlow.fondimaksedUnits().intValueExact());
  }

  private static String r16Csv(String paymentMonth, String fondimaksedUnits) {
    return r16Csv(paymentMonth, fondimaksedUnits, "EE3600109435");
  }

  private static String r16Csv(String paymentMonth, String fondimaksedUnits, String... isins) {
    StringBuilder csv =
        new StringBuilder(
            """
            Fondivalitseja: Tuleva Fondid AS;;;;;;
            Kuu: %s;;;;;;
            Väärtpaber;Jooksev NAV;Fondimaksed;;Ühekordsed maksed;;Valuuta
            ;;Osakud;Summa;Osakud;Summa;
            """
                .formatted(paymentMonth));
    for (String isin : isins) {
      csv.append("%s;0,80;%s;800,00;0;0;EUR\n".formatted(isin, fondimaksedUnits));
    }
    return csv.toString();
  }

  private static String r45Csv(String redemptionEur) {
    return """
        Tehtud: 14.08.2026;;;;;
        Tehingu liik;ISIN;NAV;Osakuid;Summa;Täitmise kuupäev
        RED;EE3600001707;0.90000;0;%s;18.08.2026
        """
        .formatted(redemptionEur);
  }

  private static String r17Csv(String seisuga, String pikUnits, String pikEur) {
    return """
        Staatus;;;;Seisuga;;Valuuta;;
        Netitud;;;;%s;;EUR;;
        Väärtpaber;NAV;Toiming;PF valitseja/PIK;Hind;Osakud (teenustasuta);Osakud (teenustasuga);Summa;Summa (PF valitseja)
        Tuleva Maailma Aktsiate Pensionifond;0.80;Tagasivõtt;PIK;0.80;0.000;%s;%s;0.00
        """
        .formatted(seisuga, pikUnits, pikEur);
  }

  private static String r21Csv(String makseteKuu) {
    return """
        Maksete kuu: %s;;;;
        Väärtpaber;Jooksev NAV;Osakud;Summa;Valuuta
        Tuleva Maailma Aktsiate Pensionifond;0,80;150,000;120,00;EUR
        """
        .formatted(makseteKuu);
  }
}
