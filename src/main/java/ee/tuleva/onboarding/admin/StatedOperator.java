package ee.tuleva.onboarding.admin;

public record StatedOperator(String email, String name, String jti) {

  public static final String ATTRIBUTE = "ee.tuleva.onboarding.admin.StatedOperator";
}
