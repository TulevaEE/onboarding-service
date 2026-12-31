package ee.tuleva.onboarding.auth

import ee.tuleva.onboarding.auth.event.AfterTokenGrantedEvent
import ee.tuleva.onboarding.auth.jwt.JwtTokenUtil
import ee.tuleva.onboarding.auth.jwt.TokenType
import ee.tuleva.onboarding.auth.principal.AuthenticatedPerson
import ee.tuleva.onboarding.auth.principal.PrincipalService
import ee.tuleva.onboarding.auth.role.Role
import io.jsonwebtoken.ExpiredJwtException
import io.jsonwebtoken.MalformedJwtException
import io.jsonwebtoken.UnsupportedJwtException
import io.jsonwebtoken.security.SignatureException
import org.springframework.context.ApplicationEventPublisher
import spock.lang.Specification

import java.time.Clock
import java.time.Instant

import static ee.tuleva.onboarding.auth.AuthenticatedPersonFixture.sampleAuthenticatedPersonAndMember
import static ee.tuleva.onboarding.auth.GrantType.*
import static ee.tuleva.onboarding.auth.role.RoleType.*
import static java.time.ZoneOffset.UTC

class AuthServiceSpec extends Specification {
  private final AuthProvider authProvider = Mock()
  private final ApplicationEventPublisher eventPublisher = Mock()
  private final JwtTokenUtil jwtTokenUtil = Mock()
  private final TokenService tokenService = Mock()
  private final PrincipalService principalService = Mock()
  private final Instant now = Instant.parse("2026-10-08T09:00:00.123456789Z")
  private final AuthService authService = new AuthService(
      [authProvider], eventPublisher, jwtTokenUtil, tokenService, principalService, Clock.fixed(now, UTC)
  )

  def "a login records the second it happened"() {
    given:
        def person = sampleAuthenticatedPersonAndMember().attributes([grantType: "SMART_ID"]).build()
        def personWithLoginTime = sampleAuthenticatedPersonAndMember()
            .attributes([grantType: "SMART_ID", authTime: "2026-10-08T09:00:00Z"])
            .build()
        def tokens = new AuthenticationTokens("jwtToken", "refreshToken")
        authProvider.supports(SMART_ID) >> true
        authProvider.authenticate("dummy") >> person

    when:
        def result = authService.authenticate(SMART_ID, "dummy")

    then:
        1 * tokenService.generateTokens(personWithLoginTime) >> tokens
        1 * eventPublisher.publishEvent({ AfterTokenGrantedEvent event -> event.person == personWithLoginTime })
        result == tokens
  }

  def "successful authentication generates access and refresh tokens"() {
    given:
        AuthenticatedPerson authenticatedPerson = sampleAuthenticatedPersonAndMember().build()
        GrantType grantType = SMART_ID
        String authenticationHash = "dummy"
        def tokens = new AuthenticationTokens("jwtToken", "refreshToken")
        authProvider.supports(grantType) >> true
        authProvider.authenticate(authenticationHash) >> authenticatedPerson
        tokenService.generateTokens(authenticatedPerson.withAuthTime(now)) >> tokens

    when:
        AuthenticationTokens result = authService.authenticate(grantType, authenticationHash)

    then:
        result.accessToken == "jwtToken"
        result.refreshToken == "refreshToken"
        1 * eventPublisher.publishEvent(_ as AfterTokenGrantedEvent)
  }

  def "refresh token successfully generates new tokens"() {
    given:
        String refreshToken = "validRefreshToken"
        AuthenticatedPerson authenticatedPerson = sampleAuthenticatedPersonAndMember().build()
        jwtTokenUtil.getTypeFromToken(refreshToken) >> TokenType.REFRESH
        jwtTokenUtil.getPersonFromToken(refreshToken) >> authenticatedPerson
        jwtTokenUtil.getAttributesFromToken(refreshToken) >> [:]
        jwtTokenUtil.getRoleFromToken(refreshToken) >> null
        principalService.getFrom(authenticatedPerson, [:], null) >> authenticatedPerson
        tokenService.generateAccessToken(authenticatedPerson) >> "newAccessToken"

    when:
        AuthenticationTokens tokens = authService.refreshToken(refreshToken)

    then:
        tokens.accessToken == "newAccessToken"
        tokens.refreshToken == refreshToken
  }

