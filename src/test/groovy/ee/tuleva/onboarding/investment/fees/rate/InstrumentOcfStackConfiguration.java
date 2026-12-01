package ee.tuleva.onboarding.investment.fees.rate;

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
  RebateCalculator.class
})
public class InstrumentOcfStackConfiguration {}
