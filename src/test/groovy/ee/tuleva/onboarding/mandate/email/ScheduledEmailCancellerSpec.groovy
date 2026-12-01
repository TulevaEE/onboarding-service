package ee.tuleva.onboarding.mandate.email

import ee.tuleva.onboarding.notification.email.EmailPersistenceService
import ee.tuleva.onboarding.notification.email.EmailType
import ee.tuleva.onboarding.mandate.Mandate
import ee.tuleva.onboarding.mandate.event.AfterMandateSignedEvent
import ee.tuleva.onboarding.user.User
import ee.tuleva.onboarding.user.UserCreatedEvent
import spock.lang.Specification

import static ee.tuleva.onboarding.auth.ClientOrigin.UNKNOWN
import static ee.tuleva.onboarding.auth.UserFixture.sampleUser

class ScheduledEmailCancellerSpec extends Specification {

  EmailPersistenceService emailPersistenceService = Mock()
  ScheduledEmailCanceller scheduledEmailCanceller = new ScheduledEmailCanceller(emailPersistenceService)

  def "cancels second pillar scheduled emails when mandate signed"() {
    given:
    User user = Mock()
    Mandate mandate = new Mandate(pillar: pillar)
    AfterMandateSignedEvent event = new AfterMandateSignedEvent(new Object(), user, mandate, Locale.ENGLISH, UNKNOWN)

    when:
    scheduledEmailCanceller.cancelEmail(event)

    then:
    callCount * emailPersistenceService.cancel(user, EmailType.THIRD_PILLAR_SUGGEST_SECOND)

    where:
    pillar | callCount
    2      | 1
    3      | 0
  }

  def "cancels the pending second pillar letter when its recipient creates an account"() {
    given:
    User user = sampleUser().build()

    when:
    scheduledEmailCanceller.cancelSecondPillarLetter(new UserCreatedEvent(user))

    then:
    1 * emailPersistenceService.cancel(user, EmailType.THIRD_PILLAR_SUGGEST_SECOND)
  }
}