  def "refresh token preserves role company"() {
    given:
        String refreshToken = "validRefreshToken"
        def company = new Role(LEGAL_ENTITY, "12345678", "Test Company")
        AuthenticatedPerson authenticatedPerson = sampleAuthenticatedPersonAndMember()
            .role(company)
            .build()
        jwtTokenUtil.getTypeFromToken(refreshToken) >> TokenType.REFRESH
        jwtTokenUtil.getPersonFromToken(refreshToken) >> authenticatedPerson
        jwtTokenUtil.getAttributesFromToken(refreshToken) >> [:]
        jwtTokenUtil.getRoleFromToken(refreshToken) >> company
        principalService.getFrom(authenticatedPerson, [:], company) >> authenticatedPerson
        tokenService.generateAccessToken(authenticatedPerson) >> "newAccessToken"

    when:
        AuthenticationTokens tokens = authService.refreshToken(refreshToken)

    then:
        tokens.accessToken == "newAccessToken"
        tokens.refreshToken == refreshToken
  }


  def "provider is not used when it does not support the grant type"() {
    given:
    def grantType = SMART_ID
    String authenticationHash = "dummy"
    authProvider.supports(grantType) >> false
    when:
    authService.authenticate(grantType, authenticationHash)
    then:
    0 * authProvider.authenticate(authenticationHash)
  }

  def "provider is used when it supports the grant type"() {
    given:
    def authenticatedPerson = sampleAuthenticatedPersonAndMember().build()
    def grantType = SMART_ID
    String authenticationHash = "dummy"
    authProvider.supports(grantType) >> true
    when:
    authService.authenticate(grantType, authenticationHash)
    then:
    1 * authProvider.authenticate(authenticationHash) >> authenticatedPerson
    1 * tokenService.generateTokens(authenticatedPerson.withAuthTime(now)) >> new AuthenticationTokens("dummyToken", "refreshToken")
    1 * eventPublisher.publishEvent(_ as AfterTokenGrantedEvent) >> { AfterTokenGrantedEvent event ->
      assert event.person == authenticatedPerson.withAuthTime(now)
      assert event.tokens.accessToken() == "dummyToken"
      assert event.tokens.refreshToken() == "refreshToken"
    }
  }

  def "authenticate method handles null authentication hash gracefully"() {
    given:
        def grantType = SMART_ID
        String authenticationHash = null

    when:
        AuthenticationTokens tokens = authService.authenticate(grantType, authenticationHash)

    then:
        tokens == null
  }

  def "authenticate returns null when no providers support the grant type"() {
    given:
        def grantType = SMART_ID
        String authenticationHash = "dummy"
        authProvider.supports(grantType) >> false

    when:
        AuthenticationTokens tokens = authService.authenticate(grantType, authenticationHash)

    then:
        tokens == null
  }

  def "refreshToken rejects a #tokenType token"() {
    given:
        String refreshToken = "invalidTypeToken"
        jwtTokenUtil.getTypeFromToken(refreshToken) >> tokenType

    when:
        authService.refreshToken(refreshToken)

    then:
        thrown(InvalidRefreshTokenException)
        0 * tokenService._

    where:
        tokenType << [TokenType.ACCESS, TokenType.HANDOVER]
  }

  def "refreshToken rejects a missing refresh token: '#missingToken'"() {
    when:
        authService.refreshToken(missingToken)

    then:
        thrown(InvalidRefreshTokenException)
        0 * jwtTokenUtil._
        0 * tokenService._

    where:
        missingToken << [null, "", " "]
  }

  def "refreshToken rejects a refresh token that cannot be verified: #failure.class.simpleName"() {
    given:
        String refreshToken = "unverifiableRefreshToken"
        jwtTokenUtil.getTypeFromToken(refreshToken) >> { throw failure }

    when:
        authService.refreshToken(refreshToken)

    then:
        thrown(InvalidRefreshTokenException)
        0 * tokenService._

    where:
        failure << [
            new MalformedJwtException("malformed"),
            new SignatureException("wrong signature"),
            new UnsupportedJwtException("unsupported algorithm")
        ]
  }

  def "refreshToken throws ExpiredRefreshJwtException for expired refresh tokens"() {
    given:
        String refreshToken = "expiredRefreshToken"
        jwtTokenUtil.getTypeFromToken(refreshToken) >> TokenType.REFRESH
        jwtTokenUtil.getPersonFromToken(refreshToken) >> { throw new ExpiredJwtException(null, null, null) }

    when:
        authService.refreshToken(refreshToken)

    then:
        thrown(ExpiredRefreshJwtException)
  }
}
