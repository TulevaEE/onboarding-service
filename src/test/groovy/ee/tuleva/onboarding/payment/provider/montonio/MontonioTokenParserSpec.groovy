package ee.tuleva.onboarding.payment.provider.montonio

import tools.jackson.databind.json.JsonMapper
import com.nimbusds.jose.JWSAlgorithm
import com.nimbusds.jose.JWSHeader
import com.nimbusds.jose.JWSObject
import com.nimbusds.jose.Payload
import com.nimbusds.jose.crypto.MACSigner
import ee.tuleva.onboarding.payment.PaymentData
import ee.tuleva.onboarding.payment.provider.PaymentReference
import org.springframework.security.authentication.BadCredentialsException
import spock.lang.Specification

import static ee.tuleva.onboarding.payment.provider.PaymentProviderFixture.aPaymentProviderConfiguration
import static ee.tuleva.onboarding.payment.provider.PaymentProviderFixture.aSecretKey
import static ee.tuleva.onboarding.payment.provider.PaymentProviderFixture.aSerializedSavingsPaymentToken
import static ee.tuleva.onboarding.payment.provider.PaymentProviderFixture.aSerializedSinglePaymentFinishedToken
import static ee.tuleva.onboarding.payment.provider.PaymentProviderFixture.getAnInvalidSinglePaymentFinishedToken

class MontonioTokenParserSpec extends Specification {
  MontonioTokenParser montonioTokenParser

  void setup() {
    montonioTokenParser = new MontonioTokenParser(
        JsonMapper.builder().build(),
        aPaymentProviderConfiguration(),
    )
  }

  def "rejects payment token with invalid signature"() {
    given:
    def token = anInvalidSinglePaymentFinishedToken
    when:
    montonioTokenParser.verifyToken(JWSObject.parse(token))
    then:
    thrown(BadCredentialsException)
  }

  def "rejects token when secret doesn't match"() {
    given:
    def token = aSerializedSinglePaymentFinishedToken
    when:
    montonioTokenParser.verifyToken(JWSObject.parse(token), aSecretKey + "1")
    then:
    thrown(BadCredentialsException)
  }

  def "rejects a token without an access key: #payload"() {
    given:
    def token = aSignedToken(payload)
    when:
    montonioTokenParser.verifyToken(token)
    then:
    thrown(BadCredentialsException)
    where:
    payload << ['{"grandTotal":10}', '{"accessKey":null}', '"not an object"', 'not json']
  }

  def "rejects a token signed with an algorithm Montonio does not use"() {
    given:
    def original = JWSObject.parse(aSerializedSinglePaymentFinishedToken)
    def header = new JWSHeader(JWSAlgorithm.RS256).toBase64URL()
    def token = new JWSObject(header, original.payload.toBase64URL(), original.signature)
    when:
    montonioTokenParser.verifyToken(token)
    then:
    thrown(BadCredentialsException)
  }

  def "parses token correctly"() {
    given:
    def token = aSerializedSavingsPaymentToken
    when:
    def parsed = montonioTokenParser.parse(JWSObject.parse(token))
    then:
    parsed.uuid == "3ab94f11-fb71-4401-8043-5e911227037e"
    parsed.merchantReference == new PaymentReference("38812121215", "38812121215", UUID.fromString("3ab94f11-fb71-4401-8043-5e911227037e"), PaymentData.PaymentType.SAVINGS, Locale.ENGLISH, "description", null)
    parsed.grandTotal == new BigDecimal("10.00")
    parsed.paymentStatus == MontonioOrderToken.MontonioOrderStatus.PAID
  }

  def "parseSerialized: parses a well-formed token"() {
    when:
    def parsed = montonioTokenParser.parseSerialized(aSerializedSavingsPaymentToken)
    then:
    parsed.serialize() == aSerializedSavingsPaymentToken
  }

  def "parseSerialized: rejects a missing or malformed token"() {
    when:
    montonioTokenParser.parseSerialized(malformedToken)
    then:
    thrown(BadCredentialsException)
    where:
    malformedToken << ["garbage", "", "   ", "a.b.c", null]
  }

  private static JWSObject aSignedToken(String payload) {
    def token = new JWSObject(new JWSHeader(JWSAlgorithm.HS256), new Payload(payload))
    token.sign(new MACSigner(aSecretKey.getBytes()))
    return token
  }
}
