package ee.tuleva.onboarding.investment.fees.ocf;

import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Import;

@TestConfiguration
@Import({
  OcfSnapshotRepository.class,
  OcfPublicationRepository.class,
  OcfExceptionRepository.class,
  OcfKidReviewRepository.class,
  HistoricalTransactionFeeRepository.class,
  KidComparisons.class,
  KidOngoingChargesFigures.class,
  KidsInForce.class
})
public class OcfStackConfiguration {}
