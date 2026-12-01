package ee.tuleva.onboarding.comparisons.returns;

import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Import;

@TestConfiguration
@Import(FundPriceTiming.class)
public class ReturnsJpaTestConfiguration {}
