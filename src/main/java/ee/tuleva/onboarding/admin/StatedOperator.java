package ee.tuleva.onboarding.admin;

public record StatedOperator(String email, String name, String jti) implements VerifiedStatement {

  public static final String ATTRIBUTE = "ee.tuleva.onboarding.admin.StatedOperator";

  @Override
  public String attribute() {
    return ATTRIBUTE;
  }
}
