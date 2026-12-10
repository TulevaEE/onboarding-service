package ee.tuleva.onboarding.investment.fees.rate;

import ee.tuleva.onboarding.comparisons.fundvalue.EcbReferenceRates;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Import;

@TestConfiguration
@Import({
  InstrumentOcfService.class,
  AgreementRates.class,
  AccrualRates.class,
  InstrumentFeeAgreementRepository.class,
  InstrumentFeeRateRepository.class,
  MonthVolumeReader.class,
  RebateCalculator.class,
  ProviderMinimumGate.class,
  ProviderMinimumRepository.class,
  EcbReferenceRates.class
})
public class InstrumentOcfStackConfiguration {}
