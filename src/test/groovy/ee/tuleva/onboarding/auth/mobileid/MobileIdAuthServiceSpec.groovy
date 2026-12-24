package ee.tuleva.onboarding.auth.mobileid

import ee.sk.mid.MidAuthentication
import ee.sk.mid.MidAuthenticationResponseValidator
import ee.sk.mid.MidClient
import ee.sk.mid.exception.*
import ee.sk.mid.rest.MidConnector
import ee.sk.mid.rest.MidSessionStatusPoller
import ee.sk.mid.rest.dao.response.MidAuthenticationResponse
import ee.tuleva.onboarding.auth.ocsp.CertificateRevocationCheck
import ee.tuleva.onboarding.auth.ocsp.CertificateRevokedException
import ee.tuleva.onboarding.auth.ocsp.CertificateStatusUnavailableException
import spock.lang.Specification

import static ee.tuleva.onboarding.auth.mobileid.MobileIdFixture.*

class MobileIdAuthServiceSpec extends Specification {

    MobileIdAuthService mobileIdAuthService
    MidClient client = Mock()
    MidAuthenticationResponseValidator validator = Mock()
    MidConnector connector = Mock()
    MidSessionStatusPoller poller = Mock()
    MobileNumberNormalizer normalizer = new MobileNumberNormalizer()
    CertificateRevocationCheck certificateRevocationCheck = Mock()

    def setup() {
        mobileIdAuthService = new MobileIdAuthService(client, validator, connector, poller, normalizer, certificateRevocationCheck)
    }

    def "StartLogin: Start mobile id login with a phone number"() {
        given:
        1 * connector.authenticate(_) >> new MidAuthenticationResponse(sampleSessionId)

        when:
        def mobileIDSession = mobileIdAuthService.startLogin(samplePhoneNumber, sampleIdCode)
        then:
        mobileIDSession.getSessionId() == sampleSessionId
        mobileIDSession.getPhoneNumber() == sampleLongPhoneNumber
    }

    def "StartLogin: Start mobile id login with a country prefix number"() {
        given:
        1 * connector.authenticate(_) >> new MidAuthenticationResponse(sampleSessionId)

        when:
        def mobileIDSession = mobileIdAuthService.startLogin(sampleLongPhoneNumber, sampleIdCode)
        then:
        mobileIDSession.getSessionId() == sampleSessionId
        mobileIDSession.getPhoneNumber() == sampleLongPhoneNumber
    }

    def "StartLogin: sends Mobile-ID the canonical form of a number typed with spaces"() {
        when:
        def mobileIDSession = mobileIdAuthService.startLogin("+372 553 2522", sampleIdCode)

        then:
        1 * connector.authenticate({ it.phoneNumber == sampleLongPhoneNumber }) >> new MidAuthenticationResponse(sampleSessionId)
        mobileIDSession.getPhoneNumber() == sampleLongPhoneNumber
    }

    def "StartLogin: refuses a number that is not an Estonian mobile number without contacting Mobile-ID"() {
        when:
        mobileIdAuthService.startLogin("+358 40 123 4567", sampleIdCode)

        then:
        def exception = thrown(MobileIdException)
        exception.errorsResponse.errors*.code == ["mobile.id.phone.number.invalid"]
        0 * connector.authenticate(_)
    }

    def "IsLoginComplete: Fetch state of mobile id login"() {
        given:
        1 * poller.fetchFinalAuthenticationSessionStatus(_) >> getSampleMidSessionComplete()
        1 * client.createMobileIdAuthentication(_, _) >> new MidAuthentication.MobileIdAuthenticationBuilder().withResult("OK").withSignatureValueInBase64("bGVhc3VyZS4=").build()
        1 * validator.validate(_) >> getSampleMidAuthResult(true)
        when:
        boolean isLoginComplete = mobileIdAuthService.isLoginComplete(sampleMobileIdSession)
        then:
        isLoginComplete
    }

    def "IsLoginComplete: updates the session with the authenticated person's identity"() {
        given:
        def session = new MobileIDSession(sampleSessionId, "challenge", hash, samplePhoneNumber)
        1 * poller.fetchFinalAuthenticationSessionStatus(_) >> getSampleMidSessionComplete()
        1 * client.createMobileIdAuthentication(_, _) >> new MidAuthentication.MobileIdAuthenticationBuilder().withResult("OK").withSignatureValueInBase64("bGVhc3VyZS4=").build()
        1 * validator.validate(_) >> getSampleMidAuthResult(true)
        when:
        mobileIdAuthService.isLoginComplete(session)
        then:
        session.firstName == "Teet"
        session.lastName == "Pauskar"
        session.personalCode == sampleIdCode
    }

    def "IsLoginComplete: a revoked Mobile-ID certificate does not log the person in"() {
        given:
        1 * poller.fetchFinalAuthenticationSessionStatus(_) >> getSampleMidSessionComplete()
        1 * client.createMobileIdAuthentication(_, _) >> new MidAuthentication.MobileIdAuthenticationBuilder().withResult("OK").withSignatureValueInBase64("bGVhc3VyZS4=").build()
        1 * validator.validate(_) >> getSampleMidAuthResult(true)
        1 * certificateRevocationCheck.requireNotRevoked(_) >> { throw new CertificateRevokedException("REVOKED") }
        when:
        mobileIdAuthService.isLoginComplete(sampleMobileIdSession)
        then:
        def exception = thrown(MobileIdException)
        exception.errorsResponse.errors*.code == ["mobile.id.certificates.revoked"]
    }

