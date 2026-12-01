package ee.tuleva.onboarding.epis.status;

import static ee.tuleva.onboarding.epis.status.EpisStatus.DEGRADED;
import static ee.tuleva.onboarding.epis.status.EpisStatus.HEALTHY;
import static java.nio.charset.StandardCharsets.UTF_8;
import static java.time.temporal.ChronoUnit.SECONDS;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;
import static org.springframework.http.HttpMethod.GET;
import static org.springframework.http.HttpStatus.BAD_REQUEST;
import static org.springframework.http.HttpStatus.NOT_FOUND;
import static org.springframework.http.HttpStatus.OK;
import static org.springframework.http.HttpStatus.SERVICE_UNAVAILABLE;

import ee.tuleva.onboarding.time.MutableClock;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.SocketTimeoutException;
import java.net.URI;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.http.client.ClientHttpRequestExecution;
import org.springframework.http.client.ClientHttpResponse;
import org.springframework.mock.http.client.MockClientHttpRequest;
import org.springframework.mock.http.client.MockClientHttpResponse;

class EpisCallTimingInterceptorTest {

  private static final int ENOUGH_CALLS_TO_JUDGE = 10;
  private static final String PENSIONIKESKUS_FAILED =
      "{\"errors\":[{\"code\":\"epis.message.exception\",\"message\":\"Failed to send message to HTTP EPIS\"}]}";
  private static final String INVALID_INPUT =
      "{\"errors\":[{\"code\":\"invalid.input\",\"message\":\"Invalid input\"}]}";

  private final MutableClock clock = new MutableClock();
  private final EpisCallMonitor monitor = new EpisCallMonitor(clock);
  private final EpisCallTimingInterceptor interceptor =
      new EpisCallTimingInterceptor(monitor, clock);

  @Test
  void passesTheAnswerOn() throws IOException {
    var answer = new MockClientHttpResponse(new byte[0], OK);

    var response = interceptor.intercept(request(), new byte[0], (request, body) -> answer);

    assertThat(response).isSameAs(answer);
  }

  @Test
  void fastAnswersKeepEpisHealthy() {
    callRepeatedly(answeringAfter(2, OK));

    assertThat(monitor.status()).isEqualTo(HEALTHY);
  }

  @Test
  void slowAnswersMakeEpisDegraded() {
    callRepeatedly(answeringAfter(11, OK));

    assertThat(monitor.status()).isEqualTo(DEGRADED);
  }

  @Test
  void serverErrorsMakeEpisDegraded() {
    callRepeatedly(answeringAfter(1, SERVICE_UNAVAILABLE));

    assertThat(monitor.status()).isEqualTo(DEGRADED);
  }

  @Test
  void clientErrorsKeepEpisHealthy() {
    callRepeatedly(answeringAfter(1, NOT_FOUND));

    assertThat(monitor.status()).isEqualTo(HEALTHY);
  }

  @Test
  void pensionikeskusFailuresThatEpisServiceAnswersAsBadRequestMakeEpisDegraded() {
    callRepeatedly(answeringAfter(1, BAD_REQUEST, PENSIONIKESKUS_FAILED));

    assertThat(monitor.status()).isEqualTo(DEGRADED);
  }

  @Test
  void otherBadRequestsKeepEpisHealthy() {
    callRepeatedly(answeringAfter(1, BAD_REQUEST, INVALID_INPUT));

    assertThat(monitor.status()).isEqualTo(HEALTHY);
  }

  @Test
  void badRequestBodiesStayReadable() throws IOException {
    var response =
        interceptor.intercept(
            request(), new byte[0], answeringAfter(1, BAD_REQUEST, PENSIONIKESKUS_FAILED));

    assertThat(new String(response.getBody().readAllBytes(), UTF_8))
        .isEqualTo(PENSIONIKESKUS_FAILED);
  }

  @Test
  void timeoutsMakeEpisDegraded() {
    ClientHttpRequestExecution timingOut =
        (request, body) -> {
          clock.tick(1, SECONDS);
          throw new SocketTimeoutException();
        };

    IntStream.range(0, ENOUGH_CALLS_TO_JUDGE)
        .forEach(
            call ->
                assertThat(
                        catchThrowable(
                            () -> interceptor.intercept(request(), new byte[0], timingOut)))
                    .isInstanceOf(SocketTimeoutException.class));

    assertThat(monitor.status()).isEqualTo(DEGRADED);
  }

  private ClientHttpRequestExecution answeringAfter(long seconds, HttpStatus status) {
    return answeringAfter(seconds, status, "");
  }

  private ClientHttpRequestExecution answeringAfter(
      long seconds, HttpStatus status, String responseBody) {
    return (request, body) -> {
      clock.tick(seconds, SECONDS);
      return new MockClientHttpResponse(responseBody.getBytes(UTF_8), status);
    };
  }

  private void callRepeatedly(ClientHttpRequestExecution execution) {
    IntStream.range(0, ENOUGH_CALLS_TO_JUDGE).forEach(call -> call(execution));
  }

  private ClientHttpResponse call(ClientHttpRequestExecution execution) {
    try {
      return interceptor.intercept(request(), new byte[0], execution);
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
  }

  private static MockClientHttpRequest request() {
    return new MockClientHttpRequest(
        GET, URI.create("https://epis-service.test/v1/contact-details"));
  }
}
