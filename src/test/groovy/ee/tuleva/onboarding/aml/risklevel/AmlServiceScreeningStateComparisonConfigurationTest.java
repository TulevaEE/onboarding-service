package ee.tuleva.onboarding.aml.risklevel;

import static java.time.Duration.ofMillis;
import static java.time.Duration.ofSeconds;
import static java.util.concurrent.TimeUnit.SECONDS;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.time.Clock;
import java.time.Duration;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.Timeout.ThreadMode;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;

class AmlServiceScreeningStateComparisonConfigurationTest {

  private final AmlServiceScreeningStateComparisonConfiguration configuration =
      new AmlServiceScreeningStateComparisonConfiguration();

  @Test
  @Timeout(value = 30, unit = SECONDS, threadMode = ThreadMode.SEPARATE_THREAD)
  void givesUpWithinTheScreeningStateReadTimeoutLongBeforeItsConnectTimeout() throws IOException {
    try (var unresponsiveServer = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
      var properties =
          new AmlServiceProperties(
              "http://127.0.0.1:" + unresponsiveServer.getLocalPort(),
              "test-api-token-of-at-least-thirty-two-characters",
              ofSeconds(60),
              ofSeconds(60),
              ofSeconds(60),
              ofSeconds(60),
              ofSeconds(60),
              ofSeconds(60),
              ofSeconds(60),
              ofSeconds(60),
              ofSeconds(5),
              ofMillis(250));
      var restClient =
          AmlServiceScreeningStateComparisonConfiguration.screeningStateRestClient(
              RestClient.builder(), properties);

      long startedAt = System.nanoTime();
      assertThatThrownBy(
              () ->
                  restClient
                      .post()
                      .uri("/v1/screening-states/persons")
                      .retrieve()
                      .toBodilessEntity())
          .isInstanceOf(ResourceAccessException.class);
      Duration elapsed = Duration.ofNanos(System.nanoTime() - startedAt);

      assertThat(elapsed).isLessThan(ofSeconds(2));
    }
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
            ofSeconds(118),
            ofSeconds(1),
            ofSeconds(2));

    assertThat(
            configuration.amlServiceScreeningStateComparison(
                RestClient.builder(), properties, Clock.systemUTC()))
        .isNotNull();
  }
}
