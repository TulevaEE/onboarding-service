package ee.tuleva.onboarding.auth.jwt

import ee.tuleva.onboarding.auth.KeyStoreFixture
import ee.tuleva.onboarding.auth.partner.PartnerPublicKeyConfiguration
import ee.tuleva.onboarding.auth.principal.AuthenticatedPerson
import ee.tuleva.onboarding.auth.principal.Person
import ee.tuleva.onboarding.auth.role.Role
import io.jsonwebtoken.ExpiredJwtException
import io.jsonwebtoken.JwtException
import io.jsonwebtoken.Jwts
import org.springframework.core.io.ClassPathResource
import org.springframework.security.core.GrantedAuthority
import org.springframework.security.core.authority.SimpleGrantedAuthority
import spock.lang.Specification

import java.security.PublicKey
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.ZoneId

import static ee.tuleva.onboarding.auth.jwt.TokenType.ACCESS
import static ee.tuleva.onboarding.auth.jwt.TokenType.HANDOVER
import static ee.tuleva.onboarding.auth.jwt.TokenType.REFRESH
import static ee.tuleva.onboarding.auth.role.RoleType.*
import static java.time.temporal.ChronoUnit.HOURS

class JwtTokenUtilSpec extends Specification {

  PartnerPublicKeyConfiguration partnerPublicKeyConfiguration = new PartnerPublicKeyConfiguration()
  PublicKey partnerPublicKey =
      partnerPublicKeyConfiguration.partnerPublicKey1(new ClassPathResource("test-partner-public-key.pem"))
  Clock clock = Clock.fixed(Instant.EPOCH, ZoneId.of("UTC"))

  JwtTokenUtil jwtTokenUtil = new JwtTokenUtil(
      new ClassPathResource("test-jwt-keystore.p12"),
      "Kalamaja123".toCharArray(),
      "PARTNER AS",
      "TULEVA",
      partnerPublicKey,
      partnerPublicKey,
      clock)

  def "generates service token"() {
    when:
    String token = jwtTokenUtil.generateServiceToken()
    then:
    token == "eyJhbGciOiJSUzI1NiJ9.eyJ0b2tlblR5cGUiOiJBQ0NFU1MiLCJhdXRob3JpdGllcyI6WyJTRVJWSUNFIl0sInN1YiI6Im9uYm9hcmRpbmctc2VydmljZSIsImlhdCI6MCwiZXhwIjoxODAwfQ.O5zwOqkAfeRxi5WNvabdc_oNawRzHs7AjC9pdxdU3p0WtOd7KxqdgxryNFK3GHhkRgRIi7V7lCcHBRrrsIlRFCa78C3Q-2D6rXucpcqtvDCG1kNSyOK_OkCpdvmONjNrPYlDZY5KIc-0KB7I9uFf_qssm1qoha094hAXnUFzEQpHll2zZtgMiVIGGF-rnBdupP6KtS5X8t9JSFliiZxFTSUf15QwNv25YJEIbgPnUA4C9UrdQyUU2bSKU8eUHzHHUuabN6YAzTgS0Kw46WyaAe4ucP2hXkYzS1Xeg2dTEG-re49fSNaHq-5QiLHrfl45ztp6ZzjiGH18ix9pW2jCdA"
  }

  def "generates user token"() {
    given:
    AuthenticatedPerson person = AuthenticatedPerson.builder()
        .firstName("Peeter")
        .lastName("Meeter")
        .personalCode("38812121215")
        .role(new Role(PERSON, "38812121215", "Peeter Meeter"))
        .build()
    List<GrantedAuthority> authorities = [new SimpleGrantedAuthority("USER")]
    when:
    String token = jwtTokenUtil.generateAccessToken(person, authorities)
    Person parsed = jwtTokenUtil.getPersonFromToken(token)
    TokenType tokenType = jwtTokenUtil.getTypeFromToken(token)

    then:
    parsed.personalCode == "38812121215"
    parsed.firstName == "Peeter"
    parsed.lastName == "Meeter"
    tokenType == ACCESS
  }

  def "generates refresh token"() {
    given:
        AuthenticatedPerson person = AuthenticatedPerson.builder()
            .firstName("Peeter")
            .lastName("Meeter")
            .personalCode("38812121215")
            .role(new Role(PERSON, "38812121215", "Peeter Meeter"))
            .build()
        List<GrantedAuthority> authorities = [new SimpleGrantedAuthority("USER")]

    when:
        String token = jwtTokenUtil.generateRefreshToken(person, authorities)
        Person parsed = jwtTokenUtil.getPersonFromToken(token)
        TokenType tokenType = jwtTokenUtil.getTypeFromToken(token)

    then:
        parsed.personalCode == "38812121215"
        parsed.firstName == "Peeter"
        parsed.lastName == "Meeter"
        tokenType == REFRESH
  }

