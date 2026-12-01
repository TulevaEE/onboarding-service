package ee.tuleva.onboarding.savings.fund;

import ee.tuleva.onboarding.deadline.EstonianClockConfiguration;
import ee.tuleva.onboarding.deadline.PublicHolidays;
import ee.tuleva.onboarding.ledger.SavingsFundLedgerStackConfiguration;
import ee.tuleva.onboarding.party.ParentChildLinkService;
import ee.tuleva.onboarding.savings.SavingFundDeadlinesService;
import ee.tuleva.onboarding.savings.fund.gift.GiftJpaTestConfiguration;
import ee.tuleva.onboarding.savings.fund.reminder.ReminderJpaTestConfiguration;
import ee.tuleva.onboarding.time.ClockConfig;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Import;

@TestConfiguration
@Import({
  SavingsFundLedgerStackConfiguration.class,
  SavingsFundLedgerExpectations.class,
  SavingsFundOnboardingRepository.class,
  OpenedAccountRepository.class,
  SavingFundPaymentRepository.class,
  SavingFundPaymentCancellationService.class,
  SavingFundStandingOrders.class,
  SavingFundDeadlinesService.class,
  PublicHolidays.class,
  ClockConfig.class,
  EstonianClockConfiguration.class,
  ParentChildLinkService.class,
  ReminderJpaTestConfiguration.class,
  GiftJpaTestConfiguration.class
})
public class SavingsFundJpaTestConfiguration {}
