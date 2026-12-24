package ee.tuleva.onboarding.investment.kid;

class KidCalculationRefusedException extends RuntimeException {

  KidCalculationRefusedException(String message) {
    super(message);
  }

  KidCalculationRefusedException(String message, Throwable cause) {
    super(message, cause);
  }
}
