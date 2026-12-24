package ee.tuleva.onboarding.savings.fund.nav;

import ee.tuleva.onboarding.config.ScheduledTest;
import ee.tuleva.onboarding.deadline.PublicHolidays;
import ee.tuleva.onboarding.notification.OperationsNotificationService;
import java.time.Clock;
import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

@ScheduledTest(HeldNavReminderJob.class)
@Import(PublicHolidays.class)
@ActiveProfiles("production")
class HeldNavReminderJobScheduledTest {

  @MockitoBean NavReportRepository navReportRepository;
  @MockitoBean SavingsFundPublicNav savingsFundPublicNav;
  @MockitoBean OperationsNotificationService notificationService;
  @MockitoBean Clock clock;

  @Test
  void cronExpressionResolves() {}
}
