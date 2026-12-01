package ee.tuleva.onboarding.investment.check.rebalance;

import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Import;

@TestConfiguration
@Import({
  RebalanceWindows.class,
  RebalanceAnnouncements.class,
  RebalanceTrades.class,
  NavWeightsReader.class
})
public class RebalanceStackConfiguration {}
