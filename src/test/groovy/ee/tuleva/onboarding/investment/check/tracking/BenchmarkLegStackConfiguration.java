package ee.tuleva.onboarding.investment.check.tracking;

import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Import;

@TestConfiguration
@Import(BenchmarkLegResolver.class)
public class BenchmarkLegStackConfiguration {}
