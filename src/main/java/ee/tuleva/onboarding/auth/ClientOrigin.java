package ee.tuleva.onboarding.auth;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import org.jspecify.annotations.Nullable;

@JsonIgnoreProperties(ignoreUnknown = true)
public record ClientOrigin(
    @Nullable String ipAddress, @Nullable String country, @Nullable String userAgent) {

  public static final ClientOrigin UNKNOWN = new ClientOrigin(null, null, null);

  private static final String CLOUDFLARE_COUNTRY_UNKNOWN = "XX";
  private static final String CLOUDFLARE_TOR_NETWORK = "T1";
  private static final Set<String> CLOUDFLARE_CODES_PLACING_NO_COUNTRY =
      Set.of(CLOUDFLARE_COUNTRY_UNKNOWN, CLOUDFLARE_TOR_NETWORK);

  public Optional<String> knownCountry() {
    return Optional.ofNullable(country)
        .map(code -> code.strip().toUpperCase(Locale.ROOT))
        .filter(code -> !code.isEmpty())
        .filter(code -> !CLOUDFLARE_CODES_PLACING_NO_COUNTRY.contains(code));
  }
}
