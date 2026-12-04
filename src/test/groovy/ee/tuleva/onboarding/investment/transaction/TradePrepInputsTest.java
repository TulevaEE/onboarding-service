package ee.tuleva.onboarding.investment.transaction;

import static ee.tuleva.onboarding.investment.report.ReportProvider.EPIS;
import static ee.tuleva.onboarding.investment.report.ReportProvider.SEB;
import static ee.tuleva.onboarding.investment.report.ReportType.POSITIONS;
import static ee.tuleva.onboarding.investment.report.ReportType.R16_FORECASTED_PAYMENTS;
import static ee.tuleva.onboarding.investment.report.ReportType.R17_PEVA;
import static ee.tuleva.onboarding.investment.report.ReportType.R21_RAVA;
import static ee.tuleva.onboarding.investment.report.ReportType.R45;
import static ee.tuleva.onboarding.investment.transaction.TradePrepInputStatus.BLOCKING;
import static ee.tuleva.onboarding.investment.transaction.TradePrepInputStatus.OK;
import static ee.tuleva.onboarding.tulevafund.TulevaFund.TKF100;
import static ee.tuleva.onboarding.tulevafund.TulevaFund.TUK00;
import static ee.tuleva.onboarding.tulevafund.TulevaFund.TUK75;
import static ee.tuleva.onboarding.tulevafund.TulevaFund.TUV100;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.given;

