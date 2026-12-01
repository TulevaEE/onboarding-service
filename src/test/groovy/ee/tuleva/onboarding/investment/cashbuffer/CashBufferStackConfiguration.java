package ee.tuleva.onboarding.investment.cashbuffer;

import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Import;

@TestConfiguration
@Import({
  CashBufferReviewService.class,
  CashBufferReviewRepository.class,
  CashBufferReviewNotifier.class,
  CashBufferParameters.class,
  ChargedFeeAccruals.class,
  FlowWindowReader.class
})
public class CashBufferStackConfiguration {}
