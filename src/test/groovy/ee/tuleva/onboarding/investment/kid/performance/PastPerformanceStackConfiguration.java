package ee.tuleva.onboarding.investment.kid.performance;

import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Import;

@TestConfiguration
@Import({PastPerformanceConfiguration.class, PastPerformanceService.class})
public class PastPerformanceStackConfiguration {}
