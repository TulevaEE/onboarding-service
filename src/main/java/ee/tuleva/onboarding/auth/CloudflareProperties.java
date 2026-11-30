package ee.tuleva.onboarding.auth;

import static java.nio.charset.StandardCharsets.UTF_8;

import java.security.MessageDigest;
import java.util.Optional;
import org.jspecify.annotations.Nullable;
import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties("cloudflare")
public record CloudflareProperties(@Nullable String workerSecret) {

  boolean hasWorkerSecret() {
    return configuredWorkerSecret().isPresent();
  }

  boolean isWorkerSecret(String presented) {
    return configuredWorkerSecret()
        .map(secret -> MessageDigest.isEqual(secret.getBytes(UTF_8), presented.getBytes(UTF_8)))
        .orElse(false);
  }

  private Optional<String> configuredWorkerSecret() {
    return Optional.ofNullable(workerSecret).map(String::strip).filter(secret -> !secret.isEmpty());
  }
}
