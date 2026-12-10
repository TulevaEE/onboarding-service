package ee.tuleva.onboarding.investment.epis;

import static ee.tuleva.onboarding.investment.report.ReportType.R16_FORECASTED_PAYMENTS;
import static ee.tuleva.onboarding.tulevafund.TulevaFund.TUK75;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.mock;

import ee.tuleva.onboarding.deadline.PublicHolidays;
import ee.tuleva.onboarding.investment.calendar.EstonianCalendar;
import ee.tuleva.onboarding.savings.FundNavQueryService;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.Test;

class R16FlowCalculationServiceTest {

  private static final LocalDate AS_OF_DATE = LocalDate.of(2026, 6, 11);
  private static final LocalDate NAV_DATE = LocalDate.of(2026, 6, 10);

  private final EpisReportUploadRepository uploadRepository =
      mock(EpisReportUploadRepository.class);
  private final EpisReportSummaryRepository summaryRepository =
      mock(EpisReportSummaryRepository.class);
  private final FundNavQueryService fundNavQueryService = mock(FundNavQueryService.class);

  private final R16FlowCalculationService service =
      new R16FlowCalculationService(
          uploadRepository,
          summaryRepository,
          new OwnFundNavProvider(fundNavQueryService),
          new EstonianCalendar(new PublicHolidays()));

  @Test
  void aGivenMonthsFlowsComeFromThatMonthsR16WithTheDeadlineOnTheNextBusinessDay() {
    givenR16Summary(
        LocalDate.of(2026, 8, 1),
        Map.of("fondimaksedUnits", 100, "uhekordsedUnits", 0, "paymentMonth", "2026-08"));
    givenNav("0.80");

    R16FundFlow flow =
        service.calculateMonthsFlows(TUK75, YearMonth.of(2026, 8), AS_OF_DATE).orElseThrow();

    assertThat(flow.paymentDeadline()).isEqualTo(LocalDate.of(2026, 8, 17));
    assertThat(flow.sellByDate()).isEqualTo(LocalDate.of(2026, 8, 10));
  }

  @Test
  void paymentDatesOfAMonthNeedNoR16Summary() {
    assertThat(service.paymentDates(YearMonth.of(2026, 8)))
        .isEqualTo(
            new R16PaymentDates(
                LocalDate.of(2026, 8, 1), LocalDate.of(2026, 8, 17), LocalDate.of(2026, 8, 10)));
  }

  @Test
  void thisMonthsFlowsComeFromThePaymentMonthOfTheDateNotFromTheNewestR16() {
    given(
            uploadRepository.findTopByReportTypeAndPaymentMonthStartOrderByIdDesc(
                R16_FORECASTED_PAYMENTS, LocalDate.of(2026, 6, 1)))
        .willReturn(Optional.of(r16Upload()));
    given(summaryRepository.findByUploadIdAndFund(1L, TUK75))
        .willReturn(
            Optional.of(
                EpisReportSummary.builder()
                    .uploadId(1L)
                    .reportType(R16_FORECASTED_PAYMENTS)
                    .reportDate(LocalDate.of(2026, 6, 1))
                    .fund(TUK75)
                    .fundIsin(TUK75.getIsin())
                    .data(
                        Map.of(
                            "fondimaksedUnits",
                            1000,
                            "uhekordsedUnits",
                            500,
                            "paymentMonth",
                            "2026-06"))
                    .build()));
    givenNav("0.80");

    assertThat(service.calculateThisMonthsFlows(TUK75, AS_OF_DATE))
        .get()
        .usingRecursiveComparison()
        .withComparatorForType(BigDecimal::compareTo, BigDecimal.class)
        .isEqualTo(
            new R16FundFlow(
                TUK75,
                new BigDecimal("1000"),
                new BigDecimal("500"),
                new BigDecimal("1200"),
                LocalDate.of(2026, 6, 1),
                LocalDate.of(2026, 6, 15),
                LocalDate.of(2026, 6, 8),
                new BigDecimal("800"),
                new BigDecimal("400")));
  }

