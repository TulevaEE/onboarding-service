package ee.tuleva.onboarding.auth;

import java.util.Arrays;

public enum GrantType {
  ID_CARD,
  MOBILE_ID,
  SMART_ID,
  PARTNER;

  public static final String GRANT_TYPE = "grantType";

  static GrantType fromRequestParameter(String requested) {
    return Arrays.stream(values())
        .filter(grantType -> grantType.name().equalsIgnoreCase(requested))
        .findFirst()
        .orElseThrow(UnsupportedGrantTypeException::new);
  }
}
