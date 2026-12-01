package ee.tuleva.onboarding.analytics;

import static org.mockito.Mockito.mock;

import ee.tuleva.onboarding.analytics.earlywithdrawals.AnalyticsEarlyWithdrawalsRepository;
import ee.tuleva.onboarding.analytics.leavers.ExchangeTransactionLeaversRepository;
import ee.tuleva.onboarding.analytics.paymentrate.PaymentRateAbandonmentRepository;
import ee.tuleva.onboarding.analytics.secondpillar.SecondPillarAbandonmentRepository;
import ee.tuleva.onboarding.deadline.MandateDeadlinesService;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.bean.override.mockito.MockReset;

@TestConfiguration
@Import({
  AnalyticsEarlyWithdrawalsRepository.class,
  ExchangeTransactionLeaversRepository.class,
  PaymentRateAbandonmentRepository.class,
  SecondPillarAbandonmentRepository.class
})
public class AnalyticsJdbcTestConfiguration {

  @Bean
  MandateDeadlinesService mandateDeadlinesService() {
    return mock(MandateDeadlinesService.class, MockReset.after());
  }
}
