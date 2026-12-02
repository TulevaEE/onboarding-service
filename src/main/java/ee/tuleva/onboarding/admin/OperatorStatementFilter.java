package ee.tuleva.onboarding.admin;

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

  @Override
  protected void doFilterInternal(
      HttpServletRequest request, HttpServletResponse response, FilterChain chain)
      throws ServletException, IOException {
    String statement = request.getHeader(HEADER);
    if (statement == null) {
      chain.doFilter(request, response);
      return;
    }
    var buffered = new BufferedBodyRequest(request);
    try {
      buffered.setAttribute(
          StatedOperator.ATTRIBUTE,
          verifier.verify(
              statement, request.getMethod(), request.getRequestURI(), buffered.body()));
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
}
