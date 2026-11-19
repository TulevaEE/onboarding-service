package ee.tuleva.onboarding.investment.epis;

import static ee.tuleva.onboarding.investment.epis.R45TransactionType.Direction.INFLOW;
import static ee.tuleva.onboarding.investment.epis.R45TransactionType.Direction.OUTFLOW;
import static ee.tuleva.onboarding.investment.report.ReportProvider.EPIS;
import static ee.tuleva.onboarding.investment.report.ReportType.R45;
import static ee.tuleva.onboarding.notification.OperationsNotificationService.Channel.INVESTMENT;
import static ee.tuleva.onboarding.tulevafund.TulevaFund.TUK00;
import static ee.tuleva.onboarding.tulevafund.TulevaFund.TUK75;
import static ee.tuleva.onboarding.tulevafund.TulevaFund.TUV100;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

import ee.tuleva.onboarding.investment.epis.parser.EpisCsvParser;
import ee.tuleva.onboarding.investment.epis.parser.R45ReportParser;
import ee.tuleva.onboarding.investment.report.InvestmentReport;
import ee.tuleva.onboarding.investment.report.InvestmentReportRepository;
import ee.tuleva.onboarding.notification.OperationsNotificationService;
import ee.tuleva.onboarding.savings.FundNavQueryService;
import ee.tuleva.onboarding.tulevafund.TulevaFund;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.assertj.core.api.recursive.comparison.RecursiveComparisonConfiguration;
import org.junit.jupiter.api.Test;

class R45ReportServiceTest {

  private static final long REPORT_ID = 42L;
  private static final LocalDate TODAY = LocalDate.of(2026, 8, 14);

  private final InvestmentReportRepository reportRepository =
      mock(InvestmentReportRepository.class);
  private final EpisReportSummaryRepository summaryRepository =
      mock(EpisReportSummaryRepository.class);
  private final FundNavQueryService fundNavQueryService = mock(FundNavQueryService.class);
  private final OperationsNotificationService notificationService =
      mock(OperationsNotificationService.class);

  private final R45ReportService service =
      new R45ReportService(
          reportRepository,
          summaryRepository,
          new OwnFundNavProvider(fundNavQueryService),
          new R45ReportParser(new EpisCsvParser()),
          new EpisCsvParser(),
          notificationService);

  @Test
  void processAndStoreReplacesSummariesWithFlowsAndRedRowSettlementDates() {
    String csv =
        """
        Tehtud: 14.08.2026;;;;;
        ;;;;;
        Tehingu liik;ISIN;NAV;Osakuid;Summa;Täitmise kuupäev
        SUB;EE3600109435;0.80000;0;1500.00;17.08.2026
        RED;EE3600109435;0.80000;0;500.00;18.08.2026
        RED;EE3600001707;0.90000;0;300.00;18.08.2026
        RED;EE3600001707;0.90000;0;100.00;25.08.2026
        """;
    givenStoredReport(csv);

    Map<TulevaFund, R45Result> results = service.processAndStore(REPORT_ID);

    assertThat(results).containsOnlyKeys(TUK75, TUV100);
    assertThat(results.get(TUK75))
        .usingRecursiveComparison()
        .withComparatorForType(BigDecimal::compareTo, BigDecimal.class)
        .isEqualTo(
            new R45Result(
                new BigDecimal("1500.00"), new BigDecimal("500.00"), new BigDecimal("1000.00")));
    assertThat(results.get(TUV100))
        .usingRecursiveComparison()
        .withComparatorForType(BigDecimal::compareTo, BigDecimal.class)
        .isEqualTo(
            new R45Result(
                new BigDecimal("0"), new BigDecimal("400.00"), new BigDecimal("-400.00")));

    verify(summaryRepository).deleteByReportId(REPORT_ID);
    verify(summaryRepository)
        .saveAll(
            List.of(
                summary(
                    TUK75,
                    Map.of(
                        "inflowEur", new BigDecimal("1500.00"),
                        "outflowEur", new BigDecimal("500.00"),
                        "netEur", new BigDecimal("1000.00"),
                        "redRowSettlementDates", List.of("2026-08-18"),
                        "rows",
                            List.of(
                                Map.of(
                                    "direction", "INFLOW",
                                    "valueEur", "1500.00",
                                    "settlementDate", "2026-08-17"),
                                Map.of(
                                    "direction", "OUTFLOW",
                                    "valueEur", "500.00",
                                    "settlementDate", "2026-08-18")))),
                summary(
                    TUV100,
                    Map.of(
                        "inflowEur",
                        BigDecimal.ZERO,
                        "outflowEur",
                        new BigDecimal("400.00"),
                        "netEur",
                        new BigDecimal("-400.00"),
                        "redRowSettlementDates",
                        List.of("2026-08-18", "2026-08-25"),
                        "rows",
                        List.of(
                            Map.of(
                                "direction", "OUTFLOW",
                                "valueEur", "300.00",
                                "settlementDate", "2026-08-18"),
                            Map.of(
                                "direction", "OUTFLOW",
                                "valueEur", "100.00",
                                "settlementDate", "2026-08-25"))))));
    verify(notificationService, never()).sendMessage(any(), any());
  }