import ee.tuleva.onboarding.investment.report.InvestmentReport;
import ee.tuleva.onboarding.investment.report.InvestmentReportRepository;
import ee.tuleva.onboarding.investment.report.LoadSource;
import ee.tuleva.onboarding.investment.report.ReportLoad;
import ee.tuleva.onboarding.investment.transaction.InputGateFailure.MissingPevaRavaReports;
import ee.tuleva.onboarding.investment.transaction.InputGateFailure.MissingPositionReport;
import ee.tuleva.onboarding.investment.transaction.InputGateFailure.MissingR16;
import ee.tuleva.onboarding.investment.transaction.InputGateFailure.MissingR45;
import ee.tuleva.onboarding.investment.transaction.InputGateFailure.NoR45Loaded;
import ee.tuleva.onboarding.investment.transaction.InputGateFailure.StalePositionReport;
import java.time.Instant;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class TradePrepInputsTest {

  private static final LocalDate WEDNESDAY = LocalDate.of(2026, 11, 18);
  private static final LocalDate TUESDAY = LocalDate.of(2026, 11, 17);
  private static final LocalDate MONDAY = LocalDate.of(2026, 11, 16);
  private static final Instant SEB_JOB_RUN = Instant.parse("2026-11-18T07:05:00Z");
  private static final Instant R45_UPLOAD = Instant.parse("2026-11-18T08:30:00Z");

  @Mock private TradePrepInputGates gates;
  @Mock private InvestmentReportRepository reportRepository;

  @InjectMocks private TradePrepInputs inputs;

  @Test
  void eachInputShowsItsLatestLoadAndOnlyTheGateFailuresAboutIt() {
    NoR45Loaded noR45 = new NoR45Loaded(WEDNESDAY);
    MissingPositionReport noTkf100Positions = new MissingPositionReport(TUESDAY);
    MissingR16 noR16 =
        new MissingR16(
            YearMonth.of(2026, 11), LocalDate.of(2026, 11, 16), LocalDate.of(2026, 11, 9));
    given(gates.missingReports(TUK75, WEDNESDAY)).willReturn(List.of(noR45, noR16));
    given(gates.missingReports(TUK00, WEDNESDAY)).willReturn(List.of(noR45));
    given(gates.missingReports(TUV100, WEDNESDAY)).willReturn(List.of());
    given(gates.missingReports(TKF100, WEDNESDAY)).willReturn(List.of(noTkf100Positions));
    given(
            reportRepository
                .findTopByProviderAndReportTypeAndReportDateLessThanEqualOrderByReportDateDesc(
                    any(), any(), any()))
        .willReturn(Optional.empty());
    given(
            reportRepository
                .findTopByProviderAndReportTypeAndReportDateLessThanEqualOrderByReportDateDesc(
                    SEB, POSITIONS, WEDNESDAY))
        .willReturn(
            Optional.of(
                loadedReport(
                    new ReportLoad(LoadSource.job("ReportImportJob"), SEB_JOB_RUN, TUESDAY))));
    given(
            reportRepository
                .findTopByProviderAndReportTypeAndReportDateLessThanEqualOrderByReportDateDesc(
                    EPIS, R16_FORECASTED_PAYMENTS, WEDNESDAY))
        .willReturn(Optional.of(InvestmentReport.builder().build()));

    assertThat(inputs.on(WEDNESDAY))
        .containsExactly(
            new TradePrepInput(
                POSITIONS,
                BLOCKING,
                List.of(FundGateFailure.of(TKF100, GateFailure.of(noTkf100Positions))),
                TUESDAY,
                LoadSource.job("ReportImportJob"),
                SEB_JOB_RUN),
            new TradePrepInput(
                R45,
                BLOCKING,
                List.of(
                    FundGateFailure.of(TUK75, GateFailure.of(noR45)),
                    FundGateFailure.of(TUK00, GateFailure.of(noR45))),
                null,
                null,
                null),
            new TradePrepInput(R17_PEVA, OK, List.of(), null, null, null),
            new TradePrepInput(R21_RAVA, OK, List.of(), null, null, null),
            new TradePrepInput(
                R16_FORECASTED_PAYMENTS,
                BLOCKING,
                List.of(FundGateFailure.of(TUK75, GateFailure.of(noR16))),
                null,
                null,
                null));
  }

  @Test
  void aPevaRavaFailureBlocksOnlyTheReportsItNamesAsMissing() {
    MissingPevaRavaReports noR21 =
        new MissingPevaRavaReports(
            List.of(R21_RAVA), LocalDate.of(2027, 1, 4), LocalDate.of(2026, 12, 22));
    LocalDate tradeDate = LocalDate.of(2026, 12, 22);
    given(gates.missingReports(any(), any())).willReturn(List.of());
    given(gates.missingReports(TUK75, tradeDate)).willReturn(List.of(noR21));
    given(
            reportRepository
                .findTopByProviderAndReportTypeAndReportDateLessThanEqualOrderByReportDateDesc(
                    any(), any(), any()))
        .willReturn(Optional.empty());

    assertThat(inputs.on(tradeDate))
        .filteredOn(input -> input.name() == R17_PEVA || input.name() == R21_RAVA)
        .containsExactly(
            new TradePrepInput(R17_PEVA, OK, List.of(), null, null, null),
            new TradePrepInput(
                R21_RAVA,
                BLOCKING,
                List.of(FundGateFailure.of(TUK75, GateFailure.of(noR21))),
                null,
                null,
                null));
  }

  @Test
  void aStalePositionReportAndAnOutdatedR45BlockOnlyTheirOwnInputs() {
    StalePositionReport stalePositions = new StalePositionReport(MONDAY, TUESDAY);
    MissingR45 outdatedR45 = new MissingR45(WEDNESDAY, TUESDAY);
    given(gates.missingReports(any(), any())).willReturn(List.of());
    given(gates.missingReports(TUV100, WEDNESDAY)).willReturn(List.of(stalePositions, outdatedR45));
    given(
            reportRepository
                .findTopByProviderAndReportTypeAndReportDateLessThanEqualOrderByReportDateDesc(
                    any(), any(), any()))
        .willReturn(Optional.empty());

    assertThat(inputs.on(WEDNESDAY))
        .filteredOn(input -> input.status() == BLOCKING)
        .containsExactly(
            new TradePrepInput(
                POSITIONS,
                BLOCKING,
                List.of(FundGateFailure.of(TUV100, GateFailure.of(stalePositions))),
                null,
                null,
                null),
            new TradePrepInput(
                R45,
                BLOCKING,
                List.of(FundGateFailure.of(TUV100, GateFailure.of(outdatedR45))),
                null,
                null,
                null));
  }

  private static InvestmentReport loadedReport(ReportLoad load) {
    InvestmentReport report = InvestmentReport.builder().build();
    report.recordLoad(load);
    return report;
  }
}
