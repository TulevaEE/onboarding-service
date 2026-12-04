package ee.tuleva.onboarding.investment.transaction.ingest;

import ee.tuleva.onboarding.investment.config.InvestmentParameterRepository;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Import;

@TestConfiguration
@Import({
  SebOrderFills.class,
  QuantityAmountValidator.class,
  TransactionMatchingPolicy.class,
  InvestmentParameterRepository.class
})
public class OrderFillsSlice {}
