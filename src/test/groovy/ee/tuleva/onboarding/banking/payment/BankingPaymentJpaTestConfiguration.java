package ee.tuleva.onboarding.banking.payment;

import static java.math.BigDecimal.ZERO;
import static org.mockito.Mockito.mock;

import ee.tuleva.onboarding.banking.BankAccounts;
import ee.tuleva.onboarding.banking.check.payment.PaymentCheckService;
import ee.tuleva.onboarding.banking.message.BookedBalanceReader;
import ee.tuleva.onboarding.banking.payment.PaymentSettlementCheckIT.FakeLedgerExpectations;
import ee.tuleva.onboarding.banking.statement.BankStatementExtractor;
import ee.tuleva.onboarding.banking.xml.Iso20022Marshaller;
import ee.tuleva.onboarding.deadline.PublicHolidays;
import ee.tuleva.onboarding.notification.OperationsNotificationService;
import ee.tuleva.onboarding.time.ClockConfig;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.bean.override.mockito.MockReset;

@TestConfiguration
@Import({
  BriefedBatches.class,
  PaymentCheckService.class,
  PaymentApprovalBriefService.class,
  BatchTies.class,
  BookedBalanceReader.class,
  BankStatementExtractor.class,
  Iso20022Marshaller.class,
  PaymentApprovalReminder.class,
  PaymentAccounts.class,
  PaymentSettlementCheck.class,
  LedgerTies.class,
  PublicHolidays.class,
  ClockConfig.class
})
class BankingPaymentJpaTestConfiguration {

  @Bean
  BankAccounts bankAccounts() {
    return mock(BankAccounts.class, MockReset.after());
  }

  @Bean
  OperationsNotificationService notificationService() {
    return mock(OperationsNotificationService.class, MockReset.after());
  }

  @Bean
  HeldPayouts nothingHeld() {
    return batchId -> ZERO;
  }

  @Bean
  FakeLedgerExpectations ledgerExpectations() {
    return new FakeLedgerExpectations();
  }
}
