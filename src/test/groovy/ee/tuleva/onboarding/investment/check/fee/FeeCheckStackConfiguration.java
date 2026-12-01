package ee.tuleva.onboarding.investment.check.fee;

import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Import;

@TestConfiguration
@Import({
  BlackrockAdjustmentAfterRebateChecker.class,
  InstrumentRateCoverageChecker.class,
  KidAfterFeeChangeChecker.class,
  PensionikeskusManagementFeeChecker.class,
  PensionikeskusOngoingChargesChecker.class
})
public class FeeCheckStackConfiguration {}
