package ee.tuleva.onboarding.auth.ocsp

import spock.lang.Specification

class OCSPUtilsSpec extends Specification {
    OCSPUtils ocspUtils = new OCSPUtils()

    def "Test if Responder URI is correct"() {
        given:
        def cert = OCSPFixture.generateCertificate("Tiit,Lepp,37801145819", -1, "SHA1WITHRSA", "http://issuer.ee/ca.crl", "http://issuer.ee/ocsp")
        def expectedResponse = new URI("http://issuer.ee/ocsp")

        when:
        def response = ocspUtils.getResponderURI(cert)

        then:
        response == expectedResponse
    }

    def "Test error when Responder URI is missing"() {
        given:
        def cert = OCSPFixture.generateCertificate("Tiit,Lepp,37801145819", -1, "SHA1WITHRSA", "http://issuer.ee/ca.crl", null)

        when:
        ocspUtils.getResponderURI(cert)

        then:
        thrown(AuthenticationException)
    }

    def "Test error when both URIs are missing (getResponderURI)"() {
        given:
        def cert = OCSPFixture.generateCertificate("Tiit,Lepp,37801145819", -1, "SHA1WITHRSA", null, null)

        when:
        ocspUtils.getResponderURI(cert)

        then:
        thrown(AuthenticationException)
    }
}
