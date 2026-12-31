package ee.tuleva.onboarding.auth;

public interface TokenExpiryCheck {

  void rejectExpired(String jwtToken);
}
