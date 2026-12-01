package ee.tuleva.onboarding.savings.fund.reminder;

import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Import;

@TestConfiguration
@Import({
  ChildOnboardingAbandonmentReminderRepository.class,
  FirstPaymentReminderRepository.class,
  PersonOnboardingAbandonmentReminderRepository.class
})
public class ReminderJpaTestConfiguration {}
