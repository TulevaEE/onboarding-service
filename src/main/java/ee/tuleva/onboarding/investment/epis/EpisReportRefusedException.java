package ee.tuleva.onboarding.investment.epis;

public class EpisReportRefusedException extends RuntimeException {

  public EpisReportRefusedException(String reason) {
    super(reason);
  }
}
