package ee.tuleva.onboarding.user;

import ee.tuleva.onboarding.time.ClockConfig;
import ee.tuleva.onboarding.user.contact.ContactChangeRecorder;
import ee.tuleva.onboarding.user.contact.ContactChangeRepository;
import ee.tuleva.onboarding.user.name.NameChangeRecorder;
import ee.tuleva.onboarding.user.name.NameChangeRepository;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Import;

@TestConfiguration
@Import({
  UserService.class,
  ContactChangeRecorder.class,
  ContactChangeRepository.class,
  NameChangeRecorder.class,
  NameChangeRepository.class,
  ClockConfig.class
})
public class UserJpaTestConfiguration {}
