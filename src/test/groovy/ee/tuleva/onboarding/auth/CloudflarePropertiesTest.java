package ee.tuleva.onboarding.auth;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.context.properties.source.ConfigurationPropertySources;
import org.springframework.core.env.StandardEnvironment;
import org.springframework.core.env.SystemEnvironmentPropertySource;

class CloudflarePropertiesTest {

  @Test
  void bindsTheWorkerSecretFromTheCloudflareWorkerSecretEnvironmentVariable() {
    assertThat(boundFrom(Map.of("CLOUDFLARE_WORKER_SECRET", "test-worker-secret")))
        .isEqualTo(new CloudflareProperties("test-worker-secret"));
  }

  @Test
  void leavesTheWorkerSecretUnsetWithoutTheEnvironmentVariable() {
    assertThat(boundFrom(Map.of())).isEqualTo(new CloudflareProperties(null));
  }

  private static CloudflareProperties boundFrom(Map<String, Object> environmentVariables) {
    var environment = new StandardEnvironment();
    environment
        .getPropertySources()
        .remove(StandardEnvironment.SYSTEM_ENVIRONMENT_PROPERTY_SOURCE_NAME);
    environment
        .getPropertySources()
        .addFirst(
            new SystemEnvironmentPropertySource(
                StandardEnvironment.SYSTEM_ENVIRONMENT_PROPERTY_SOURCE_NAME, environmentVariables));
    return new Binder(ConfigurationPropertySources.get(environment))
        .bindOrCreate("cloudflare", CloudflareProperties.class);
  }
}
