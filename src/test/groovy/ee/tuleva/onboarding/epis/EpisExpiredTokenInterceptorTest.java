package ee.tuleva.onboarding.epis;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.springframework.http.HttpMethod.GET;
import static org.springframework.http.HttpMethod.POST;
import static org.springframework.http.HttpStatus.FORBIDDEN;
import static org.springframework.http.HttpStatus.OK;

import ee.tuleva.onboarding.auth.TokenExpiryCheck;
import io.jsonwebtoken.ExpiredJwtException;
import java.io.IOException;
import java.net.URI;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.client.ClientHttpResponse;
import org.springframework.mock.http.client.MockClientHttpRequest;
import org.springframework.mock.http.client.MockClientHttpResponse;

class EpisExpiredTokenInterceptorTest {

  private static final String TOKEN = "a-token";

  private final TokenExpiryCheck tokenExpiryCheck = mock(TokenExpiryCheck.class);
  private final EpisExpiredTokenInterceptor interceptor =
      new EpisExpiredTokenInterceptor(tokenExpiryCheck);

  @Test
  void aReadRefusedBecauseTheTokenExpiredMeanwhileFailsAsAnExpiredToken() {
    tokenHasExpired();
    var refusal = new MockClientHttpResponse(new byte[0], FORBIDDEN);

    assertThatThrownBy(() -> call(GET, refusal)).isInstanceOf(ExpiredJwtException.class);
  }

  @Test
  void aReadRefusedWithAValidTokenIsPassedOn() throws IOException {
    var refusal = new MockClientHttpResponse(new byte[0], FORBIDDEN);

    assertThat(call(GET, refusal)).isSameAs(refusal);
    verify(tokenExpiryCheck).rejectExpired(TOKEN);
  }

  @Test
  void aReadAnsweredJustBeforeTheTokenExpiredIsPassedOn() throws IOException {
    var answer = new MockClientHttpResponse(new byte[0], OK);

    assertThat(call(GET, answer)).isSameAs(answer);
    verify(tokenExpiryCheck, never()).rejectExpired(any());
  }

  @Test
  void aRefusedWriteIsPassedOnSoThatNoClientRepeatsIt() throws IOException {
    var refusal = new MockClientHttpResponse(new byte[0], FORBIDDEN);

    assertThat(call(POST, refusal)).isSameAs(refusal);
    verify(tokenExpiryCheck, never()).rejectExpired(any());
  }

  private void tokenHasExpired() {
    doThrow(new ExpiredJwtException(null, null, "expired"))
        .when(tokenExpiryCheck)
        .rejectExpired(TOKEN);
  }

  private ClientHttpResponse call(HttpMethod method, ClientHttpResponse answer) throws IOException {
    var request = new MockClientHttpRequest(method, URI.create("http://epis/account-statement"));
    request.getHeaders().setBearerAuth(TOKEN);
    return interceptor.intercept(request, new byte[0], (ignoredRequest, body) -> answer);
  }
}
