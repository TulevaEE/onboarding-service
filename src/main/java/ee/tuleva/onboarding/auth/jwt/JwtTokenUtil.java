package ee.tuleva.onboarding.auth.jwt;

import static ee.tuleva.onboarding.auth.authority.Authority.PARTNER;
import static ee.tuleva.onboarding.auth.authority.Authority.SERVICE;
import static ee.tuleva.onboarding.auth.jwt.CustomClaims.*;
import static ee.tuleva.onboarding.auth.jwt.TokenType.*;
import static ee.tuleva.onboarding.auth.role.RoleType.*;
import static java.time.temporal.ChronoUnit.HOURS;
import static java.time.temporal.ChronoUnit.MINUTES;
import static java.util.Comparator.comparing;

import ee.tuleva.onboarding.auth.ServiceTokenProvider;
import ee.tuleva.onboarding.auth.TokenExpiryCheck;
import ee.tuleva.onboarding.auth.partner.CompositeJwtParser;
import ee.tuleva.onboarding.auth.principal.AuthenticatedPerson;
import ee.tuleva.onboarding.auth.principal.Person;
import ee.tuleva.onboarding.auth.principal.PersonImpl;
import ee.tuleva.onboarding.auth.role.Role;
import io.jsonwebtoken.Claims;
import io.jsonwebtoken.JwtParser;
import io.jsonwebtoken.Jwts;
import java.security.Key;
import java.security.KeyStore;
import java.security.PublicKey;
import java.security.cert.Certificate;
import java.time.Clock;
import java.time.Duration;
import java.util.Collection;
import java.util.Collections;
import java.util.Date;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;
import lombok.SneakyThrows;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.Resource;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.stereotype.Component;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

@Component
public class JwtTokenUtil implements ServiceTokenProvider, TokenExpiryCheck {

  private static final JsonMapper JSON_MAPPER = JsonMapper.builder().build();

  private static final String SIGNING_KEY_ALIAS = "jwt";

  private final Duration ACCESS_TOKEN_VALIDITY = Duration.of(30, MINUTES);
  private final Duration REFRESH_TOKEN_VALIDITY = Duration.of(4, HOURS);
  private final Key signingKey;
  private final CompositeJwtParser jwtParser;
  private final Clock clock;

  @SneakyThrows
  public JwtTokenUtil(
      @Value("${jwt.keystore}") Resource keystoreResource,
      @Value("${jwt.keystore-password}") char[] keystorePassword,
      @Value("${partner.issuer}") String partnerIssuer,
      @Value("${partner.clientId}") String partnerClientId,
      PublicKey partnerPublicKey1,
      PublicKey partnerPublicKey2,
      Clock clock) {
    this.clock = clock;
    KeyStore keystore = KeyStore.getInstance("PKCS12");
    keystore.load(keystoreResource.getInputStream(), keystorePassword);
    this.signingKey = keystore.getKey(SIGNING_KEY_ALIAS, keystorePassword);

    Stream<JwtParser> ourParsers =
        verificationKeys(keystore).stream()
            .map(
                ourPublicKey ->
                    Jwts.parser()
                        .verifyWith(ourPublicKey)
                        .clock(() -> Date.from(clock.instant()))
                        .build());
    Stream<JwtParser> partnerParsers =
        Stream.of(
            Jwts.parser()
                .verifyWith(partnerPublicKey1)
                .requireIssuer(partnerIssuer)
                .require(CLIENT_ID.value, partnerClientId)
                .require(TOKEN_TYPE.value, HANDOVER.name())
                .clock(() -> Date.from(clock.instant()))
                .build(),
            Jwts.parser()
                .verifyWith(partnerPublicKey2)
                .requireIssuer(partnerIssuer)
                .require(CLIENT_ID.value, partnerClientId)
                .require(TOKEN_TYPE.value, HANDOVER.name())
                .clock(() -> Date.from(clock.instant()))
                .build());
    this.jwtParser =
        new CompositeJwtParser(Stream.concat(ourParsers, partnerParsers).toArray(JwtParser[]::new));
  }

  @SneakyThrows
  private static List<PublicKey> verificationKeys(KeyStore keystore) {
    return Collections.list(keystore.aliases()).stream()
        .sorted(comparing(alias -> !SIGNING_KEY_ALIAS.equals(alias)))
        .map(alias -> certificate(keystore, alias).getPublicKey())
        .toList();
  }

