package ee.tuleva.onboarding.auth.jwt

import ch.qos.logback.classic.Logger
import ch.qos.logback.classic.spi.ILoggingEvent
import ch.qos.logback.core.read.ListAppender
import tools.jackson.databind.json.JsonMapper
import ee.tuleva.onboarding.auth.authority.Authority
import ee.tuleva.onboarding.auth.principal.AuthenticatedPerson
import ee.tuleva.onboarding.auth.principal.PrincipalService
import ee.tuleva.onboarding.auth.role.Role
import io.jsonwebtoken.Jwts
import jakarta.servlet.FilterChain
import jakarta.servlet.http.HttpServletResponse
import org.springframework.mock.web.MockHttpServletRequest
import org.springframework.mock.web.MockHttpServletResponse
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken
import org.springframework.security.core.authority.SimpleGrantedAuthority
import org.springframework.security.core.context.SecurityContextHolder
import org.springframework.security.web.authentication.WebAuthenticationDetailsSource
import org.springframework.security.web.servlet.util.matcher.PathPatternRequestMatcher
import org.slf4j.LoggerFactory
import spock.lang.Specification

import java.time.Clock
import java.time.Instant
import java.time.ZoneId

import static ch.qos.logback.classic.Level.ERROR
import static ee.tuleva.onboarding.auth.AuthenticatedPersonFixture.sampleAuthenticatedPersonAndMember
import static ee.tuleva.onboarding.auth.KeyStoreFixture.*
import static ee.tuleva.onboarding.auth.role.RoleType.LEGAL_ENTITY
import static ee.tuleva.onboarding.auth.role.RoleType.PERSON
import static java.time.temporal.ChronoUnit.HOURS

class JwtAuthorizationFilterSpec extends Specification {

  private final Clock clock = Clock.fixed(Instant.EPOCH, ZoneId.of("UTC"))

  private final JwtTokenUtil jwtTokenUtil = new JwtTokenUtil(
      keyStore(), keyStorePassword, "PARTNER AS", "TULEVA",
      partnerKeyPair.public, partnerKeyPair.public, clock)

  private final PrincipalService principalService = Mock()

  private final JwtAuthorizationFilter filter = new JwtAuthorizationFilter(
      jwtTokenUtil, principalService, PathPatternRequestMatcher.withDefaults().matcher("/checks-its-own-bearer-token/**"))

  private final Logger filterLogger = LoggerFactory.getLogger(JwtAuthorizationFilter) as Logger

  private final ListAppender<ILoggingEvent> filterLog = new ListAppender<>()

  def setup() {
    filterLog.start()
    filterLogger.addAppender(filterLog)
  }

  def cleanup() {
    filterLogger.detachAppender(filterLog)
    SecurityContextHolder.clearContext()
  }

  def "leaves the bearer token of an endpoint that checks its own unread, a login token too"() {
    given:
    def request = new MockHttpServletRequest("POST", "/checks-its-own-bearer-token/lookups")
    request.addHeader("Authorization", "Bearer " + bearerToken)
    def response = new MockHttpServletResponse()
    def filterChain = Mock(FilterChain)
    when:
    filter.doFilter(request, response, filterChain)
    then:
    0 * principalService._
    SecurityContextHolder.context.getAuthentication() == null
    filterLog.list.empty
    1 * filterChain.doFilter(request, response)

    where:
    bearerToken << ["a-shared-secret-that-is-no-jwt", aLoginToken()]
  }

  def "reads a login token on any other endpoint"() {
    given:
    def request = new MockHttpServletRequest("GET", "/v1/me")
    request.addHeader("Authorization", "Bearer " + aLoginToken())
    def response = new MockHttpServletResponse()
    def filterChain = Mock(FilterChain)
    def person = sampleAuthenticatedPersonAndMember().build()
    when:
    filter.doFilter(request, response, filterChain)
    then:
    1 * principalService.getFrom(_, _, _) >> person
    SecurityContextHolder.context.authentication.principal == person
    1 * filterChain.doFilter(request, response)
  }

  def "logs a bearer token that is no JWT as an error on any other endpoint and passes the request through unauthenticated"() {
    given:
    def request = new MockHttpServletRequest("GET", "/v1/me")
    request.addHeader("Authorization", "Bearer a-shared-secret-that-is-no-jwt")
    def response = new MockHttpServletResponse()
    def filterChain = Mock(FilterChain)
    when:
    filter.doFilter(request, response, filterChain)
    then:
    SecurityContextHolder.context.getAuthentication() == null
    filterLog.list*.level == [ERROR]
    1 * filterChain.doFilter(request, response)
  }

