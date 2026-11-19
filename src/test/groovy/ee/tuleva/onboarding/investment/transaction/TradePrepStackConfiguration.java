package ee.tuleva.onboarding.investment.transaction;

import static org.mockito.Mockito.mock;

import ee.tuleva.onboarding.ledger.RegistrarCashFlowRepository;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.bean.override.mockito.MockReset;

@TestConfiguration
@Import({
  TradePrepInputGates.class,
  TradePrepPevaRavaGate.class,
  TradePrepInputGateNotifier.class,
  R16OutflowReader.class,
  RegistrarCashFlowRepository.class
})
public class TradePrepStackConfiguration {

  @Bean
  TradePrepPriceGate tradePrepPriceGate() {
    return mock(TradePrepPriceGate.class, MockReset.after());
  }

  @Bean
  TradePrepPositionGate tradePrepPositionGate() {
    return mock(TradePrepPositionGate.class, MockReset.after());
  }
}
