package ee.tuleva.onboarding.investment.transaction;

import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Import;

@TestConfiguration
@Import({TradePrepInputGates.class, TradePrepInputGateNotifier.class, R16OutflowReader.class})
public class TradePrepStackConfiguration {}
