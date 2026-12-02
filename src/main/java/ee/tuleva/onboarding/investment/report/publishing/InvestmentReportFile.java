package ee.tuleva.onboarding.investment.report.publishing;

import ee.tuleva.onboarding.tulevafund.TulevaFund;
import java.time.YearMonth;
import java.util.Base64;

public record InvestmentReportFile(TulevaFund fund, YearMonth month, String filename, String pdf) {

  public static InvestmentReportFile of(
      TulevaFund fund, YearMonth month, String filename, byte[] pdf) {
    return new InvestmentReportFile(fund, month, filename, Base64.getEncoder().encodeToString(pdf));
  }
}
