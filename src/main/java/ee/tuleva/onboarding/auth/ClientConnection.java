package ee.tuleva.onboarding.auth;

import static org.springframework.http.HttpHeaders.USER_AGENT;

import jakarta.servlet.http.HttpServletRequest;
import java.net.InetAddress;
import java.util.Optional;
import java.util.regex.Pattern;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;
import org.springframework.web.context.request.RequestAttributes;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

@Slf4j
@Component
@RequiredArgsConstructor
public class ClientConnection {

  private static final String WORKER_SECRET_HEADER = "X-Tuleva-Worker-Secret";
  private static final String VISITOR_ADDRESS_HEADER = "X-Tuleva-Client-IP";
  private static final String VISITOR_COUNTRY_HEADER = "X-Tuleva-Client-Country";
  private static final Pattern CLOUDFLARE_COUNTRY_CODE = Pattern.compile("[A-Z0-9]{2}");
  private static final int MAX_USER_AGENT_LENGTH = 200;
  private static final ClientOrigin OUTSIDE_OF_A_REQUEST = new ClientOrigin(null, null, null);

  private final CloudflareProperties cloudflare;

  public ClientOrigin origin() {
    return currentRequest().map(this::originOf).orElse(OUTSIDE_OF_A_REQUEST);
  }

  private ClientOrigin originOf(HttpServletRequest request) {
    if (cameThroughOurWorker(request)) {
      return new ClientOrigin(
          visitorAddress(request).orElse(null),
          visitorCountry(request).orElse(null),
          userAgent(request).orElse(null));
    }
    return new ClientOrigin(
        connectingAddress(request).orElse(null), null, userAgent(request).orElse(null));
  }

  private boolean cameThroughOurWorker(HttpServletRequest request) {
    @Nullable String presentedSecret = request.getHeader(WORKER_SECRET_HEADER);
    if (presentedSecret == null || !cloudflare.hasWorkerSecret()) {
      return false;
    }
    if (cloudflare.isWorkerSecret(presentedSecret)) {
      return true;
    }
    log.warn("Worker secret mismatch: path={}", request.getRequestURI());
    return false;
  }

  private static Optional<String> visitorAddress(HttpServletRequest request) {
    return Optional.ofNullable(request.getHeader(VISITOR_ADDRESS_HEADER))
        .filter(ClientConnection::isIpLiteral);
  }

  private static boolean isIpLiteral(String address) {
    try {
      InetAddress.ofLiteral(address);
      return true;
    } catch (IllegalArgumentException notAnIpLiteral) {
      return false;
    }
  }

  private static Optional<String> visitorCountry(HttpServletRequest request) {
    return Optional.ofNullable(request.getHeader(VISITOR_COUNTRY_HEADER))
        .filter(country -> CLOUDFLARE_COUNTRY_CODE.matcher(country).matches());
  }

  private static Optional<String> connectingAddress(HttpServletRequest request) {
    return Optional.ofNullable(request.getRemoteAddr()).filter(address -> !address.isBlank());
  }

  private static Optional<String> userAgent(HttpServletRequest request) {
    return Optional.ofNullable(request.getHeader(USER_AGENT))
        .filter(userAgent -> !userAgent.isBlank())
        .map(ClientConnection::truncated);
  }

  private static String truncated(String userAgent) {
    return userAgent.length() <= MAX_USER_AGENT_LENGTH
        ? userAgent
        : userAgent.substring(0, MAX_USER_AGENT_LENGTH);
  }

  private static Optional<HttpServletRequest> currentRequest() {
    @Nullable RequestAttributes attributes = RequestContextHolder.getRequestAttributes();
    if (attributes instanceof ServletRequestAttributes servletAttributes) {
      return Optional.of(servletAttributes.getRequest());
    }
    return Optional.empty();
  }
}
