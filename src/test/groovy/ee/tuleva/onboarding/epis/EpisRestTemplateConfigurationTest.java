package ee.tuleva.onboarding.epis;

import static java.util.concurrent.TimeUnit.MILLISECONDS;
import static java.util.concurrent.TimeUnit.SECONDS;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import ee.tuleva.onboarding.error.RestResponseErrorHandler;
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
import org.junit.jupiter.api.Timeout.ThreadMode;
import org.springframework.boot.restclient.RestTemplateBuilder;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestTemplate;
import tools.jackson.databind.json.JsonMapper;

class EpisRestTemplateConfigurationTest {

  private static final int CONCURRENT_CALLS = 20;
  private static final Duration WAIT_FOR_OTHER_CALLS = Duration.ofSeconds(2);

  private final EpisRestTemplateConfiguration configuration = new EpisRestTemplateConfiguration();
  private final RestResponseErrorHandler errorHandler =
      new RestResponseErrorHandler(JsonMapper.builder().build());

  @Test
  @Timeout(value = 5, unit = SECONDS, threadMode = ThreadMode.SEPARATE_THREAD)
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
  @Timeout(value = 5, unit = SECONDS, threadMode = ThreadMode.SEPARATE_THREAD)
  void standardTemplateAppliesTheConfiguredReadTimeout() throws IOException {
    RestTemplate restTemplate =
        configuration.episRestTemplate(
            new RestTemplateBuilder(), errorHandler, Duration.ofMillis(250));

    try (var unresponsiveServer = unresponsiveServer()) {
      Throwable thrown =
          catchThrowable(() -> restTemplate.getForObject(url(unresponsiveServer), String.class));

      assertThat(thrown).isInstanceOf(ResourceAccessException.class);
    }
  }

  @Test
  @Timeout(value = 10, unit = SECONDS, threadMode = ThreadMode.SEPARATE_THREAD)
  void standardTemplateRunsTwentyCallsAtOnce() throws Exception {
    RestTemplate restTemplate =
        configuration.episRestTemplate(
            new RestTemplateBuilder(), errorHandler, Duration.ofSeconds(5));

    assertThat(callAllAtOnce(restTemplate)).containsOnly("served together");
  }

  @Test
  @Timeout(value = 10, unit = SECONDS, threadMode = ThreadMode.SEPARATE_THREAD)
  void longRequestTemplateRunsTwentyCallsAtOnce() throws Exception {
    RestTemplate restTemplate =
        configuration.episLongRequestRestTemplate(
            new RestTemplateBuilder(), errorHandler, Duration.ofSeconds(5));

    assertThat(callAllAtOnce(restTemplate)).containsOnly("served together");
  }

  private List<String> callAllAtOnce(RestTemplate restTemplate) throws Exception {
    var allCallsArrived = new CountDownLatch(CONCURRENT_CALLS);
    HttpServer server =
        HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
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

  private ServerSocket unresponsiveServer() throws IOException {
    return new ServerSocket(0, 1, InetAddress.getLoopbackAddress());
  }

  private String url(ServerSocket server) {
    return "http://127.0.0.1:" + server.getLocalPort() + "/";
  }
}
