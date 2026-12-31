package ee.tuleva.onboarding.auth.ocsp;

public class AuthenticationException extends RuntimeException {
  public enum Code {
    INVALID_INPUT
  }

  public AuthenticationException(Code code, String details, Throwable throwable) {
    super(code + ": " + details, throwable);
  }
}
