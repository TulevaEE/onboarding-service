package ee.tuleva.onboarding.mandate

import ee.tuleva.onboarding.mandate.event.AfterMandateSignedEvent
import spock.lang.Specification

import static ee.tuleva.onboarding.auth.ClientOrigin.UNKNOWN
import static ee.tuleva.onboarding.auth.UserFixture.sampleUser
import static ee.tuleva.onboarding.mandate.MandateFixture.sampleMandate
import static java.util.Locale.ENGLISH

class ContactDetailsUpdaterSpec extends Specification {

    MandateContacts mandateContacts = Mock()
    ContactDetailsUpdater contactDetailsUpdater = new ContactDetailsUpdater(mandateContacts)

    def "updates user address after mandate is created"() {
        given:
        def user = sampleUser().build()
        def mandate = sampleMandate()
        def locale = ENGLISH
        def event = new AfterMandateSignedEvent(this, user, mandate, locale, UNKNOWN)

        when:
        contactDetailsUpdater.updateAddress(event)

        then:
        1 * mandateContacts.updateContactDetails(user, user.email, user.phoneNumber, mandate.address)
    }
}