  private static String aLoginToken() {
    Jwts.builder()
        .subject("38888888888")
        .signWith(keyPair.private)
        .expiration(Date.from(Instant.EPOCH.plus(1, HOURS)))
        .claim("firstName", "First")
        .claim("lastName", "Last")
        .claim("authorities", ["USER"])
        .claim("tokenType", "ACCESS")
        .compact()
  }

  def "does not do anything on empty request"() {
    given:
    def request = new MockHttpServletRequest()
    def response = new MockHttpServletResponse()
    def filterChain = Mock(FilterChain)
    when:
    filter.doFilterInternal(request, response, filterChain)
    then:
    SecurityContextHolder.context.getAuthentication() == null
    1 * filterChain.doFilter(request, response)
  }

  def "reads user info from a valid authorization header"() {
    given:
    def token = Jwts.builder()
        .subject("38510309519")
        .signWith(keyPair.private)
        .expiration(Date.from(clock.instant().plus(1, HOURS)))
        .claim("firstName", "Peeter")
        .claim("lastName", "Meeter")
        .claim("authorities", ["USER"])
        .claim("tokenType", "ACCESS")
        .compact()
    def person = sampleAuthenticatedPersonAndMember()
        .firstName("Peeter")
        .lastName("Meeter")
        .personalCode("38510309519")
        .build()
    def request = new MockHttpServletRequest()
    request.addHeader("Authorization", "Bearer " + token)
    def response = new MockHttpServletResponse()
    def filterChain = Mock(FilterChain)
    principalService.getFrom(_, _, _) >> person
    when:
    filter.doFilterInternal(request, response, filterChain)
    then:
    with(SecurityContextHolder.context.authentication) { authentication ->
      authentication != null
      with(authentication.principal as AuthenticatedPerson) { principal ->
        principal.firstName == "Peeter"
        principal.lastName == "Meeter"
        principal.personalCode == "38510309519"
      }
      with(authentication.authorities) { authorities ->
        authorities == [new SimpleGrantedAuthority("USER")]
      }
      authentication.details == new WebAuthenticationDetailsSource().buildDetails(request)
    }

    1 * filterChain.doFilter(request, response)
  }

  def "passes the request through unauthenticated when the frontend sends the literal string null as the token"() {
    given:
    def request = new MockHttpServletRequest()
    request.addHeader("Authorization", "Bearer null")
    def response = new MockHttpServletResponse()
    def filterChain = Mock(FilterChain)
    when:
    filter.doFilterInternal(request, response, filterChain)
    then:
    SecurityContextHolder.context.getAuthentication() == null
    1 * filterChain.doFilter(request, response)
  }

  def "reconstructs role legal entity from JWT claims"() {
    given:
    def token = Jwts.builder()
        .subject("38510309519")
        .signWith(keyPair.private)
        .expiration(Date.from(clock.instant().plus(1, HOURS)))
        .claim("firstName", "Peeter")
        .claim("lastName", "Meeter")
        .claim("authorities", ["USER"])
        .claim("tokenType", "ACCESS")
        .claim("role", [type: "LEGAL_ENTITY", code: "12345678", name: "Test Company"])
        .compact()
    def person = sampleAuthenticatedPersonAndMember()
        .firstName("Peeter")
        .lastName("Meeter")
        .personalCode("38510309519")
        .role(new Role(LEGAL_ENTITY, "12345678", "Test Company"))
        .build()
    def request = new MockHttpServletRequest()
    request.addHeader("Authorization", "Bearer " + token)
    def response = new MockHttpServletResponse()
    def filterChain = Mock(FilterChain)
    when:
    filter.doFilterInternal(request, response, filterChain)
    then:
    1 * principalService.getFrom(_, _, { it.type == LEGAL_ENTITY && it.code == "12345678" }) >> person
    with(SecurityContextHolder.context.authentication) { authentication ->
      authentication != null
      with(authentication.principal as AuthenticatedPerson) { principal ->
        principal.personalCode == "38510309519"
        principal.role.type == LEGAL_ENTITY
        principal.role.code == "12345678"
      }
    }
    1 * filterChain.doFilter(request, response)
  }

