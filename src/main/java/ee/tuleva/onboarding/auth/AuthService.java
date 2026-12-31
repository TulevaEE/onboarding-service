package ee.tuleva.onboarding.auth;

import static ee.tuleva.onboarding.auth.jwt.TokenType.REFRESH;

import ee.tuleva.onboarding.auth.event.AfterTokenGrantedEvent;
import ee.tuleva.onboarding.auth.jwt.JwtTokenUtil;
import ee.tuleva.onboarding.auth.principal.PrincipalService;
import io.jsonwebtoken.ExpiredJwtException;
import io.jsonwebtoken.JwtException;
import java.time.Clock;
import java.util.List;
import java.util.Objects;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;

@Service
@RequiredArgsConstructor
public class AuthService {
  private final List<AuthProvider> providers;
  private final ApplicationEventPublisher eventPublisher;
  private final JwtTokenUtil jwtTokenUtil;
  private final TokenService tokenService;
  private final PrincipalService principalService;
  private final Clock clock;

  public @Nullable AuthenticationTokens authenticate(
      GrantType grantType, @Nullable String authenticationHash) {

    final var authenticatedPerson =
        providers.stream()
            .filter(it -> it.supports(grantType))
            .map(it -> it.authenticate(authenticationHash))
            .filter(Objects::nonNull)
            .findFirst()
            .map(person -> person.withAuthTime(clock.instant()))
            .orElse(null);

    if (authenticatedPerson == null) {
      return null;
    }

    final var tokens = tokenService.generateTokens(authenticatedPerson);

    eventPublisher.publishEvent(
        new AfterTokenGrantedEvent(this, authenticatedPerson, grantType, tokens));

    return tokens;
  }

  public AuthenticationTokens refreshToken(@Nullable String refreshToken) {
    if (refreshToken == null || refreshToken.isBlank()) {
      throw new InvalidRefreshTokenException("Refresh token missing");
    }

    try {
      requireRefreshType(refreshToken);

      var authenticatedPerson =
          principalService.getFrom(
              jwtTokenUtil.getPersonFromToken(refreshToken),
              jwtTokenUtil.getAttributesFromToken(refreshToken),
              jwtTokenUtil.getRoleFromToken(refreshToken));

      String newAccessToken = tokenService.generateAccessToken(authenticatedPerson);

      return new AuthenticationTokens(newAccessToken, refreshToken);
    } catch (ExpiredJwtException e) {
      throw new ExpiredRefreshJwtException();
    } catch (JwtException e) {
      throw new InvalidRefreshTokenException(
          "Refresh token not verified: reason=" + e.getClass().getSimpleName());
    }
  }

  private void requireRefreshType(String token) {
    var tokenType = jwtTokenUtil.getTypeFromToken(token);
    if (tokenType != REFRESH) {
      throw new InvalidRefreshTokenException("Not a refresh token: tokenType=" + tokenType);
    }
  }
}
