package ee.tuleva.onboarding.auth.partner;

import io.jsonwebtoken.Claims;
import io.jsonwebtoken.ExpiredJwtException;
import io.jsonwebtoken.Jws;
import io.jsonwebtoken.JwtException;
import io.jsonwebtoken.JwtParser;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import lombok.extern.slf4j.Slf4j;

@Slf4j
public class CompositeJwtParser {

  private final List<JwtParser> parsers = new ArrayList<>();

  public CompositeJwtParser(JwtParser... parsers) {
    Collections.addAll(this.parsers, parsers);
  }

  public Jws<Claims> parseSignedClaims(String token) throws JwtException {
    List<JwtException> failures = new ArrayList<>();
    for (JwtParser parser : parsers) {
      try {
        return parser.parseSignedClaims(token);
      } catch (JwtException e) {
        log.debug("JWT parser failed: reason={}", e.toString());
        failures.add(e);
      }
    }
    if (failures.isEmpty()) {
      throw new IllegalArgumentException("No parser available or token missing");
    }
    JwtException primary =
        failures.stream()
            .filter(ExpiredJwtException.class::isInstance)
            .findFirst()
            .orElse(failures.getFirst());
    failures.stream().filter(failure -> failure != primary).forEach(primary::addSuppressed);
    throw primary;
  }
}