  @Test
  void marksSummaryIncompleteAndAlertsWhenRowHasNoNav() {
    String csv =
        """
        Tehtud: 14.08.2026;;;;;
        Tehingu liik;ISIN;NAV;Osakuid;Summa;Täitmise kuupäev
        RED;EE3600109435;0;1000.000;0;18.08.2026
        """;
    givenStoredReport(csv);

    service.processAndStore(REPORT_ID);

    verify(summaryRepository)
        .saveAll(
            List.of(
                incompleteSummary(
                    TUK75,
                    Map.of(
                        "inflowEur",
                        BigDecimal.ZERO,
                        "outflowEur",
                        BigDecimal.ZERO,
                        "netEur",
                        BigDecimal.ZERO,
                        "redRowSettlementDates",
                        List.of("2026-08-18"),
                        "rows",
                        List.of()))));
    verify(notificationService).sendMessage(contains("EE3600109435"), eq(INVESTMENT));
  }

  @Test
  void marksFundIncompleteAndAlertsWhenTransactionTypeUnknown() {
    String csv =
        """
        Tehtud: 14.08.2026;;;;;
        Tehingu liik;ISIN;NAV;Osakuid;Summa;Täitmise kuupäev
        XXX;EE3600109435;0.80000;0;1500.00;18.08.2026
        """;
    givenStoredReport(csv);

    service.processAndStore(REPORT_ID);

    verify(summaryRepository)
        .saveAll(
            List.of(
                incompleteSummary(
                    TUK75,
                    Map.of(
                        "inflowEur",
                        BigDecimal.ZERO,
                        "outflowEur",
                        BigDecimal.ZERO,
                        "netEur",
                        BigDecimal.ZERO,
                        "redRowSettlementDates",
                        List.of(),
                        "rows",
                        List.of()))));
    verify(notificationService).sendMessage(contains("XXX"), eq(INVESTMENT));
  }

  @Test
  void alertsButKeepsMappedFundsCompleteWhenIsinUnmapped() {
    String csv =
        """
        Tehtud: 14.08.2026;;;;;
        Tehingu liik;ISIN;NAV;Osakuid;Summa;Täitmise kuupäev
        SUB;XX0000000000;0.80000;0;1500.00;18.08.2026
        SUB;EE3600109435;0.80000;0;2000.00;18.08.2026
        """;
    givenStoredReport(csv);

    service.processAndStore(REPORT_ID);

    verify(summaryRepository)
        .saveAll(
            List.of(
                summary(
                    TUK75,
                    Map.of(
                        "inflowEur",
                        new BigDecimal("2000.00"),
                        "outflowEur",
                        BigDecimal.ZERO,
                        "netEur",
                        new BigDecimal("2000.00"),
                        "redRowSettlementDates",
                        List.of(),
                        "rows",
                        List.of(
                            Map.of(
                                "direction", "INFLOW",
                                "valueEur", "2000.00",
                                "settlementDate", "2026-08-18"))))));
    verify(notificationService).sendMessage(contains("XX0000000000"), eq(INVESTMENT));
  }

  @Test
  void usesOwnFundNavAsFallbackWhenReportRowHasNoNavOrAmount() {
    String csv =
        """
        Tehtud: 14.08.2026;;;;;
        Tehingu liik;ISIN;NAV;Osakuid;Summa;Täitmise kuupäev
        RED;EE3600109443;0;1000.000;0;18.08.2026
        """;
    givenStoredReport(csv);
    given(fundNavQueryService.findLatestPublishedNavDateOnOrBefore(TUK00.getCode(), TODAY))
        .willReturn(Optional.of(LocalDate.of(2026, 8, 13)));
    given(fundNavQueryService.findPublishedNavPerUnit(TUK00.getCode(), LocalDate.of(2026, 8, 13)))
        .willReturn(Optional.of(new BigDecimal("0.65")));

    Map<TulevaFund, R45Result> results = service.processAndStore(REPORT_ID);

    assertThat(results.get(TUK00).outflowEur()).isEqualByComparingTo("650.00");
  }

