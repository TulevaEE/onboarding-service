package ee.tuleva.onboarding.investment.kid;

import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Import;

@TestConfiguration
@Import({
  IndexOnlyKidSeries.class,
  KidConfiguration.class,
  KidFiguresService.class,
  PerformanceScenarioCalculator.class,
  StressScenarioCalculator.class,
  ScenarioPresentation.class,
  CostsOverTimeCalculator.class,
  KidCalculationRepository.class,
  KidPrintedFiguresRepository.class,
  KidDisclosureRepository.class,
  KidInForceReviewer.class,
  KidCalculationService.class,
  TransactionCostRepository.class,
  OcfInForceReader.class,
  SlackKidCalculationNotifier.class,
  KidPublicationRepository.class,
  KidPublicationService.class,
  KidCalculationReader.class
})
public class KidStackConfiguration {}
