package ee.tuleva.onboarding.aml.risklevel;

import static java.time.Duration.ofMillis;
import static java.time.Duration.ofSeconds;
import static java.util.concurrent.TimeUnit.SECONDS;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;

import ee.tuleva.onboarding.aml.sanctions.AmlServiceVerdictComparison;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.io.IOException;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.time.Duration;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.Timeout.ThreadMode;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;

class AmlServiceSanctionCheckServiceConfigurationTest {

  private final AmlServiceSanctionCheckServiceConfiguration configuration =
      new AmlServiceSanctionCheckServiceConfiguration();

  @Test
  @Timeout(value = 30, unit = SECONDS, threadMode = ThreadMode.SEPARATE_THREAD)
  void givesUpWithinTheScreeningReadTimeoutLongBeforeTheConnectTimeoutAndDoesNotAskAgain()
      throws IOException {
    try (var unresponsiveServer = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
      var restClient =
          AmlServiceSanctionCheckServiceConfiguration.screeningRestClient(
              RestClient.builder(), properties(unresponsiveServer.getLocalPort()));

      long startedAt = System.nanoTime();
      Throwable failure =
          catchThrowable(
              () -> restClient.post().uri("/v1/screenings/names").retrieve().toBodilessEntity());
      Duration elapsed = Duration.ofNanos(System.nanoTime() - startedAt);

      assertThat(failure).isInstanceOf(ResourceAccessException.class);
      assertThat(elapsed).isLessThan(ofSeconds(2));
      assertThat(AmlServiceSanctionCheckService.neverReachedAmlService(failure)).isFalse();
    }
  }

  @Test
  @Timeout(value = 30, unit = SECONDS, threadMode = ThreadMode.SEPARATE_THREAD)
  void asksAgainWhenTheConnectionIsRefused() throws IOException {
    int closedPort;
    try (var server = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
      closedPort = server.getLocalPort();
    }
    var restClient =
        AmlServiceSanctionCheckServiceConfiguration.screeningRestClient(
            RestClient.builder(), properties(closedPort));

    Throwable failure =
        catchThrowable(
            () -> restClient.post().uri("/v1/screenings/names").retrieve().toBodilessEntity());

    assertThat(failure).isInstanceOf(ResourceAccessException.class);
    assertThat(AmlServiceSanctionCheckService.neverReachedAmlService(failure)).isTrue();
  }

  private static AmlServiceProperties properties(int port) {
    return new AmlServiceProperties(
        "http://127.0.0.1:" + port,
        "test-api-token-of-at-least-thirty-two-characters",
        ofSeconds(60),
        ofSeconds(60),
        ofSeconds(60),
        ofSeconds(60),
        ofSeconds(60),
        ofSeconds(60),
        ofSeconds(5),
        ofMillis(250));
  }

  @Test
  void startsWithoutAnApiToken() {
    var properties =
        new AmlServiceProperties(
            "https://aml-service.test",
            "",
            ofSeconds(5),
            ofSeconds(60),
            ofSeconds(1),
            ofSeconds(2),
            ofSeconds(1),
            ofSeconds(3),
            ofSeconds(5),
            ofSeconds(118));

    assertThat(
            configuration.amlServiceSanctionCheckService(
                RestClient.builder(),
                properties,
                new AmlServiceVerdictComparison(new SimpleMeterRegistry())))
        .isNotNull();
  }
}
