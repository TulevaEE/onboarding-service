package ee.tuleva.onboarding.investment;

import static org.mockito.Mockito.mock;
import static org.springframework.context.annotation.FilterType.REGEX;

import ee.tuleva.onboarding.banking.BankAccounts;
import ee.tuleva.onboarding.banking.message.BookedBalanceReader;
import ee.tuleva.onboarding.banking.statement.BankStatementExtractor;
import ee.tuleva.onboarding.banking.xml.Iso20022Marshaller;
import ee.tuleva.onboarding.comparisons.fundvalue.FundValueProvider;
import ee.tuleva.onboarding.comparisons.fundvalue.PositionPriceResolver;
import ee.tuleva.onboarding.comparisons.fundvalue.PriorityPriceProvider;
import ee.tuleva.onboarding.deadline.BusinessDays;
import ee.tuleva.onboarding.deadline.PublicHolidays;
import ee.tuleva.onboarding.instrument.InstrumentReferenceService;
import ee.tuleva.onboarding.investment.calendar.EstonianCalendar;
import ee.tuleva.onboarding.investment.cashbuffer.CashBufferStackConfiguration;
import ee.tuleva.onboarding.investment.check.fee.FeeCheckStackConfiguration;
import ee.tuleva.onboarding.investment.check.health.HealthCheckStackConfiguration;
import ee.tuleva.onboarding.investment.check.limit.OwnershipLimitStackConfiguration;
import ee.tuleva.onboarding.investment.check.rebalance.RebalanceStackConfiguration;
import ee.tuleva.onboarding.investment.check.tracking.TrackingDifferenceStackConfiguration;
import ee.tuleva.onboarding.investment.config.InvestmentParameterRepository;
import ee.tuleva.onboarding.investment.fees.FeesStackConfiguration;
import ee.tuleva.onboarding.investment.fees.ocf.OcfStackConfiguration;
import ee.tuleva.onboarding.investment.fees.rate.InstrumentOcfStackConfiguration;
import ee.tuleva.onboarding.investment.fees.rate.SettledHoldings;
import ee.tuleva.onboarding.investment.report.CsvToJsonConverter;
import ee.tuleva.onboarding.investment.report.InvestmentReportService;
import ee.tuleva.onboarding.investment.transaction.TransactionStackConfiguration;
import ee.tuleva.onboarding.investment.transaction.ingest.TransactionIngestStackConfiguration;
import ee.tuleva.onboarding.ledger.NavFeeAccrualLedger;
import ee.tuleva.onboarding.ledger.NavLedgerRepository;
import ee.tuleva.onboarding.notification.OperationsNotificationService;
import ee.tuleva.onboarding.pipeline.PipelineTracker;
import ee.tuleva.onboarding.savings.FundNavQueryService;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.ComponentScan;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.bean.override.mockito.MockReset;
import tools.jackson.databind.json.JsonMapper;

@TestConfiguration
@Import({
  CashBufferStackConfiguration.class,
  FeeCheckStackConfiguration.class,
  HealthCheckStackConfiguration.class,
  OwnershipLimitStackConfiguration.class,
  RebalanceStackConfiguration.class,
  TrackingDifferenceStackConfiguration.class,
  FeesStackConfiguration.class,
  OcfStackConfiguration.class,
  InstrumentOcfStackConfiguration.class,
  TransactionIngestStackConfiguration.class,
  TransactionStackConfiguration.class,
  InvestmentParameterRepository.class,
  InvestmentReportService.class,
  CsvToJsonConverter.class,
  FundNavQueryService.class,
  PublicHolidays.class,
  BusinessDays.class,
  EstonianCalendar.class,
  BookedBalanceReader.class,
  BankStatementExtractor.class,
  Iso20022Marshaller.class,
  NavFeeAccrualLedger.class,
  NavLedgerRepository.class
})
@ComponentScan(
    basePackages = "ee.tuleva.onboarding.ledger",
    useDefaultFilters = false,
    includeFilters =
        @ComponentScan.Filter(
            type = REGEX,
            pattern =
                "ee\\.tuleva\\.onboarding\\.ledger\\.(FundBankLedger|LedgerAccountService"
                    + "|LedgerTransactionService|UserUnitBalanceGuard"
                    + "|RegistrarCashFlowRepository)"))
public class InvestmentStackConfiguration {

  @Bean
  SettableClock clock() {
    return new SettableClock();
  }

  @Bean
  JsonMapper jsonMapper() {
    return JsonMapper.builder().build();
  }

  @Bean
  OperationsNotificationService operationsNotificationService() {
    return mock(OperationsNotificationService.class, MockReset.after());
  }

  @Bean
  BankAccounts bankAccounts() {
    return mock(BankAccounts.class, MockReset.after());
  }

  @Bean
  FundValueProvider fundValueProvider() {
    return mock(FundValueProvider.class, MockReset.after());
  }

  @Bean
  InstrumentReferenceService instrumentReferenceService() {
    return mock(InstrumentReferenceService.class, MockReset.after());
  }

  @Bean
  PositionPriceResolver positionPriceResolver() {
    return mock(PositionPriceResolver.class, MockReset.after());
  }

  @Bean
  PriorityPriceProvider priorityPriceProvider() {
    return mock(PriorityPriceProvider.class, MockReset.after());
  }

  @Bean
  SettledHoldings settledHoldings() {
    return mock(SettledHoldings.class, MockReset.after());
  }

  @Bean
  PipelineTracker pipelineTracker() {
    return mock(PipelineTracker.class, MockReset.after());
  }
}
