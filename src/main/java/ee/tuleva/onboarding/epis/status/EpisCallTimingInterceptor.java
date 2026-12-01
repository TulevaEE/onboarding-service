package ee.tuleva.onboarding.epis.status;

import static ee.tuleva.onboarding.epis.status.EpisCallOutcome.FAILED;
import static ee.tuleva.onboarding.epis.status.EpisCallOutcome.SUCCEEDED;
import static java.nio.charset.StandardCharsets.UTF_8;
import static org.springframework.http.HttpStatus.BAD_REQUEST;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpRequest;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.client.ClientHttpRequestExecution;
import org.springframework.http.client.ClientHttpRequestInterceptor;
import org.springframework.http.client.ClientHttpResponse;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
public class EpisCallTimingInterceptor implements ClientHttpRequestInterceptor {

  private static final String EPIS_SERVICE_GOT_NO_ANSWER_FROM_PENSIONIKESKUS =
      "epis.message.exception";

  private final EpisCallMonitor monitor;
  private final Clock clock;

  @Override
  public ClientHttpResponse intercept(
      HttpRequest request, byte[] body, ClientHttpRequestExecution execution) throws IOException {
    Instant start = clock.instant();
    try {
      ClientHttpResponse response = readable(execution.execute(request, body));
      monitor.record(since(start), outcomeOf(response));
      return response;
    } catch (IOException e) {
      monitor.record(since(start), FAILED);
      throw e;
    }
  }

  private Duration since(Instant start) {
    return Duration.between(start, clock.instant());
  }

  private static ClientHttpResponse readable(ClientHttpResponse response) throws IOException {
    return response.getStatusCode().isSameCodeAs(BAD_REQUEST)
        ? new ReadBadRequest(response)
        : response;
  }

  private static EpisCallOutcome outcomeOf(ClientHttpResponse response) throws IOException {
    if (response.getStatusCode().is5xxServerError()) {
      return FAILED;
    }
    if (response instanceof ReadBadRequest badRequest
        && badRequest.saysEpisServiceGotNoAnswerFromPensionikeskus()) {
      return FAILED;
    }
    return SUCCEEDED;
  }

  private static final class ReadBadRequest implements ClientHttpResponse {

    private final ClientHttpResponse response;
    private final byte[] body;

    private ReadBadRequest(ClientHttpResponse response) throws IOException {
      this.response = response;
      try (InputStream responseBody = response.getBody()) {
        this.body = responseBody.readAllBytes();
      }
    }

    private boolean saysEpisServiceGotNoAnswerFromPensionikeskus() throws IOException {
      return getStatusCode().isSameCodeAs(BAD_REQUEST)
          && new String(body, UTF_8).contains(EPIS_SERVICE_GOT_NO_ANSWER_FROM_PENSIONIKESKUS);
    }

    @Override
    public HttpStatusCode getStatusCode() throws IOException {
      return response.getStatusCode();
    }

    @Override
    public String getStatusText() throws IOException {
      return response.getStatusText();
    }

    @Override
    public HttpHeaders getHeaders() {
      return response.getHeaders();
    }

    @Override
    public InputStream getBody() {
      return new ByteArrayInputStream(body);
    }

    @Override
    public void close() {
      response.close();
    }
  }
}
