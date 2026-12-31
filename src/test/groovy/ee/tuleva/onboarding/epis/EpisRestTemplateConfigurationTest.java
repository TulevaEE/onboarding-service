package ee.tuleva.onboarding.epis;

import static ee.tuleva.onboarding.epis.status.EpisStatus.DEGRADED;
import static java.util.concurrent.TimeUnit.MILLISECONDS;
import static java.util.concurrent.TimeUnit.SECONDS;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;
import static org.junit.jupiter.api.Timeout.ThreadMode.SEPARATE_THREAD;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.springframework.http.HttpMethod.GET;
import static org.springframework.http.HttpStatus.FORBIDDEN;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import ee.tuleva.onboarding.auth.TokenExpiryCheck;
import ee.tuleva.onboarding.epis.status.EpisCallMonitor;
import ee.tuleva.onboarding.epis.status.EpisCallTimingInterceptor;
import ee.tuleva.onboarding.error.RestResponseErrorHandler;
import ee.tuleva.onboarding.time.MutableClock;
import io.jsonwebtoken.ExpiredJwtException;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.springframework.boot.restclient.RestTemplateBuilder;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestTemplate;
import tools.jackson.databind.json.JsonMapper;

class EpisRestTemplateConfigurationTest {

  private static final int CONCURRENT_CALLS = 100;
  private static final int ENOUGH_CALLS_TO_JUDGE = 10;
  private static final Duration WAIT_FOR_OTHER_CALLS = Duration.ofSeconds(10);

  private final EpisRestTemplateConfiguration configuration = new EpisRestTemplateConfiguration();
  private final MutableClock clock = new MutableClock();
  private final EpisCallMonitor monitor = new EpisCallMonitor(clock);
  private final EpisCallTimingInterceptor interceptor =
      new EpisCallTimingInterceptor(monitor, clock);
  private final TokenExpiryCheck tokenExpiryCheck = mock(TokenExpiryCheck.class);
  private final EpisExpiredTokenInterceptor expiredTokenInterceptor =
      new EpisExpiredTokenInterceptor(tokenExpiryCheck);
  private final RestResponseErrorHandler errorHandler =
      new RestResponseErrorHandler(JsonMapper.builder().build());

  @Test
  @Timeout(value = 5, unit = SECONDS, threadMode = SEPARATE_THREAD)
  void longRequestTemplateAppliesTheConfiguredReadTimeout() throws IOException {
    RestTemplate restTemplate =
        configuration.episLongRequestRestTemplate(
            new RestTemplateBuilder(), errorHandler, Duration.ofMillis(250));

    try (var unresponsiveServer = unresponsiveServer()) {
      Throwable thrown =
          catchThrowable(() -> restTemplate.getForObject(url(unresponsiveServer), String.class));

      assertThat(thrown).isInstanceOf(ResourceAccessException.class);
    }
  }

  @Test
  @Timeout(value = 5, unit = SECONDS, threadMode = SEPARATE_THREAD)
  void standardTemplateAppliesTheConfiguredReadTimeout() throws IOException {
    RestTemplate restTemplate =
        configuration.episRestTemplate(
            new RestTemplateBuilder(),
            errorHandler,
            Duration.ofMillis(250),
            interceptor,
            expiredTokenInterceptor);

    try (var unresponsiveServer = unresponsiveServer()) {
      Throwable thrown =
          catchThrowable(() -> restTemplate.getForObject(url(unresponsiveServer), String.class));

      assertThat(thrown).isInstanceOf(ResourceAccessException.class);
    }
  }

  @Test
  @Timeout(value = 30, unit = SECONDS, threadMode = SEPARATE_THREAD)
  void standardTemplateRunsOneHundredCallsAtOnce() throws Exception {
    RestTemplate restTemplate =
        configuration.episRestTemplate(
            new RestTemplateBuilder(),
            errorHandler,
            Duration.ofSeconds(5),
            interceptor,
            expiredTokenInterceptor);

    assertThat(callAllAtOnce(restTemplate)).containsOnly("served together");
  }

  @Test
  @Timeout(value = 30, unit = SECONDS, threadMode = SEPARATE_THREAD)
  void longRequestTemplateRunsOneHundredCallsAtOnce() throws Exception {
    RestTemplate restTemplate =
        configuration.episLongRequestRestTemplate(
            new RestTemplateBuilder(), errorHandler, Duration.ofSeconds(5));

    assertThat(callAllAtOnce(restTemplate)).containsOnly("served together");
  }

