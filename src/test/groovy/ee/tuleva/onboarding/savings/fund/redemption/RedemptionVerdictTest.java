package ee.tuleva.onboarding.savings.fund.redemption;

import static ee.tuleva.onboarding.savings.fund.redemption.RedemptionHoldReason.ACCOUNT_TAKEOVER_SIGNALS;
import static ee.tuleva.onboarding.savings.fund.redemption.RedemptionHoldReason.HIGH_RISK;
import static ee.tuleva.onboarding.savings.fund.redemption.RedemptionHoldReason.REQUEST_COUNTRY_UNKNOWN;
import static ee.tuleva.onboarding.savings.fund.redemption.RedemptionHoldReason.REQUEST_FROM_ANOTHER_COUNTRY;
import static ee.tuleva.onboarding.savings.fund.redemption.RedemptionHoldReason.RESIDENCE_COUNTRY_UNKNOWN;
import static ee.tuleva.onboarding.savings.fund.redemption.RedemptionHoldReason.RESIDENCE_RECENTLY_CHANGED;
import static ee.tuleva.onboarding.savings.fund.redemption.RedemptionHoldReason.RISK_LEVEL_UNAVAILABLE;
import static ee.tuleva.onboarding.savings.fund.redemption.RedemptionHoldReason.SCREENING_UNAVAILABLE;
import static ee.tuleva.onboarding.savings.fund.redemption.RedemptionVerdict.CountryFinding.REQUESTED_FROM_ANOTHER_COUNTRY;
import static ee.tuleva.onboarding.savings.fund.redemption.RedemptionVerdict.Onboarding.NOT_CHECKED;
import static ee.tuleva.onboarding.savings.fund.redemption.RedemptionVerdict.Outcome.CLEAR;
import static ee.tuleva.onboarding.savings.fund.redemption.RedemptionVerdict.Outcome.FREEZE;
import static ee.tuleva.onboarding.savings.fund.redemption.RedemptionVerdict.Outcome.HOLD_PAYOUT;
import static ee.tuleva.onboarding.savings.fund.redemption.RedemptionVerdict.Outcome.RETRY;
import static ee.tuleva.onboarding.savings.fund.redemption.RedemptionVerdict.Risk.HIGH;
import static ee.tuleva.onboarding.savings.fund.redemption.RedemptionVerdict.Risk.NOT_ASKED;
import static ee.tuleva.onboarding.savings.fund.redemption.RedemptionVerdict.Risk.NOT_HIGH;
import static ee.tuleva.onboarding.savings.fund.redemption.RedemptionVerdict.TakeoverSignal.CONTACT_CHANGED;
import static ee.tuleva.onboarding.savings.fund.redemption.RedemptionVerdict.TakeoverSignal.LARGE_PAYOUT;
import static ee.tuleva.onboarding.savings.fund.redemption.RedemptionVerdict.TakeoverSignal.NEW_IBAN;
import static ee.tuleva.onboarding.savings.fund.redemption.RedemptionVerdict.holdReasons;
import static ee.tuleva.onboarding.savings.fund.redemption.RedemptionVerdict.outcome;
import static org.assertj.core.api.Assertions.assertThat;

import ee.tuleva.onboarding.savings.fund.redemption.RedemptionVerdict.CountryFinding;
import ee.tuleva.onboarding.savings.fund.redemption.RedemptionVerdict.Evidence;
import ee.tuleva.onboarding.savings.fund.redemption.RedemptionVerdict.Risk;
import ee.tuleva.onboarding.savings.fund.redemption.RedemptionVerdict.Screening;
import ee.tuleva.onboarding.savings.fund.redemption.RedemptionVerdict.TakeoverSignal;
import java.util.EnumSet;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;

class RedemptionVerdictTest {

  private static final int SIGNALS_THAT_HOLD = 3;

  @Test
  void asManyTakeoverSignalsAsHoldAPayoutHoldIt() {
    var evidence = clearPartyWith(Set.of(LARGE_PAYOUT, NEW_IBAN, CONTACT_CHANGED));

    assertThat(outcome(evidence, SIGNALS_THAT_HOLD)).isEqualTo(HOLD_PAYOUT);
    assertThat(holdReasons(evidence, SIGNALS_THAT_HOLD)).containsExactly(ACCOUNT_TAKEOVER_SIGNALS);
  }

