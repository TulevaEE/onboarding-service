package ee.tuleva.onboarding.kyc;

import java.time.Instant;
import java.util.Locale;
import java.util.Optional;
import org.jspecify.annotations.Nullable;

public record ResidenceDeclaration(Instant declaredAt, @Nullable String countryCode) {

  public ResidenceDeclaration {
    countryCode =
        countryCode == null || countryCode.isBlank()
            ? null
            : countryCode.strip().toUpperCase(Locale.ROOT);
  }

  Optional<String> country() {
    return Optional.ofNullable(countryCode);
  }
}
