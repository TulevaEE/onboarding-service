package ee.tuleva.onboarding.investment.event;

public class JobLockLostException extends JobBusyException {

  public JobLockLostException(String message) {
    super(message);
  }
}