  def "extracts attributes and authorities from token"() {
    given:
        AuthenticatedPerson person = AuthenticatedPerson.builder()
            .firstName("Peeter")
            .lastName("Meeter")
            .personalCode("38812121215")
            .role(new Role(PERSON, "38812121215", "Peeter Meeter"))
            .attributes(Map.of("email", "peeter@meeter.com"))
            .build()
        List<GrantedAuthority> authorities = [new SimpleGrantedAuthority("USER")]

    when:
        String token = jwtTokenUtil.generateAccessToken(person, authorities)
        Map<String, String> attributes = jwtTokenUtil.getAttributesFromToken(token)
        List<String> extractedAuthorities = jwtTokenUtil.getAuthorities(token)

    then:
        attributes.get("email") == "peeter@meeter.com"
        extractedAuthorities == ["USER"]
  }

  def "includes role person as sub-object in access token"() {
    given:
        AuthenticatedPerson person = AuthenticatedPerson.builder()
            .firstName("Peeter")
            .lastName("Meeter")
            .personalCode("38812121215")
            .role(new Role(PERSON, "38812121215", "Peeter Meeter"))
            .build()
        List<GrantedAuthority> authorities = [new SimpleGrantedAuthority("USER")]

    when:
        String token = jwtTokenUtil.generateAccessToken(person, authorities)
        Role role = jwtTokenUtil.getRoleFromToken(token)

    then:
        role.type == PERSON
        role.code == "38812121215"
  }

  def "includes role company as sub-object in access token"() {
    given:
        AuthenticatedPerson person = AuthenticatedPerson.builder()
            .firstName("Peeter")
            .lastName("Meeter")
            .personalCode("38812121215")
            .role(new Role(LEGAL_ENTITY, "12345678", "Test Company"))
            .build()
        List<GrantedAuthority> authorities = [new SimpleGrantedAuthority("USER")]

    when:
        String token = jwtTokenUtil.generateAccessToken(person, authorities)
        Role role = jwtTokenUtil.getRoleFromToken(token)

    then:
        role.type == LEGAL_ENTITY
        role.code == "12345678"
  }

  def "includes role in refresh token"() {
    given:
        AuthenticatedPerson person = AuthenticatedPerson.builder()
            .firstName("Peeter")
            .lastName("Meeter")
            .personalCode("38812121215")
            .role(new Role(LEGAL_ENTITY, "12345678", "Test Company"))
            .build()
        List<GrantedAuthority> authorities = [new SimpleGrantedAuthority("USER")]

    when:
        String token = jwtTokenUtil.generateRefreshToken(person, authorities)
        Role role = jwtTokenUtil.getRoleFromToken(token)

    then:
        role.type == LEGAL_ENTITY
        role.code == "12345678"
  }

  def "handles expired token"() {
    given:
        AuthenticatedPerson person = AuthenticatedPerson.builder()
            .firstName("Peeter")
            .lastName("Meeter")
            .personalCode("38812121215")
            .role(new Role(PERSON, "38812121215", "Peeter Meeter"))
            .build()
        List<GrantedAuthority> authorities = [new SimpleGrantedAuthority("USER")]
        Clock pastClock = Clock.fixed(Instant.EPOCH.minus(2, HOURS), ZoneId.of("UTC"))
        JwtTokenUtil pastJwtTokenUtil = new JwtTokenUtil(
            new ClassPathResource("test-jwt-keystore.p12"),
            "Kalamaja123".toCharArray(),
            "PARTNER AS",
            "TULEVA",
            partnerPublicKey,
            partnerPublicKey,
            pastClock)

        String token = pastJwtTokenUtil.generateAccessToken(person, authorities)

    when:
        jwtTokenUtil.getPersonFromToken(token)

    then:
        thrown(ExpiredJwtException)

    when:
        jwtTokenUtil.rejectExpired(token)

    then:
        thrown(ExpiredJwtException)

    when:
        pastJwtTokenUtil.rejectExpired(token)

    then:
        noExceptionThrown()
  }

  def "falls back to the second partner public key when the first one does not verify the signature"() {
    given:
    JwtTokenUtil jwtTokenUtilWithTwoPartnerKeys = new JwtTokenUtil(
        new ClassPathResource("test-jwt-keystore.p12"),
        "Kalamaja123".toCharArray(),
        "PARTNER AS",
        "TULEVA",
        partnerPublicKey,
        KeyStoreFixture.partnerKeyPair.public,
        clock)
    String token = Jwts.builder()
        .subject("38812121215")
        .signWith(KeyStoreFixture.partnerKeyPair.private)
        .expiration(Date.from(clock.instant().plus(1, HOURS)))
        .claim("firstName", "Peeter")
        .claim("lastName", "Meeter")
        .claim("iss", "PARTNER AS")
        .claim("cid", "TULEVA")
        .claim("tokenType", "HANDOVER")
        .compact()

    when:
    Person parsed = jwtTokenUtilWithTwoPartnerKeys.getPersonFromToken(token)
    TokenType tokenType = jwtTokenUtilWithTwoPartnerKeys.getTypeFromToken(token)

    then:
    parsed.personalCode == "38812121215"
    parsed.firstName == "Peeter"
    parsed.lastName == "Meeter"
    tokenType == HANDOVER
  }

