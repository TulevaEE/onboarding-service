package ee.tuleva.onboarding.mandate.event

import ee.tuleva.onboarding.auth.ClientOrigin
import ee.tuleva.onboarding.event.TrackableEvent
import ee.tuleva.onboarding.mandate.Mandate
import ee.tuleva.onboarding.user.User
import org.springframework.context.ApplicationEventPublisher
import spock.lang.Specification

import static ee.tuleva.onboarding.auth.UserFixture.sampleUser
import static ee.tuleva.onboarding.event.TrackableEventType.MANDATE_SUCCESSFUL
import static ee.tuleva.onboarding.mandate.MandateFixture.sampleMandate

class MandateSuccessfulEventBroadcasterSpec extends Specification {

  ApplicationEventPublisher eventPublisher = Mock()
  MandateSuccessfulEventBroadcaster service = new MandateSuccessfulEventBroadcaster(eventPublisher)

  def "Broadcast mandate successful event with the address, country and browser it was signed from"() {
    given:
    User user = sampleUser
    Mandate mandate = sampleMandate().tap { it.pillar = pillar }
    def origin = new ClientOrigin("203.0.113.7", "EE", "Mozilla/5.0")
    def event = new AfterMandateSignedEvent(this, user, mandate, Locale.ENGLISH, origin)

    when:
    service.publishMandateSuccessfulEvent(event)

    then:
    1 * eventPublisher.publishEvent(new TrackableEvent(user, MANDATE_SUCCESSFUL, eventData))

    where:
    pillar | eventData
    2      | [pillar: 2, ipAddress: "203.0.113.7", country: "EE", userAgent: "Mozilla/5.0"]
    3      | [pillar: 3, ipAddress: "203.0.113.7", country: "EE", userAgent: "Mozilla/5.0"]
  }
}
