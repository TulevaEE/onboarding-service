package ee.tuleva.onboarding.auth;

public class UnsupportedGrantTypeException extends RuntimeException {

  public UnsupportedGrantTypeException() {
    super("Grant type is not supported.");
  }
}
