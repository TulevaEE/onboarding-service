package ee.tuleva.onboarding.withdrawals.takeover;

import static ee.tuleva.onboarding.withdrawals.takeover.PayoutCountryCheck.CountryMeasurement.ESTONIA;
import static ee.tuleva.onboarding.withdrawals.takeover.PayoutCountryCheck.CountryMeasurement.FOREIGN;
import static ee.tuleva.onboarding.withdrawals.takeover.PayoutCountryCheck.CountryMeasurement.ORIGIN_UNKNOWN;

import ee.tuleva.onboarding.auth.ClientOrigin;
import org.springframework.stereotype.Component;

@Component
class PayoutCountryCheck implements PayoutSignalCheck {

  private static final String ESTONIAN_COUNTRY_CODE = "EE";

  enum CountryMeasurement implements SignalMeasurement {
    ESTONIA,
    FOREIGN,
    ORIGIN_UNKNOWN;

    @Override
    public boolean fires() {
      return this == FOREIGN;
    }

    @Override
    public boolean determinable() {
      return fires() || this == ESTONIA;
    }
  }

  @Override
  public CountryMeasurement measure(SignedPayoutBatch batch) {
    ClientOrigin signedFrom = batch.signedFrom();
    if (signedFrom == null) {
      return ORIGIN_UNKNOWN;
    }
    return signedFrom.knownCountry().filter(ESTONIAN_COUNTRY_CODE::equals).isPresent()
        ? ESTONIA
        : FOREIGN;
  }
}
