package ee.tuleva.onboarding.investment.check.health;

import static org.mockito.Mockito.mock;

import ee.tuleva.onboarding.fund.FundNavValues;
import ee.tuleva.onboarding.ledger.TradeSettlementBookings;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.bean.override.mockito.MockReset;

@TestConfiguration
@Import({
  BankBalanceChecker.class,
  QuantityChangeChecker.class,
  NavUnitImpactChecker.class,
  UnsettledTradesChecker.class,
  PositionBankReconciliationChecker.class,
  TradeSettlementBookings.class
})
public class HealthCheckStackConfiguration {

  @Bean
  FundNavValues fundNavValues() {
    return mock(FundNavValues.class, MockReset.after());
  }
}
