package ee.tuleva.onboarding.auth.partner

import spock.lang.Specification
import io.jsonwebtoken.Claims
import io.jsonwebtoken.ExpiredJwtException
import io.jsonwebtoken.Jws
import io.jsonwebtoken.JwtException
import io.jsonwebtoken.JwtParser

class CompositeJwtParserSpec extends Specification {

  def "should return the first successfully parsed JWS claims"() {
    given:
    JwtParser failingParser = Mock()
    JwtParser successfulParser = Mock()
    Jws<Claims> expectedJws = Mock()
    String validToken = "validToken"

    failingParser.parseSignedClaims(validToken) >> { throw new JwtException("Failed parsing") }
    successfulParser.parseSignedClaims(validToken) >> expectedJws

    CompositeJwtParser parser = new CompositeJwtParser(failingParser, successfulParser)

    when:
    Jws<Claims> result = parser.parseSignedClaims(validToken)

    then:
    result == expectedJws
  }

  def "should throw the first exception if all parsers fail"() {
    given:
    JwtParser parser1 = Mock()
    JwtParser parser2 = Mock()
    String invalidToken = "invalidToken"

    parser1.parseSignedClaims(invalidToken) >> { throw new JwtException("First failure") }
    parser2.parseSignedClaims(invalidToken) >> { throw new JwtException("Second failure") }

    CompositeJwtParser parser = new CompositeJwtParser(parser1, parser2)

    when:
    parser.parseSignedClaims(invalidToken)

    then:
    def e = thrown(JwtException)
    e.message == "First failure"
    e.suppressed[0].message == "Second failure"
  }

  def "should throw an IllegalArgumentException if no parsers are available"() {
    given:
    CompositeJwtParser parser = new CompositeJwtParser()

    when:
    parser.parseSignedClaims("anyToken")

    then:
    thrown(IllegalArgumentException)
  }

  def "throws the expiry when a later key verified the signature of an expired token"() {
    given:
    JwtParser wrongKeyParser = Stub()
    JwtParser rightKeyParser = Stub()
    wrongKeyParser.parseSignedClaims("expiredToken") >> { throw new JwtException("Signature does not match") }
    rightKeyParser.parseSignedClaims("expiredToken") >> { throw new ExpiredJwtException(null, null, "Expired") }

    CompositeJwtParser parser = new CompositeJwtParser(wrongKeyParser, rightKeyParser)

    when:
    parser.parseSignedClaims("expiredToken")

    then:
    def e = thrown(ExpiredJwtException)
    e.suppressed*.message == ["Signature does not match"]
  }
}
