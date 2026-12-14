package ee.tuleva.onboarding.withdrawals.takeover;

import static ee.tuleva.onboarding.withdrawals.takeover.PayoutCountryCheck.CountryMeasurement.ESTONIA;
import static ee.tuleva.onboarding.withdrawals.takeover.PayoutCountryCheck.CountryMeasurement.FOREIGN;
import static ee.tuleva.onboarding.withdrawals.takeover.PayoutCountryCheck.CountryMeasurement.ORIGIN_UNKNOWN;
import static ee.tuleva.onboarding.withdrawals.takeover.SignedPayoutBatchFixture.aSignedPayoutBatch;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

import ee.tuleva.onboarding.auth.ClientOrigin;
import ee.tuleva.onboarding.withdrawals.takeover.PayoutCountryCheck.CountryMeasurement;
import java.util.List;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;

class PayoutCountryCheckTest {

  private final PayoutCountryCheck check = new PayoutCountryCheck();

  @Test
  void aPayoutSignedFromEstoniaIsNotFromAForeignCountry() {
    assertThat(check.measure(signedFrom("EE"))).isEqualTo(ESTONIA);
  }

  @Test
  void aPayoutSignedFromAnotherCountryIsFromAForeignCountry() {
    assertThat(check.measure(signedFrom("FI"))).isEqualTo(FOREIGN);
  }

  @Test
  void aPayoutSignedFromNoKnownCountryIsNotKnownToComeFromEstonia() {
    assertThat(check.measure(signedFrom(null))).isEqualTo(FOREIGN);
  }

  @Test
  void aPayoutWhoseSigningRequestWasNeverReadCannotBeJudgedByItsCountry() {
    assertThat(check.measure(aSignedPayoutBatch().signedFrom(null).build()))
        .isEqualTo(ORIGIN_UNKNOWN);
  }

  @Test
  void aPayoutSignedThroughTorIsNotKnownToComeFromEstonia() {
    assertThat(check.measure(signedFrom("T1"))).isEqualTo(FOREIGN);
  }

  @Test
  void theCountryIsReadAsTheTkfCountryHoldReadsIt() {
    assertThat(check.measure(signedFrom(" ee "))).isEqualTo(ESTONIA);
  }

  @Test
  void onlyAForeignOriginFiresAndOnlyAnUnknownOneCannotBeDetermined() {
    assertThat(List.of(ESTONIA, FOREIGN, ORIGIN_UNKNOWN))
        .extracting(CountryMeasurement::fires, CountryMeasurement::determinable)
        .containsExactly(tuple(false, true), tuple(true, true), tuple(false, false));
  }

  private static SignedPayoutBatch signedFrom(@Nullable String country) {
    return aSignedPayoutBatch()
        .signedFrom(new ClientOrigin("192.0.2.10", country, "Mozilla/5.0 (test)"))
        .build();
  }
}
