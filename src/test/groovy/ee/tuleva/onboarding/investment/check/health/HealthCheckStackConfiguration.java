package ee.tuleva.onboarding.investment.check.health;

import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Import;

@TestConfiguration
@Import({
  BankBalanceChecker.class,
  QuantityChangeChecker.class,
  NavUnitImpactChecker.class,
  UnsettledTradesChecker.class
})
public class HealthCheckStackConfiguration {}