  @Test
  void throwsWhenReportNotFound() {
    given(reportRepository.findById(REPORT_ID)).willReturn(Optional.empty());

    assertThatThrownBy(() -> service.processAndStore(REPORT_ID))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void throwsWhenReportIsNotR45() {
    given(reportRepository.findById(REPORT_ID))
        .willReturn(
            Optional.of(
                InvestmentReport.builder()
                    .id(REPORT_ID)
                    .provider(EPIS)
                    .reportType(ee.tuleva.onboarding.investment.report.ReportType.R17_PEVA)
                    .reportDate(TODAY)
                    .build()));

    assertThatThrownBy(() -> service.processAndStore(REPORT_ID))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void getLatestFlowsReturnsLatestPerFund() {
    given(summaryRepository.findTopByReportTypeAndFundOrderByReportDateDescIdDesc(R45, TUK75))
        .willReturn(
            Optional.of(
                summary(
                    TUK75, Map.of("inflowEur", 1500.00, "outflowEur", 500.00, "netEur", 1000.00))));

    Map<TulevaFund, R45Result> flows = service.getLatestFlows();

    assertThat(flows).containsOnlyKeys(TUK75);
    assertThat(flows.get(TUK75))
        .usingRecursiveComparison()
        .withComparatorForType(BigDecimal::compareTo, BigDecimal.class)
        .isEqualTo(
            new R45Result(
                new BigDecimal("1500.0"), new BigDecimal("500.0"), new BigDecimal("1000.0")));
  }

  @Test
  void flowsOnADayComeOnlyFromThatDaysReport() {
    given(summaryRepository.findByReportTypeAndReportDate(R45, TODAY))
        .willReturn(
            List.of(
                summary(
                    TUK75, Map.of("inflowEur", 1500.00, "outflowEur", 500.00, "netEur", 1000.00))));

    Map<TulevaFund, R45Result> flows = service.getFlowsOn(TODAY);

    assertThat(flows).containsOnlyKeys(TUK75);
    assertThat(flows.get(TUK75))
        .usingRecursiveComparison()
        .withComparatorForType(BigDecimal::compareTo, BigDecimal.class)
        .isEqualTo(
            new R45Result(
                new BigDecimal("1500.0"), new BigDecimal("500.0"), new BigDecimal("1000.0")));
  }

  @Test
  void incompleteFundsOnADayAreTheFundsWhoseRowsInThatDaysReportCouldNotBeValued() {
    EpisReportSummary incomplete = summary(TUV100, Map.of("netEur", 0));
    incomplete.setComplete(false);
    given(summaryRepository.findByReportTypeAndReportDate(R45, TODAY))
        .willReturn(List.of(summary(TUK75, Map.of("netEur", 0)), incomplete));

    assertThat(service.getIncompleteFundsOn(TODAY)).containsExactly(TUV100);
  }

  @Test
  void getLatestRedRowSettlementDatesReturnsDatesForFund() {
    given(summaryRepository.findTopByReportTypeAndFundOrderByReportDateDescIdDesc(R45, TUV100))
        .willReturn(
            Optional.of(
                summary(
                    TUV100,
                    Map.of(
                        "inflowEur",
                        0,
                        "outflowEur",
                        400.00,
                        "netEur",
                        -400.00,
                        "redRowSettlementDates",
                        List.of("2026-08-18", "2026-08-25")))));

    assertThat(service.getLatestRedRowSettlementDates(TUV100))
        .containsExactly(LocalDate.of(2026, 8, 18), LocalDate.of(2026, 8, 25));
  }

  @Test
  void redRowSettlementDatesOnADayComeFromThatDaysR45EvenWhenEveryRowHasSettled() {
    given(reportRepository.findByProviderAndReportTypeAndReportDate(EPIS, R45, TODAY))
        .willReturn(
            Optional.of(
                InvestmentReport.builder()
                    .id(REPORT_ID)
                    .provider(EPIS)
                    .reportType(R45)
                    .reportDate(TODAY)
                    .rawData(
                        List.of(
                            Map.of(
                                "csv",
                                """
                                Tehtud: 14.08.2026;;;;;
                                ;;;;;
                                Tehingu liik;ISIN;NAV;Osakuid;Summa;Täitmise kuupäev
                                RED;EE3600001707;0.90000;0;300.00;13.08.2026
                                RED;EE3600001707;0.90000;0;100.00;18.08.2026
                                RED;EE3600109435;0.80000;0;500.00;18.08.2026
                                """)))
                    .build()));

    assertThat(service.getRedRowSettlementDatesOn(TUV100, TODAY))
        .containsExactly(LocalDate.of(2026, 8, 13), LocalDate.of(2026, 8, 18));
  }

  @Test
  void rowsOnADayComeFromThatDaysStoredSummaryWithTheirDirectionValueAndSettlementDay() {
    given(summaryRepository.findByReportTypeAndReportDate(R45, TODAY))
        .willReturn(
            List.of(
                summary(
                    TUV100,
                    Map.of(
                        "netEur",
                        -100,
                        "rows",
                        List.of(
                            Map.of(
                                "direction", "OUTFLOW",
                                "valueEur", "100.00",
                                "settlementDate", "2026-08-14"),
                            Map.of("direction", "INFLOW", "valueEur", "9.00"))))));

    assertThat(service.getRowsOn(TUV100, TODAY).orElseThrow())
        .usingRecursiveFieldByFieldElementComparator(
            RecursiveComparisonConfiguration.builder()
                .withComparatorForType(BigDecimal::compareTo, BigDecimal.class)
                .build())
        .containsExactly(
            new R45Row(OUTFLOW, new BigDecimal("100.00"), LocalDate.of(2026, 8, 14)),
            new R45Row(INFLOW, new BigDecimal("9.00"), null));
  }

  @Test
  void aFundWithNoRowsInThatDaysR45HasNoRows() {
    assertThat(service.getRowsOn(TUV100, TODAY)).contains(List.of());
  }

  @Test
  void aSummaryStoredBeforeRowsWereKeptCannotServeRows() {
    given(summaryRepository.findByReportTypeAndReportDate(R45, TODAY))
        .willReturn(List.of(summary(TUV100, Map.of("netEur", -100))));

    assertThat(service.getRowsOn(TUV100, TODAY)).isEmpty();
  }

  @Test
  void redRowSettlementDatesOnADayComeFromAStoredR45WhoseNumbersWouldBeRefused() {
    given(reportRepository.findByProviderAndReportTypeAndReportDate(EPIS, R45, TODAY))
        .willReturn(
            Optional.of(
                InvestmentReport.builder()
                    .id(REPORT_ID)
                    .provider(EPIS)
                    .reportType(R45)
                    .reportDate(TODAY)
                    .rawData(
                        List.of(
                            Map.of(
                                "csv",
                                """
                                Tehtud: 14.08.2026;;;;;
                                Tehingu liik;ISIN;NAV;Osakuid;Summa;Täitmise kuupäev
                                RED;EE3600001707;0,90000;0;300.00;18.08.2026
                                """)))
                    .build()));

    assertThat(service.getRedRowSettlementDatesOn(TUV100, TODAY))
        .containsExactly(LocalDate.of(2026, 8, 18));
  }

  @Test
  void redRowSettlementDatesOnADaySkipAnotherManagersRowWithAnImpossibleDate() {
    given(reportRepository.findByProviderAndReportTypeAndReportDate(EPIS, R45, TODAY))
        .willReturn(
            Optional.of(
                InvestmentReport.builder()
                    .id(REPORT_ID)
                    .provider(EPIS)
                    .reportType(R45)
                    .reportDate(TODAY)
                    .rawData(
                        List.of(
                            Map.of(
                                "csv",
                                """
                                Tehtud: 14.08.2026;;;;;
                                Tehingu liik;ISIN;NAV;Osakuid;Summa;Täitmise kuupäev
                                RED;EE0000000000;0.90000;0;300.00;31.02.2026
                                RED;EE3600001707;0.90000;0;50.00;
                                RED;EE3600001707;0.90000;0;100.00;18.08.2026
                                """)))
                    .build()));

    assertThat(service.getRedRowSettlementDatesOn(TUV100, TODAY))
        .containsExactly(LocalDate.of(2026, 8, 18));
  }

  @Test
  void noRedRowSettlementDatesOnADayWithoutAnR45() {
    assertThat(service.getRedRowSettlementDatesOn(TUV100, TODAY)).isEmpty();
  }

  @Test
  void getLatestRedRowSettlementDatesIsEmptyWithoutR45Summary() {
    assertThat(service.getLatestRedRowSettlementDates(TUV100)).isEmpty();
  }

  private void givenStoredReport(String csv) {
    given(reportRepository.findById(REPORT_ID))
        .willReturn(
            Optional.of(
                InvestmentReport.builder()
                    .id(REPORT_ID)
                    .provider(EPIS)
                    .reportType(R45)
                    .reportDate(TODAY)
                    .rawData(List.of(Map.of("csv", csv)))
                    .build()));
  }

  private EpisReportSummary summary(TulevaFund fund, Map<String, Object> data) {
    return EpisReportSummary.builder()
        .reportId(REPORT_ID)
        .reportType(R45)
        .reportDate(TODAY)
        .fund(fund)
        .fundIsin(fund.getIsin())
        .data(data)
        .build();
  }

  private EpisReportSummary incompleteSummary(TulevaFund fund, Map<String, Object> data) {
    EpisReportSummary summary = summary(fund, data);
    summary.setComplete(false);
    return summary;
  }
}
