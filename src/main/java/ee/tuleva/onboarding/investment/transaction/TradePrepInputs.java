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

import ee.tuleva.onboarding.investment.report.InvestmentReport;
import ee.tuleva.onboarding.investment.report.InvestmentReportRepository;
import ee.tuleva.onboarding.investment.report.ReportLoad;
import ee.tuleva.onboarding.investment.report.ReportProvider;
import ee.tuleva.onboarding.investment.report.ReportType;
import ee.tuleva.onboarding.investment.transaction.InputGateFailure.MissingPevaRavaReports;
import ee.tuleva.onboarding.investment.transaction.InputGateFailure.MissingPositionReport;
import ee.tuleva.onboarding.investment.transaction.InputGateFailure.MissingR16;
import ee.tuleva.onboarding.investment.transaction.InputGateFailure.MissingR45;
import ee.tuleva.onboarding.investment.transaction.InputGateFailure.MissingReport;
import ee.tuleva.onboarding.investment.transaction.InputGateFailure.NoR45Loaded;
import ee.tuleva.onboarding.investment.transaction.InputGateFailure.StalePositionReport;
import ee.tuleva.onboarding.tulevafund.TulevaFund;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.stream.Stream;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
class TradePrepInputs {

  private static final List<Input> INPUTS =
      List.of(
          new Input(SEB, POSITIONS),
          new Input(EPIS, R45),
          new Input(EPIS, R17_PEVA),
          new Input(EPIS, R21_RAVA),
          new Input(EPIS, R16_FORECASTED_PAYMENTS));

  private final TradePrepInputGates gates;
  private final InvestmentReportRepository reportRepository;

  List<TradePrepInput> on(LocalDate date) {
    List<FundFailure> failures =
        Stream.of(TulevaFund.values())
            .flatMap(
                fund ->
                    gates.missingReports(fund, date).stream()
                        .map(failure -> new FundFailure(fund, failure)))
            .toList();
    return INPUTS.stream().map(input -> describe(input, date, failures)).toList();
  }

  private TradePrepInput describe(Input input, LocalDate date, List<FundFailure> failures) {
    List<FundGateFailure> inputFailures =
        failures.stream()
            .filter(failure -> missingInputs(failure.failure()).contains(input.reportType()))
            .map(FundFailure::toResponse)
            .toList();
    Optional<ReportLoad> load = latestLoad(input, date);
    return new TradePrepInput(
        input.reportType(),
        inputFailures.isEmpty() ? OK : BLOCKING,
        inputFailures,
        load.map(ReportLoad::dataDate).orElse(null),
        load.map(ReportLoad::source).orElse(null),
        load.map(ReportLoad::loadedAt).orElse(null));
  }

  private static List<ReportType> missingInputs(MissingReport failure) {
    return switch (failure) {
      case StalePositionReport _, MissingPositionReport _ -> List.of(POSITIONS);
      case MissingR45 _, NoR45Loaded _ -> List.of(R45);
      case MissingPevaRavaReports missing -> missing.missingReports();
      case MissingR16 _ -> List.of(R16_FORECASTED_PAYMENTS);
    };
  }

  private Optional<ReportLoad> latestLoad(Input input, LocalDate date) {
    return reportRepository
        .findTopByProviderAndReportTypeAndReportDateLessThanEqualOrderByReportDateDesc(
            input.provider(), input.reportType(), date)
        .flatMap(InvestmentReport::load);
  }

  private record Input(ReportProvider provider, ReportType reportType) {}

  private record FundFailure(TulevaFund fund, MissingReport failure) {

    FundGateFailure toResponse() {
      return new FundGateFailure(fund, failure.slackLine());
    }
  }
}
