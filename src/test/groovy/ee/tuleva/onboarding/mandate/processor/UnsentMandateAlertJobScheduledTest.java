package ee.tuleva.onboarding.mandate.processor;

import ee.tuleva.onboarding.config.ScheduledTest;
import ee.tuleva.onboarding.deadline.MandateDeadlinesService;
import ee.tuleva.onboarding.mandate.MandateRepository;
import ee.tuleva.onboarding.notification.OperationsNotificationService;
import java.time.Clock;
import org.junit.jupiter.api.Test;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

@ScheduledTest(UnsentMandateAlertJob.class)
@ActiveProfiles("production")
class UnsentMandateAlertJobScheduledTest {

  @MockitoBean MandateProcessRepository mandateProcessRepository;
  @MockitoBean MandateRepository mandateRepository;
  @MockitoBean MandateProcessorService mandateProcessor;
  @MockitoBean MandateDeadlinesService mandateDeadlinesService;
  @MockitoBean OperationsNotificationService notificationService;
  @MockitoBean Clock clock;

  @Test
  void cronExpressionsResolve() {}
}