  def "does not accept expired tokens"() {
    given:
    def token = Jwts.builder()
        .subject("38510309519")
        .signWith(keyPair.private)
        .expiration(Date.from(clock.instant().minus(1, HOURS)))
        .claim("firstName", "Peeter")
        .claim("lastName", "Meeter")
        .claim("authorities", ["USER"])
        .compact()
    def request = new MockHttpServletRequest()
    request.addHeader("Authorization", "Bearer " + token)
    def response = new MockHttpServletResponse()
    def filterChain = Mock(FilterChain)
    when:
    filter.doFilterInternal(request, response, filterChain)
    then:
    SecurityContextHolder.context.getAuthentication() == null
    response.status == HttpServletResponse.SC_UNAUTHORIZED
    response.contentType == "application/json"
    def objectMapper = JsonMapper.builder().build()
    Map<String, Object> actualResponse = objectMapper.readValue(response.contentAsString, Map.class)
    Map<String, Object> expectedResponse = JwtTokenUtil.getExpiredTokenErrorResponse()
    assert actualResponse == expectedResponse
    0 * filterChain.doFilter(request, response)
  }

  def "a minor's own access token is let through with the authorities it carries"() {
    given:
    def ownRole = new Role(PERSON, "61506150006", "Mari Maasikas")
    def token = Jwts.builder()
        .subject("61506150006")
        .signWith(keyPair.private)
        .expiration(Date.from(clock.instant().plus(1, HOURS)))
        .claim("firstName", "Mari")
        .claim("lastName", "Maasikas")
        .claim("authorities", ["USER", "WARD"])
        .claim("tokenType", "ACCESS")
        .claim("role", [type: "PERSON", code: "61506150006", name: "Mari Maasikas"])
        .compact()
    def minor = sampleAuthenticatedPersonAndMember()
        .firstName("Mari")
        .lastName("Maasikas")
        .personalCode("61506150006")
        .role(ownRole)
        .build()
    def request = new MockHttpServletRequest()
    request.addHeader("Authorization", "Bearer " + token)
    def response = new MockHttpServletResponse()
    def filterChain = Mock(FilterChain)

    when:
    filter.doFilterInternal(request, response, filterChain)

    then:
    1 * principalService.getFrom(_, _, ownRole) >> minor
    with(SecurityContextHolder.context.authentication) { authentication ->
      (authentication.principal as AuthenticatedPerson).personalCode == "61506150006"
      authentication.authorities == [new SimpleGrantedAuthority("USER"), new SimpleGrantedAuthority("WARD")]
    }
    response.status == HttpServletResponse.SC_OK
    1 * filterChain.doFilter(request, response)
  }

  def "does not accept expired tokens even when in security context"() {
    given:
    def token = Jwts.builder()
        .subject("38510309519")
        .signWith(keyPair.private)
        .expiration(Date.from(clock.instant().minus(1, HOURS)))
        .claim("firstName", "Peeter")
        .claim("lastName", "Meeter")
        .claim("authorities", ["USER"])
        .compact()
    def request = new MockHttpServletRequest()
    request.addHeader("Authorization", "Bearer " + token)
    def response = new MockHttpServletResponse()
    def filterChain = Mock(FilterChain)

    def principal = sampleAuthenticatedPersonAndMember().build()
    def authorities = [new SimpleGrantedAuthority(Authority.USER), new SimpleGrantedAuthority(Authority.MEMBER)]
    def authenticationToken = new UsernamePasswordAuthenticationToken(principal, token, authorities)
    authenticationToken.setDetails(new WebAuthenticationDetailsSource().buildDetails(request))
    SecurityContextHolder.getContext().setAuthentication(authenticationToken)

    when:
    filter.doFilterInternal(request, response, filterChain)
    then:
    SecurityContextHolder.context.getAuthentication() == null
    response.status == HttpServletResponse.SC_UNAUTHORIZED
    response.contentType == "application/json"
    def objectMapper = JsonMapper.builder().build()
    Map<String, Object> actualResponse = objectMapper.readValue(response.contentAsString, Map.class)
    Map<String, Object> expectedResponse = JwtTokenUtil.getExpiredTokenErrorResponse()
    assert actualResponse == expectedResponse
    0 * filterChain.doFilter(request, response)
  }

