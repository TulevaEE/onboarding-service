package ee.tuleva.onboarding.admin;

import static jakarta.servlet.http.HttpServletResponse.SC_REQUEST_ENTITY_TOO_LARGE;
import static jakarta.servlet.http.HttpServletResponse.SC_UNAUTHORIZED;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.web.filter.OncePerRequestFilter;

@Slf4j
@RequiredArgsConstructor
class OperatorStatementFilter extends OncePerRequestFilter {

  static final String HEADER = "X-Operator-Statement";

  private final OperatorStatementVerifier verifier;
  private final int maxBodyBytes;

  @Override
  protected void doFilterInternal(
      HttpServletRequest request, HttpServletResponse response, FilterChain chain)
      throws ServletException, IOException {
    String statement = request.getHeader(HEADER);
    if (statement == null) {
      chain.doFilter(request, response);
      return;
    }
    byte[] body = request.getInputStream().readNBytes(maxBodyBytes + 1);
    if (body.length > maxBodyBytes) {
      log.warn(
          "Operator statement request body over the cap: maxBodyBytes={}, method={}, path={}",
          maxBodyBytes,
          request.getMethod(),
          request.getRequestURI());
      response.sendError(SC_REQUEST_ENTITY_TOO_LARGE);
      return;
    }
    var buffered = new BufferedBodyRequest(request, body);
    try {
      var verified = verifier.verify(statement, request.getMethod(), signedPathOf(request), body);
      buffered.setAttribute(verified.attribute(), verified);
    } catch (OperatorStatementRefusedException e) {
      log.warn(
          "Operator statement refused: refusal={}, method={}, path={}",
          e.refusal(),
          request.getMethod(),
          request.getRequestURI());
      response.sendError(SC_UNAUTHORIZED);
      return;
    }
    chain.doFilter(buffered, response);
  }

  private static String signedPathOf(HttpServletRequest request) {
    String query = request.getQueryString();
    return query == null ? request.getRequestURI() : request.getRequestURI() + "?" + query;
  }
}
