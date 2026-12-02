package ee.tuleva.onboarding.investment.report.publishing;

public class InvestmentReportRefusedException extends RuntimeException {

  public InvestmentReportRefusedException(String reason) {
    super(reason);
  }
}
