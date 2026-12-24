package ee.tuleva.onboarding.investment.transaction.ingest;

import ee.tuleva.onboarding.config.ScheduledTest;
import org.junit.jupiter.api.Test;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

@ScheduledTest(OrderEmailCopyImportJob.class)
@ActiveProfiles("production")
class OrderEmailCopyImportJobScheduledTest {

  @MockitoBean OrderEmailCopyImporter importer;

  @Test
  void cronExpressionsResolve() {}
}