  def "does not accept unsigned tokens"() {
    given:
    def token = Jwts.builder()
        .subject("38510309519")
        .expiration(Date.from(clock.instant().plus(1, HOURS)))
        .claim("firstName", "Peeter")
        .claim("lastName", "Meeter")
        .claim("authorities", ["USER"])
        .compact()
    def request = new MockHttpServletRequest()
    request.addHeader("Authorization", "Bearer " + token)
    def response = new MockHttpServletResponse()
    def filterChain = Mock(FilterChain)
    when:
    filter.doFilterInternal(request, response, filterChain)
    then:
    SecurityContextHolder.context.getAuthentication() == null
    1 * filterChain.doFilter(request, response)
  }

  def "does not accept refresh tokens"() {
    given:
    def token = Jwts.builder()
        .subject("38510309519")
        .signWith(keyPair.private)
        .expiration(Date.from(clock.instant().plus(1, HOURS)))
        .claim("firstName", "Peeter")
        .claim("lastName", "Meeter")
        .claim("authorities", ["USER"])
        .claim("tokenType", "REFRESH")
        .compact()
    def request = new MockHttpServletRequest()
    request.addHeader("Authorization", "Bearer " + token)
    def response = new MockHttpServletResponse()
    def filterChain = Mock(FilterChain)
    when:
    filter.doFilterInternal(request, response, filterChain)
    then:
    SecurityContextHolder.context.getAuthentication() == null
    0 * filterChain.doFilter(request, response)
  }

  def "works with partner handover token"() {
    given:
    def token = Jwts.builder()
        .subject("38510309519")
        .signWith(partnerKeyPair.private)
        .expiration(Date.from(clock.instant().plus(1, HOURS)))
        .claim("firstName", "Peeter")
        .claim("lastName", "Meeter")
        .claim("iss", "PARTNER AS")
        .claim("cid", "TULEVA")
        .claim("authorities", ["PARTNER"])
        .claim("tokenType", "HANDOVER")
        .compact()
    def person = sampleAuthenticatedPersonAndMember()
        .firstName("Peeter")
        .lastName("Meeter")
        .personalCode("38510309519")
        .build()
    def request = new MockHttpServletRequest()
    request.addHeader("Authorization", "Bearer " + token)
    def response = new MockHttpServletResponse()
    def filterChain = Mock(FilterChain)
    principalService.getFrom(_, _, _) >> person

    when:
    filter.doFilterInternal(request, response, filterChain)

    then:
    with(SecurityContextHolder.context.authentication) { authentication ->
      authentication != null
      with(authentication.principal as AuthenticatedPerson) { principal ->
        principal.firstName == "Peeter"
        principal.lastName == "Meeter"
        principal.personalCode == "38510309519"
      }
      with(authentication.authorities) { authorities ->
        authorities == [new SimpleGrantedAuthority("PARTNER")]
      }
    }

    1 * filterChain.doFilter(request, response)
  }

  def "HANDOVER tokens always get PARTNER authority only"() {
    given:
    def token = Jwts.builder()
        .subject("38510309519")
        .signWith(partnerKeyPair.private)
        .expiration(Date.from(clock.instant().plus(1, HOURS)))
        .claim("firstName", "Peeter")
        .claim("lastName", "Meeter")
        .claim("iss", "PARTNER AS")
        .claim("cid", "TULEVA")
        .claim("authorities", authorities)
        .claim("tokenType", "HANDOVER")
        .compact()
    def person = sampleAuthenticatedPersonAndMember()
        .firstName("Peeter")
        .lastName("Meeter")
        .personalCode("38510309519")
        .build()
    def request = new MockHttpServletRequest()
    request.addHeader("Authorization", "Bearer " + token)
    def response = new MockHttpServletResponse()
    def filterChain = Mock(FilterChain)
    principalService.getFrom(_, _, _) >> person
    when:
    filter.doFilterInternal(request, response, filterChain)
    then:
    with(SecurityContextHolder.context.authentication) { authentication ->
      authentication != null
      with(authentication.principal as AuthenticatedPerson) { principal ->
        principal.firstName == "Peeter"
        principal.lastName == "Meeter"
        principal.personalCode == "38510309519"
      }
      with(authentication.authorities) { extractedAuthorities ->
        extractedAuthorities == [new SimpleGrantedAuthority("PARTNER")]
      }
    }
    1 * filterChain.doFilter(request, response)

    where:
    authorities                   | _
    ["USER"]                      | _
    ["MEMBER"]                    | _
    ["PARTNER", "USER"]           | _
    ["PARTNER", "MEMBER"]         | _
    ["PARTNER", "USER", "MEMBER"] | _
    "USER"                        | _
    "MEMBER"                      | _
    null                          | _
  }
}