  def "signs tokens with an EC P-384 key as ES384"() {
    given:
    def signingKeyPair = KeyStoreFixture.ecP384KeyPair()
    JwtTokenUtil util = jwtTokenUtilWith(KeyStoreFixture.keyStore(jwt: signingKeyPair))

    when:
    String token = util.generateAccessToken(samplePerson(), [new SimpleGrantedAuthority("USER")])

    then:
    Jwts.parser().verifyWith(signingKeyPair.public).clock({ Date.from(clock.instant()) } as io.jsonwebtoken.Clock).build().parseSignedClaims(token).header.algorithm == "ES384"
    util.getPersonFromToken(token).personalCode == "38812121215"
  }

  def "keeps accepting tokens signed with the previous key after the signing key is rotated"() {
    given:
    def previousKeyPair = KeyStoreFixture.keyPair
    JwtTokenUtil beforeRotation = jwtTokenUtilWith(KeyStoreFixture.keyStore(jwt: previousKeyPair))
    JwtTokenUtil afterRotation = jwtTokenUtilWith(KeyStoreFixture.keyStore(
        jwt: KeyStoreFixture.ecP384KeyPair(), "jwt-previous": previousKeyPair))
    String refreshTokenIssuedBeforeRotation =
        beforeRotation.generateRefreshToken(samplePerson(), [new SimpleGrantedAuthority("USER")])

    expect:
    afterRotation.getPersonFromToken(refreshTokenIssuedBeforeRotation).personalCode == "38812121215"
    afterRotation.getTypeFromToken(refreshTokenIssuedBeforeRotation) == REFRESH
  }

  def "reports a token signed with the previous key as expired once it expires"() {
    given:
    def previousKeyPair = KeyStoreFixture.keyPair
    JwtTokenUtil beforeRotation = jwtTokenUtilWith(KeyStoreFixture.keyStore(jwt: previousKeyPair))
    String accessTokenIssuedBeforeRotation =
        beforeRotation.generateAccessToken(samplePerson(), [new SimpleGrantedAuthority("USER")])
    JwtTokenUtil afterRotationAnHourLater = jwtTokenUtilWith(
        KeyStoreFixture.keyStore(jwt: KeyStoreFixture.ecP384KeyPair(), "jwt-previous": previousKeyPair),
        Clock.offset(clock, Duration.ofHours(1)))

    when:
    afterRotationAnHourLater.getPersonFromToken(accessTokenIssuedBeforeRotation)

    then:
    thrown(ExpiredJwtException)
  }

  def "signs with the jwt entry after rotation, not with the previous key"() {
    given:
    def currentKeyPair = KeyStoreFixture.ecP384KeyPair()
    JwtTokenUtil afterRotation = jwtTokenUtilWith(KeyStoreFixture.keyStore(
        "jwt-previous": KeyStoreFixture.keyPair, jwt: currentKeyPair))

    when:
    String token = afterRotation.generateAccessToken(samplePerson(), [new SimpleGrantedAuthority("USER")])

    then:
    Jwts.parser().verifyWith(currentKeyPair.public).clock({ Date.from(clock.instant()) } as io.jsonwebtoken.Clock).build().parseSignedClaims(token).payload.subject == "38812121215"
  }

  def "rejects a token signed with a key it does not hold"() {
    given:
    JwtTokenUtil strangerUtil = jwtTokenUtilWith(KeyStoreFixture.keyStore(jwt: KeyStoreFixture.ecP384KeyPair()))
    String strangerToken = strangerUtil.generateAccessToken(samplePerson(), [new SimpleGrantedAuthority("USER")])
    JwtTokenUtil util = jwtTokenUtilWith(KeyStoreFixture.keyStore(
        jwt: KeyStoreFixture.ecP384KeyPair(), "jwt-previous": KeyStoreFixture.keyPair))

    when:
    util.getPersonFromToken(strangerToken)

    then:
    thrown(JwtException)
  }

  private JwtTokenUtil jwtTokenUtilWith(org.springframework.core.io.Resource keyStore) {
    jwtTokenUtilWith(keyStore, clock)
  }

  private JwtTokenUtil jwtTokenUtilWith(org.springframework.core.io.Resource keyStore, Clock clock) {
    new JwtTokenUtil(
        keyStore,
        KeyStoreFixture.keyStorePassword,
        "PARTNER AS",
        "TULEVA",
        partnerPublicKey,
        partnerPublicKey,
        clock)
  }

  private static AuthenticatedPerson samplePerson() {
    AuthenticatedPerson.builder()
        .firstName("Peeter")
        .lastName("Meeter")
        .personalCode("38812121215")
        .role(new Role(PERSON, "38812121215", "Peeter Meeter"))
        .build()
  }
}