  @Test
  void noFlowsThisMonthWhenThisMonthsR16HasNoRowForTheFund() {
    assertThat(service.calculateThisMonthsFlows(TUK75, AS_OF_DATE)).isEmpty();
  }

  @Test
  void thisMonthsFlowsAreEmptyWhileOnlyAnotherMonthsR16IsLoaded() {
    givenR16Summary(
        LocalDate.of(2026, 2, 1),
        Map.of("fondimaksedUnits", 100, "uhekordsedUnits", 0, "paymentMonth", "2026-02"));
    given(
            uploadRepository
                .findTopByReportTypeAndPaymentMonthStartIsNotNullOrderByPaymentMonthStartDescIdDesc(
                    R16_FORECASTED_PAYMENTS))
        .willReturn(Optional.of(r16Upload(LocalDate.of(2026, 2, 1))));
    givenNav("0.80");

    assertThat(service.calculateThisMonthsFlows(TUK75, AS_OF_DATE)).isEmpty();
  }

  @Test
  void theNewestLoadedPaymentMonthIsTheLatestMonthAnyR16Covers() {
    given(
            uploadRepository
                .findTopByReportTypeAndPaymentMonthStartIsNotNullOrderByPaymentMonthStartDescIdDesc(
                    R16_FORECASTED_PAYMENTS))
        .willReturn(Optional.of(r16Upload(LocalDate.of(2026, 8, 1))));

    assertThat(service.newestLoadedPaymentMonth()).contains(YearMonth.of(2026, 8));
  }

  @Test
  void noNewestLoadedPaymentMonthBeforeAnyR16IsLoaded() {
    assertThat(service.newestLoadedPaymentMonth()).isEmpty();
  }

  @Test
  void throwsWhenNavMissing() {
    givenR16Summary(
        Map.of("fondimaksedUnits", 100, "uhekordsedUnits", 0, "paymentMonth", "2026-06"));

    assertThatThrownBy(() -> service.calculateThisMonthsFlows(TUK75, AS_OF_DATE))
        .isInstanceOf(IllegalStateException.class);
  }

  @Test
  void throwsWhenNavOutOfReasonableRange() {
    givenR16Summary(
        Map.of("fondimaksedUnits", 100, "uhekordsedUnits", 0, "paymentMonth", "2026-06"));
    givenNav("0.001");

    assertThatThrownBy(() -> service.calculateThisMonthsFlows(TUK75, AS_OF_DATE))
        .isInstanceOf(IllegalStateException.class);
  }

  private void givenR16Summary(Map<String, Object> data) {
    givenR16Summary(LocalDate.of(2026, 6, 1), data);
  }

  private void givenR16Summary(LocalDate paymentMonthStart, Map<String, Object> data) {
    given(
            uploadRepository.findTopByReportTypeAndPaymentMonthStartOrderByIdDesc(
                R16_FORECASTED_PAYMENTS, paymentMonthStart))
        .willReturn(Optional.of(r16Upload(paymentMonthStart)));
    given(summaryRepository.findByUploadIdAndFund(1L, TUK75))
        .willReturn(
            Optional.of(
                EpisReportSummary.builder()
                    .uploadId(1L)
                    .reportType(R16_FORECASTED_PAYMENTS)
                    .reportDate(AS_OF_DATE)
                    .fund(TUK75)
                    .fundIsin(TUK75.getIsin())
                    .data(data)
                    .build()));
  }

  private static EpisReportUpload r16Upload() {
    return r16Upload(LocalDate.of(2026, 6, 1));
  }

  private static EpisReportUpload r16Upload(LocalDate paymentMonthStart) {
    return EpisReportUpload.builder()
        .id(1L)
        .reportType(R16_FORECASTED_PAYMENTS)
        .content("R16")
        .paymentMonthStart(paymentMonthStart)
        .build();
  }

  private void givenNav(String nav) {
    given(fundNavQueryService.findLatestPublishedNavDateOnOrBefore(TUK75.getCode(), AS_OF_DATE))
        .willReturn(Optional.of(NAV_DATE));
    given(fundNavQueryService.findPublishedNavPerUnit(TUK75.getCode(), NAV_DATE))
        .willReturn(Optional.of(new BigDecimal(nav)));
  }
}
