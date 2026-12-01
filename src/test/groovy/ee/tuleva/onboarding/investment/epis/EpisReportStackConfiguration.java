package ee.tuleva.onboarding.investment.epis;

import static org.mockito.Mockito.mock;

import ee.tuleva.onboarding.deadline.PublicHolidays;
import ee.tuleva.onboarding.investment.SettableClock;
import ee.tuleva.onboarding.investment.calendar.EstonianCalendar;
import ee.tuleva.onboarding.investment.calendar.Target2Calendar;
import ee.tuleva.onboarding.investment.config.InvestmentParameterRepository;
import ee.tuleva.onboarding.investment.epis.parser.EpisCsvParser;
import ee.tuleva.onboarding.investment.epis.parser.R16ReportParser;
import ee.tuleva.onboarding.investment.epis.parser.R17ReportParser;
import ee.tuleva.onboarding.investment.epis.parser.R21ReportParser;
import ee.tuleva.onboarding.investment.epis.parser.R45ReportParser;
import ee.tuleva.onboarding.investment.transaction.TradePrepStackConfiguration;
import ee.tuleva.onboarding.notification.OperationsNotificationService;
import ee.tuleva.onboarding.savings.FundNavQueryService;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.bean.override.mockito.MockReset;

@TestConfiguration
@Import({
  TradePrepStackConfiguration.class,
  EpisReportIngestionService.class,
  R45ReportService.class,
  OwnFundNavProvider.class,
  PevaRavaPeriodService.class,
  R16FlowCalculationService.class,
  R16PhaseCalculator.class,
  EpisCsvParser.class,
  R16ReportParser.class,
  R17ReportParser.class,
  R21ReportParser.class,
  R45ReportParser.class,
  Target2Calendar.class,
  EstonianCalendar.class,
  PublicHolidays.class
})
public class EpisReportStackConfiguration {

  @Bean
  SettableClock clock() {
    return new SettableClock();
  }

  @Bean
  FundNavQueryService fundNavQueryService() {
    return mock(FundNavQueryService.class, MockReset.after());
  }

  @Bean
  InvestmentParameterRepository investmentParameterRepository() {
    return mock(InvestmentParameterRepository.class, MockReset.after());
  }

  @Bean
  OperationsNotificationService operationsNotificationService() {
    return mock(OperationsNotificationService.class, MockReset.after());
  }
}