    def "IsLoginComplete: an unreachable certificate status responder fails the login with a Mobile-ID error"() {
        given:
        1 * poller.fetchFinalAuthenticationSessionStatus(_) >> getSampleMidSessionComplete()
        1 * client.createMobileIdAuthentication(_, _) >> new MidAuthentication.MobileIdAuthenticationBuilder().withResult("OK").withSignatureValueInBase64("bGVhc3VyZS4=").build()
        1 * validator.validate(_) >> getSampleMidAuthResult(true)
        1 * certificateRevocationCheck.requireNotRevoked(_) >> { throw new CertificateStatusUnavailableException("responder unavailable") }
        when:
        mobileIdAuthService.isLoginComplete(sampleMobileIdSession)
        then:
        def exception = thrown(MobileIdException)
        exception.errorsResponse.errors*.code == ["mobile.id.internal.error"]
    }

    def "IsLoginComplete: Fetch invalid state of mobile id login"() {
        given:
        1 * poller.fetchFinalAuthenticationSessionStatus(_) >> getSampleMidSessionComplete()
        1 * client.createMobileIdAuthentication(_, _) >> new MidAuthentication.MobileIdAuthenticationBuilder().withResult("OK").withSignatureValueInBase64("bGVhc3VyZS4=").build()
        1 * validator.validate(_) >> getSampleMidAuthResult(false)
        when:
        mobileIdAuthService.isLoginComplete(sampleMobileIdSession)
        then:
        thrown(MobileIdException)
    }

    def "IsLoginComplete: Mobile ID authentication response is still in RUNNING status"() {
        given:
        1 * poller.fetchFinalAuthenticationSessionStatus(_) >> getSampleMidSessionIncomplete()
        when:
        boolean isLoginComplete = mobileIdAuthService.isLoginComplete(sampleMobileIdSession)
        then:
        !isLoginComplete
    }

    def "IsLoginComplete: Mobile ID sessionStatus is missing"() {
        given:
        1 * poller.fetchFinalAuthenticationSessionStatus(_) >> null
        when:
        boolean isLoginComplete = mobileIdAuthService.isLoginComplete(sampleMobileIdSession)
        then:
        !isLoginComplete
    }


    def "IsLoginComplete: Mobile ID authentication response has some other response status"() {
        given:
        1 * poller.fetchFinalAuthenticationSessionStatus(_) >> getSampleMidSessionOther()
        when:
        boolean isLoginComplete = mobileIdAuthService.isLoginComplete(sampleMobileIdSession)
        then:
        !isLoginComplete
    }

    def "IsLoginComplete: User has cancelled login operation"() {
        given:
        1 * poller.fetchFinalAuthenticationSessionStatus(_) >> { throw new MidUserCancellationException() }
        when:
        mobileIdAuthService.isLoginComplete(sampleMobileIdSession)
        then:
        thrown(MobileIdException)
    }

    def "IsLoginComplete: User is not a MID client"() {
        given:
        1 * poller.fetchFinalAuthenticationSessionStatus(_) >> { throw new MidNotMidClientException() }
        when:
        mobileIdAuthService.isLoginComplete(sampleMobileIdSession)
        then:
        def exception = thrown(MobileIdNotMidClientException)
        exception.errorsResponse.errors*.code == ["mobile.id.certificates.revoked"]
    }

    def "StartLogin: a phone and personal code Mobile-ID does not pair is reported as such"() {
        given:
        1 * connector.authenticate(_) >> { throw new MidNotMidClientException() }
        when:
        mobileIdAuthService.startLogin(sampleLongPhoneNumber, sampleIdCode)
        then:
        def exception = thrown(MobileIdNotMidClientException)
        exception.errorsResponse.errors*.code == ["mobile.id.certificates.revoked"]
    }

    def "IsLoginComplete: User did not type in PIN code before session timeout"() {
        given:
        1 * poller.fetchFinalAuthenticationSessionStatus(_) >> { throw new MidSessionTimeoutException() }
        when:
        mobileIdAuthService.isLoginComplete(sampleMobileIdSession)
        then:
        thrown(MobileIdException)
    }

    def "IsLoginComplete: Unable to reach phone/SIM card"() {
        given:
        1 * poller.fetchFinalAuthenticationSessionStatus(_) >> { throw new MidPhoneNotAvailableException() }
        when:
        mobileIdAuthService.isLoginComplete(sampleMobileIdSession)
        then:
        thrown(MobileIdException)
    }

    def "IsLoginComplete: Error communicating with the phone/SIM card"() {
        given:
        1 * poller.fetchFinalAuthenticationSessionStatus(_) >> { throw new MidDeliveryException() }
        when:
        mobileIdAuthService.isLoginComplete(sampleMobileIdSession)
        then:
        thrown(MobileIdException)
    }

    def "IsLoginComplete: Mobile-ID configuration invalid"() {
        given:
        1 * poller.fetchFinalAuthenticationSessionStatus(_) >> { throw new MidInvalidUserConfigurationException() }
        when:
        mobileIdAuthService.isLoginComplete(sampleMobileIdSession)
        then:
        thrown(MobileIdException)
    }

    def "IsLoginComplete: Integrator-side error with MID integration "() {
        given:
        1 * poller.fetchFinalAuthenticationSessionStatus(_) >> { throw new MidMissingOrInvalidParameterException("Invalid parameter") }
        when:
        mobileIdAuthService.isLoginComplete(sampleMobileIdSession)
        then:
        thrown(MobileIdException)
    }

    def "IsLoginComplete: MID service returned internal error"() {
        given:
        1 * poller.fetchFinalAuthenticationSessionStatus(_) >> { throw new MidInternalErrorException("Internal Error") }
        when:
        mobileIdAuthService.isLoginComplete(sampleMobileIdSession)
        then:
        thrown(MobileIdException)
    }
}
