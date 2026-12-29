package ee.tuleva.onboarding.epis;

import static org.springframework.http.HttpHeaders.AUTHORIZATION;
import static org.springframework.http.HttpMethod.GET;
import static org.springframework.http.HttpStatus.FORBIDDEN;

import ee.tuleva.onboarding.auth.TokenExpiryCheck;
import io.jsonwebtoken.ExpiredJwtException;
import java.io.IOException;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpRequest;
import org.springframework.http.client.ClientHttpRequestExecution;
import org.springframework.http.client.ClientHttpRequestInterceptor;
import org.springframework.http.client.ClientHttpResponse;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
class EpisExpiredTokenInterceptor implements ClientHttpRequestInterceptor {

  private static final String BEARER_PREFIX = "Bearer ";

  private final TokenExpiryCheck tokenExpiryCheck;

  @Override
  public ClientHttpResponse intercept(
      HttpRequest request, byte[] body, ClientHttpRequestExecution execution) throws IOException {
    ClientHttpResponse response = execution.execute(request, body);
    if (isRefusedRead(request, response)) {
      rejectExpiredToken(request, response);
    }
    return response;
  }

  private static boolean isRefusedRead(HttpRequest request, ClientHttpResponse response)
      throws IOException {
    return GET.equals(request.getMethod()) && response.getStatusCode().isSameCodeAs(FORBIDDEN);
  }

  private void rejectExpiredToken(HttpRequest request, ClientHttpResponse response) {
    String authorization = request.getHeaders().getFirst(AUTHORIZATION);
    if (authorization == null) {
      return;
    }
    try {
      tokenExpiryCheck.rejectExpired(authorization.substring(BEARER_PREFIX.length()));
    } catch (ExpiredJwtException e) {
      response.close();
      throw e;
    }
  }
}
