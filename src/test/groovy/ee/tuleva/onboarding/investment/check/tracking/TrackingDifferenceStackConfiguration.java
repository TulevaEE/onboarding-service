package ee.tuleva.onboarding.investment.check.tracking;

import static org.mockito.Mockito.mock;

import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.bean.override.mockito.MockReset;

@TestConfiguration
@Import({
  TrackingDifferenceService.class,
  TrackingDifferenceCalculator.class,
  ConsecutiveBreachTracker.class,
  SecurityDataBuilder.class,
  HoldingPrices.class,
  NavReportHoldings.class,
  NavNetAssets.class,
  BenchmarkCheckBuilder.class,
  BenchmarkPrices.class,
  BenchmarkLegResolver.class,
  StaleFundReturnDetector.class,
  MissingNavClassifier.class,
  NavTrackingDifferenceGate.class,
  TdAttributionStaleness.class
})
public class TrackingDifferenceStackConfiguration {

  @Bean
  TrackingDifferenceNotifier trackingDifferenceNotifier() {
    return mock(TrackingDifferenceNotifier.class, MockReset.after());
  }
}
