package ee.tuleva.onboarding.admin;

public record StatedMachine(String keyId, String actor, String jti) implements VerifiedStatement {

  public static final String ATTRIBUTE = "ee.tuleva.onboarding.admin.StatedMachine";

  @Override
  public String attribute() {
    return ATTRIBUTE;
  }
}
