package ee.tuleva.onboarding.investment;

import static org.mockito.Mockito.mock;

import ee.tuleva.onboarding.investment.check.tracking.BenchmarkLegStackConfiguration;
import ee.tuleva.onboarding.investment.fees.ocf.OcfPublicationReadConfiguration;
import ee.tuleva.onboarding.investment.kid.KidStackConfiguration;
import ee.tuleva.onboarding.investment.kid.performance.PastPerformanceStackConfiguration;
import ee.tuleva.onboarding.investment.transaction.ingest.SebFundConfirmationSlice;
import ee.tuleva.onboarding.notification.OperationsNotificationService;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.bean.override.mockito.MockReset;

@TestConfiguration
@Import({
  KidStackConfiguration.class,
  PastPerformanceStackConfiguration.class,
  OcfPublicationReadConfiguration.class,
  BenchmarkLegStackConfiguration.class,
  SebFundConfirmationSlice.class
})
public class MarketDataStackConfiguration {

  @Bean
  SettableClock clock() {
    return new SettableClock();
  }

  @Bean
  OperationsNotificationService operationsNotificationService() {
    return mock(OperationsNotificationService.class, MockReset.after());
  }
}