  @Test
  void standardTemplateReportsATokenThatExpiredDuringTheRequest() {
    RestTemplate restTemplate =
        configuration.episRestTemplate(
            new RestTemplateBuilder(),
            errorHandler,
            Duration.ofSeconds(5),
            interceptor,
            expiredTokenInterceptor);
    MockRestServiceServer.bindTo(restTemplate)
        .build()
        .expect(requestTo("http://epis/account-cash-flow-statement"))
        .andRespond(withStatus(FORBIDDEN).body("{\"errors\":[{}]}"));
    doThrow(new ExpiredJwtException(null, null, "expired"))
        .when(tokenExpiryCheck)
        .rejectExpired("a-token");
    var headers = new HttpHeaders();
    headers.setBearerAuth("a-token");

    Throwable thrown =
        catchThrowable(
            () ->
                restTemplate.exchange(
                    "http://epis/account-cash-flow-statement",
                    GET,
                    new HttpEntity<>(headers),
                    String.class));

    assertThat(thrown).isInstanceOf(ExpiredJwtException.class);
  }

  private List<String> callAllAtOnce(RestTemplate restTemplate) throws Exception {
    var allCallsArrived = new CountDownLatch(CONCURRENT_CALLS);
    HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), CONCURRENT_CALLS);
    try (ExecutorService serverThreads = Executors.newVirtualThreadPerTaskExecutor();
        ExecutorService callers = Executors.newVirtualThreadPerTaskExecutor()) {
      server.setExecutor(serverThreads);
      server.createContext("/", exchange -> answerOnceAllCallsArrive(exchange, allCallsArrived));
      server.start();
      String url = "http://127.0.0.1:" + server.getAddress().getPort() + "/";

      List<Future<String>> responses =
          IntStream.range(0, CONCURRENT_CALLS)
              .mapToObj(call -> callers.submit(() -> restTemplate.getForObject(url, String.class)))
              .toList();
      return responses.stream().map(EpisRestTemplateConfigurationTest::body).toList();
    } finally {
      server.stop(0);
    }
  }

  private static void answerOnceAllCallsArrive(
      HttpExchange exchange, CountDownLatch allCallsArrived) throws IOException {
    allCallsArrived.countDown();
    byte[] body = (awaitOthers(allCallsArrived) ? "served together" : "queued").getBytes();
    exchange.sendResponseHeaders(200, body.length);
    try (var responseBody = exchange.getResponseBody()) {
      responseBody.write(body);
    }
  }

  private static boolean awaitOthers(CountDownLatch allCallsArrived) {
    try {
      return allCallsArrived.await(WAIT_FOR_OTHER_CALLS.toMillis(), MILLISECONDS);
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
      return false;
    }
  }

  private static String body(Future<String> response) {
    try {
      return response.get();
    } catch (Exception e) {
      throw new IllegalStateException(e);
    }
  }

  @Test
  @Timeout(value = 5, unit = SECONDS, threadMode = SEPARATE_THREAD)
  void standardTemplateReportsFailingCallsToTheEpisMonitor() throws IOException {
    RestTemplate restTemplate =
        configuration.episRestTemplate(
            new RestTemplateBuilder(),
            errorHandler,
            Duration.ofSeconds(1),
            interceptor,
            expiredTokenInterceptor);
    HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
    server.createContext("/", exchange -> exchange.sendResponseHeaders(500, -1));
    server.start();
    try {
      String url = "http://127.0.0.1:" + server.getAddress().getPort() + "/";

      IntStream.range(0, ENOUGH_CALLS_TO_JUDGE)
          .forEach(call -> catchThrowable(() -> restTemplate.getForObject(url, String.class)));

      assertThat(monitor.status()).isEqualTo(DEGRADED);
    } finally {
      server.stop(0);
    }
  }

  private ServerSocket unresponsiveServer() throws IOException {
    return new ServerSocket(0, 1, InetAddress.getLoopbackAddress());
  }

  private String url(ServerSocket server) {
    return "http://127.0.0.1:" + server.getLocalPort() + "/";
  }
}
