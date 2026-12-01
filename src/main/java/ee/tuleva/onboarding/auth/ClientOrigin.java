package ee.tuleva.onboarding.auth;

import org.jspecify.annotations.Nullable;

public record ClientOrigin(
    @Nullable String ipAddress, @Nullable String country, @Nullable String userAgent) {

  public static final ClientOrigin UNKNOWN = new ClientOrigin(null, null, null);
}
