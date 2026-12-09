package ee.tuleva.onboarding.investment.epis;

import static ee.tuleva.onboarding.investment.report.ReportType.R17_PEVA;
import static ee.tuleva.onboarding.investment.report.ReportType.R21_RAVA;

import ee.tuleva.onboarding.investment.report.ReportType;
import java.time.LocalDate;

public record EpisReportProcessed(Long reportId, ReportType reportType, LocalDate reportDate) {

  boolean isPevaRavaReport() {
    return reportType == R17_PEVA || reportType == R21_RAVA;
  }

  String pevaRavaReportName() {
    return switch (reportType) {
      case R17_PEVA -> "R17";
      case R21_RAVA -> "R21";
      default ->
          throw new IllegalStateException(
              "Not a PEVA/RAVA report: reportType=" + reportType + ", reportId=" + reportId);
    };
  }
}
