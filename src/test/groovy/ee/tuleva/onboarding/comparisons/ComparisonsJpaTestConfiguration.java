package ee.tuleva.onboarding.comparisons;

import ee.tuleva.onboarding.comparisons.fundvalue.PriorityPriceProvider;
import ee.tuleva.onboarding.comparisons.fundvalue.persistence.JdbcFundValueRepository;
import ee.tuleva.onboarding.comparisons.fundvalue.retrieval.AdjustedAcwiIndexRetriever;
import ee.tuleva.onboarding.comparisons.returns.ReturnsJpaTestConfiguration;
import ee.tuleva.onboarding.instrument.InstrumentReferenceService;
import ee.tuleva.onboarding.time.ClockConfig;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.ComponentScan;
import org.springframework.context.annotation.Import;

@TestConfiguration
@ComponentScan(basePackageClasses = InstrumentReferenceService.class)
@Import({
  JdbcFundValueRepository.class,
  PriorityPriceProvider.class,
  AdjustedAcwiIndexRetriever.class,
  ReturnsJpaTestConfiguration.class,
  ClockConfig.class
})
public class ComparisonsJpaTestConfiguration {}
