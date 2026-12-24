package ee.tuleva.onboarding.investment.transaction;

import static ee.tuleva.onboarding.investment.report.ReportProvider.SEB;
import static ee.tuleva.onboarding.investment.report.ReportType.POSITIONS;

import ee.tuleva.onboarding.investment.epis.PevaRavaCycleReports;
import ee.tuleva.onboarding.investment.epis.R45ReportService;
import ee.tuleva.onboarding.investment.position.FundPositionRepository;
import ee.tuleva.onboarding.investment.report.InvestmentReport;
import ee.tuleva.onboarding.investment.report.InvestmentReportRepository;
import ee.tuleva.onboarding.tulevafund.TulevaFund;
import java.time.LocalDate;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
class CalculationInputReader {

  private final R16OutflowReader r16OutflowReader;
  private final PevaRavaForecastReader pevaRavaForecastReader;
  private final R45ReportService r45ReportService;
  private final FundPositionRepository fundPositionRepository;
  private final InvestmentReportRepository reportRepository;

  CalculationInputs read(TulevaFund fund, LocalDate asOfDate, @Nullable LocalDate positionDate) {
    Optional<PevaRavaCycleReports> cycleReports =
        pevaRavaForecastReader.reportsRead(fund, asOfDate);
    return new CalculationInputs(
        r16OutflowReader.uploadRead(fund, asOfDate).orElse(null),
        cycleReports.map(PevaRavaCycleReports::r17UploadId).orElse(null),
        cycleReports.map(PevaRavaCycleReports::r21UploadId).orElse(null),
        r45ReportService.uploadIdOn(asOfDate).orElse(null),
        positionsReportId(fund, positionDate).orElse(null));
  }

  private Optional<Long> positionsReportId(TulevaFund fund, @Nullable LocalDate positionDate) {
    return Optional.ofNullable(positionDate)
        .flatMap(navDate -> fundPositionRepository.findReportDate(fund, navDate))
        .flatMap(
            reportDate ->
                reportRepository.findByProviderAndReportTypeAndReportDate(
                    SEB, POSITIONS, reportDate))
        .map(InvestmentReport::getId);
  }
}
