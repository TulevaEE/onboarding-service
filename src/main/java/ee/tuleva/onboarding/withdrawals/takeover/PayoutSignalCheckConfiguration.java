package ee.tuleva.onboarding.withdrawals.takeover;

import static ee.tuleva.onboarding.withdrawals.takeover.TakeoverSignal.CONTACT_CHANGED;
import static ee.tuleva.onboarding.withdrawals.takeover.TakeoverSignal.FOREIGN_COUNTRY;
import static ee.tuleva.onboarding.withdrawals.takeover.TakeoverSignal.LARGE_PAYOUT;
import static ee.tuleva.onboarding.withdrawals.takeover.TakeoverSignal.NEW_IBAN;

import java.util.Map;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
class PayoutSignalCheckConfiguration {

  @Bean
  Map<TakeoverSignal, PayoutSignalCheck> payoutSignalChecks(
      final PayoutLargePayoutCheck largePayout,
      final PayoutNewIbanCheck newIban,
      final PayoutContactChangeCheck contactChange,
      final PayoutCountryCheck country) {
    return Map.of(
        LARGE_PAYOUT, largePayout,
        NEW_IBAN, newIban,
        CONTACT_CHANGED, contactChange,
        FOREIGN_COUNTRY, country);
  }
}