  @ParameterizedTest
  @EnumSource(TakeoverSignal.class)
  void oneTakeoverSignalTooFewClearsThePayout(TakeoverSignal theOneNotRaised) {
    var evidence = clearPartyWith(EnumSet.complementOf(EnumSet.of(theOneNotRaised)));

    assertThat(outcome(evidence, SIGNALS_THAT_HOLD)).isEqualTo(CLEAR);
    assertThat(holdReasons(evidence, SIGNALS_THAT_HOLD)).isEmpty();
  }

  @ParameterizedTest
  @EnumSource(TakeoverSignal.class)
  void theNumberOfTakeoverSignalsThatHoldAPayoutIsAThreshold(TakeoverSignal theOnlyOneRaised) {
    var evidence = clearPartyWith(Set.of(theOnlyOneRaised));

    assertThat(outcome(evidence, 1)).isEqualTo(HOLD_PAYOUT);
    assertThat(holdReasons(evidence, 1)).containsExactly(ACCOUNT_TAKEOVER_SIGNALS);
  }

  @Test
  void moreTakeoverSignalsThanHoldAPayoutHoldItToo() {
    var evidence = clearPartyWith(Set.of(LARGE_PAYOUT, NEW_IBAN, CONTACT_CHANGED));

    assertThat(outcome(evidence, 1)).isEqualTo(HOLD_PAYOUT);
    assertThat(holdReasons(evidence, 1)).containsExactly(ACCOUNT_TAKEOVER_SIGNALS);
  }

  @Test
  void enoughTakeoverSignalsOfAHighRiskPartyHoldThePayoutForBothReasons() {
    var evidence =
        new Evidence(
            Screening.CLEAR,
            HIGH,
            NOT_CHECKED,
            Set.of(LARGE_PAYOUT, NEW_IBAN, CONTACT_CHANGED),
            Set.of());

    assertThat(outcome(evidence, SIGNALS_THAT_HOLD)).isEqualTo(HOLD_PAYOUT);
    assertThat(holdReasons(evidence, SIGNALS_THAT_HOLD))
        .containsExactlyInAnyOrder(HIGH_RISK, ACCOUNT_TAKEOVER_SIGNALS);
  }

  @Test
  void oneTakeoverSignalTooFewOfAHighRiskPartyHoldsThePayoutAsHighRiskAlone() {
    var evidence =
        new Evidence(
            Screening.CLEAR, HIGH, NOT_CHECKED, Set.of(NEW_IBAN, CONTACT_CHANGED), Set.of());

    assertThat(outcome(evidence, SIGNALS_THAT_HOLD)).isEqualTo(HOLD_PAYOUT);
    assertThat(holdReasons(evidence, SIGNALS_THAT_HOLD)).containsExactly(HIGH_RISK);
  }

  @Test
  void enoughTakeoverSignalsStillRetryWhileTheRiskLevelIsUnavailableAndHoldForBothByTheDeadline() {
    var evidence =
        new Evidence(
            Screening.CLEAR,
            Risk.UNAVAILABLE,
            NOT_CHECKED,
            Set.of(LARGE_PAYOUT, NEW_IBAN, CONTACT_CHANGED),
            Set.of());

    assertThat(outcome(evidence, SIGNALS_THAT_HOLD)).isEqualTo(RETRY);
    assertThat(holdReasons(evidence, SIGNALS_THAT_HOLD))
        .containsExactlyInAnyOrder(RISK_LEVEL_UNAVAILABLE, ACCOUNT_TAKEOVER_SIGNALS);
  }

  @Test
  void enoughTakeoverSignalsStillRetryWhileScreeningIsUnavailable() {
    var evidence =
        new Evidence(
            Screening.UNAVAILABLE,
            NOT_ASKED,
            NOT_CHECKED,
            Set.of(LARGE_PAYOUT, NEW_IBAN, CONTACT_CHANGED),
            Set.of());

    assertThat(outcome(evidence, SIGNALS_THAT_HOLD)).isEqualTo(RETRY);
    assertThat(holdReasons(evidence, SIGNALS_THAT_HOLD))
        .containsExactlyInAnyOrder(SCREENING_UNAVAILABLE, ACCOUNT_TAKEOVER_SIGNALS);
  }

  @Test
  void enoughTakeoverSignalsStillLetASanctionsHitFreezeTheOrder() {
    var evidence =
        new Evidence(
            Screening.SANCTION_HIT,
            NOT_ASKED,
            NOT_CHECKED,
            Set.of(LARGE_PAYOUT, NEW_IBAN, CONTACT_CHANGED),
            Set.of());

    assertThat(outcome(evidence, SIGNALS_THAT_HOLD)).isEqualTo(FREEZE);
  }

