package ee.tuleva.onboarding.investment.fees;

import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Import;

@TestConfiguration
@Import({
  FeeRateRepository.class,
  DepotFeeTierRepository.class,
  FeeAccrualRepository.class,
  FeeChargedToFundPolicy.class,
  ManagementFeeRateTable.class
})
public class FeesStackConfiguration {}