  @SneakyThrows
  private static Certificate certificate(KeyStore keystore, String alias) {
    return keystore.getCertificate(alias);
  }

  public Person getPersonFromToken(String token) {
    final var claims = getAllClaimsFromToken(token);
    final var personalCode = claims.getSubject();
    final String firstName = FIRST_NAME.stringFrom(claims);
    final String lastName = LAST_NAME.stringFrom(claims);
    return PersonImpl.builder()
        .personalCode(personalCode)
        .firstName(firstName)
        .lastName(lastName)
        .build();
  }

  private Claims getAllClaimsFromToken(String token) {
    // When token is expired, this throws ExpiredJwtException, which is handled in
    // ErrorHandlingControllerAdvice
    return jwtParser.parseSignedClaims(token).getPayload();
  }

  public String generateAccessToken(
      AuthenticatedPerson person, Collection<? extends GrantedAuthority> authorities) {
    return Jwts.builder()
        .claims(personClaims(person, authorities, ACCESS))
        .subject(person.getPersonalCode())
        .issuedAt(Date.from(clock.instant()))
        .expiration(Date.from(clock.instant().plus(ACCESS_TOKEN_VALIDITY)))
        .signWith(signingKey)
        .compact();
  }

  public String generateRefreshToken(
      AuthenticatedPerson person, Collection<? extends GrantedAuthority> authorities) {
    return Jwts.builder()
        .claims(personClaims(person, authorities, REFRESH))
        .subject(person.getPersonalCode())
        .issuedAt(Date.from(clock.instant()))
        .expiration(Date.from(clock.instant().plus(REFRESH_TOKEN_VALIDITY)))
        .signWith(signingKey)
        .compact();
  }

  private Map<String, Object> personClaims(
      AuthenticatedPerson person,
      Collection<? extends GrantedAuthority> authorities,
      TokenType tokenType) {
    return Map.of(
        TOKEN_TYPE.value, tokenType,
        FIRST_NAME.value, person.getFirstName(),
        LAST_NAME.value, person.getLastName(),
        ATTRIBUTES.value, person.getAttributes(),
        AUTHORITIES.value, authorities.stream().map(GrantedAuthority::getAuthority).toList(),
        ROLE.value, JSON_MAPPER.convertValue(person.getRole(), Map.class));
  }

  @Override
  public String generateServiceToken() {
    return Jwts.builder()
        .claim(TOKEN_TYPE.value, ACCESS)
        .claim(AUTHORITIES.value, List.of(SERVICE))
        .subject("onboarding-service")
        .issuedAt(Date.from(clock.instant()))
        .expiration(Date.from(clock.instant().plus(ACCESS_TOKEN_VALIDITY)))
        .signWith(signingKey)
        .compact();
  }

  @Override
  public void rejectExpired(String jwtToken) {
    getAllClaimsFromToken(jwtToken);
  }

  public Role getRoleFromToken(String jwtToken) {
    Claims claims = getAllClaimsFromToken(jwtToken);
    return JSON_MAPPER.convertValue(ROLE.rawFrom(claims), Role.class);
  }

  public Map<String, String> getAttributesFromToken(String jwtToken) {
    return JSON_MAPPER.convertValue(
        ATTRIBUTES.rawFrom(getAllClaimsFromToken(jwtToken)), new TypeReference<>() {});
  }

  public List<String> getAuthorities(String jwtToken) {
    if (HANDOVER.equals(getTypeFromToken(jwtToken))) {
      return List.of(PARTNER);
    }
    List<String> authorities =
        JSON_MAPPER.convertValue(
            AUTHORITIES.rawFrom(getAllClaimsFromToken(jwtToken)), new TypeReference<>() {});
    return authorities != null ? authorities : List.of();
  }

  public TokenType getTypeFromToken(String jwtToken) {
    return TokenType.valueOf(TOKEN_TYPE.stringFrom(getAllClaimsFromToken(jwtToken)));
  }

  public static Map<String, String> getExpiredTokenErrorResponse() {
    return Map.of(
        "error", "TOKEN_EXPIRED",
        "error_description", "The token is expired.");
  }
}