  @Test
  void aClearPartyWithNoCountryFindingIsCleared() {
    var evidence = clearPartyWithCountryFindings(Set.of());

    assertThat(outcome(evidence, SIGNALS_THAT_HOLD)).isEqualTo(CLEAR);
    assertThat(holdReasons(evidence, SIGNALS_THAT_HOLD)).isEmpty();
  }

  @ParameterizedTest
  @CsvSource({
    "REQUESTED_FROM_ANOTHER_COUNTRY, REQUEST_FROM_ANOTHER_COUNTRY",
    "REQUEST_COUNTRY_UNKNOWN, REQUEST_COUNTRY_UNKNOWN",
    "RESIDENCE_UNKNOWN, RESIDENCE_COUNTRY_UNKNOWN",
    "RESIDENCE_RECENTLY_CHANGED, RESIDENCE_RECENTLY_CHANGED"
  })
  void aCountryFindingAloneHoldsThePayoutUnderItsOwnReason(
      CountryFinding finding, RedemptionHoldReason reason) {
    var evidence = clearPartyWithCountryFindings(Set.of(finding));

    assertThat(outcome(evidence, SIGNALS_THAT_HOLD)).isEqualTo(HOLD_PAYOUT);
    assertThat(holdReasons(evidence, SIGNALS_THAT_HOLD)).containsExactly(reason);
  }

  @ParameterizedTest
  @EnumSource(CountryFinding.class)
  void everyCountryFindingHoldsThePayoutWithAReasonNamed(CountryFinding finding) {
    var evidence = clearPartyWithCountryFindings(Set.of(finding));

    assertThat(outcome(evidence, SIGNALS_THAT_HOLD)).isEqualTo(HOLD_PAYOUT);
    assertThat(holdReasons(evidence, SIGNALS_THAT_HOLD)).isNotEmpty();
  }

  @Test
  void countryFindingsHoldThePayoutUnderEveryReasonTheyName() {
    var evidence = clearPartyWithCountryFindings(EnumSet.allOf(CountryFinding.class));

    assertThat(holdReasons(evidence, SIGNALS_THAT_HOLD))
        .containsExactlyInAnyOrder(
            REQUEST_FROM_ANOTHER_COUNTRY,
            REQUEST_COUNTRY_UNKNOWN,
            RESIDENCE_COUNTRY_UNKNOWN,
            RESIDENCE_RECENTLY_CHANGED);
  }

  @ParameterizedTest
  @EnumSource(TakeoverSignal.class)
  void aCountryFindingHoldsThePayoutWithoutCountingTowardTheTakeoverSignals(
      TakeoverSignal theOnlyOneRaised) {
    var evidence =
        new Evidence(
            Screening.CLEAR,
            NOT_HIGH,
            NOT_CHECKED,
            Set.of(theOnlyOneRaised),
            Set.of(REQUESTED_FROM_ANOTHER_COUNTRY));

    assertThat(outcome(evidence, SIGNALS_THAT_HOLD)).isEqualTo(HOLD_PAYOUT);
    assertThat(holdReasons(evidence, SIGNALS_THAT_HOLD))
        .containsExactly(REQUEST_FROM_ANOTHER_COUNTRY);
  }

  @Test
  void enoughTakeoverSignalsAndACountryFindingHoldThePayoutForBothReasons() {
    var evidence =
        new Evidence(
            Screening.CLEAR,
            NOT_HIGH,
            NOT_CHECKED,
            Set.of(LARGE_PAYOUT, NEW_IBAN, CONTACT_CHANGED),
            Set.of(REQUESTED_FROM_ANOTHER_COUNTRY));

    assertThat(outcome(evidence, SIGNALS_THAT_HOLD)).isEqualTo(HOLD_PAYOUT);
    assertThat(holdReasons(evidence, SIGNALS_THAT_HOLD))
        .containsExactlyInAnyOrder(ACCOUNT_TAKEOVER_SIGNALS, REQUEST_FROM_ANOTHER_COUNTRY);
  }

  private static Evidence clearPartyWith(Set<TakeoverSignal> takeoverSignals) {
    return new Evidence(Screening.CLEAR, NOT_HIGH, NOT_CHECKED, takeoverSignals, Set.of());
  }

  private static Evidence clearPartyWithCountryFindings(Set<CountryFinding> countryFindings) {
    return new Evidence(Screening.CLEAR, NOT_HIGH, NOT_CHECKED, Set.of(), countryFindings);
  }
}
