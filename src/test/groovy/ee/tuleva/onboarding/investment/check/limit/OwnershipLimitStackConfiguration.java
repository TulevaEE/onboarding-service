package ee.tuleva.onboarding.investment.check.limit;

import static org.mockito.Mockito.mock;

import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.bean.override.mockito.MockReset;

@TestConfiguration
@Import({
  OwnershipLimitCheckService.class,
  OwnershipLimitChecker.class,
  OwnershipLimitProvider.class,
  RecordedOwnershipBasis.class,
  HeldSecurities.class,
  UnderlyingFunds.class,
  NavReportPositionProvider.class,
  LimitCheckEventWriter.class,
  StaleFundSizes.class
})
public class OwnershipLimitStackConfiguration {

  @Bean
  EODHDFundSizeClient fundSizeClient() {
    return mock(EODHDFundSizeClient.class, MockReset.after());
  }
}
