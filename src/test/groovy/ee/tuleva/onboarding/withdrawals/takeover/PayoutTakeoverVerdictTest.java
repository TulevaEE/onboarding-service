package ee.tuleva.onboarding.withdrawals.takeover;

import static ee.tuleva.onboarding.withdrawals.takeover.PayoutTakeoverVerdict.INCOMPLETE;
import static ee.tuleva.onboarding.withdrawals.takeover.PayoutTakeoverVerdict.WOULD_HOLD;
import static ee.tuleva.onboarding.withdrawals.takeover.PayoutTakeoverVerdict.WOULD_SEND;
import static ee.tuleva.onboarding.withdrawals.takeover.TakeoverSignal.CONTACT_CHANGED;
import static ee.tuleva.onboarding.withdrawals.takeover.TakeoverSignal.FOREIGN_COUNTRY;
import static ee.tuleva.onboarding.withdrawals.takeover.TakeoverSignal.LARGE_PAYOUT;
import static ee.tuleva.onboarding.withdrawals.takeover.TakeoverSignal.NEW_IBAN;
import static org.assertj.core.api.Assertions.assertThat;

import java.util.Set;
import org.junit.jupiter.api.Test;

class PayoutTakeoverVerdictTest {

  private static final int SIGNALS_THAT_HOLD = 3;

  @Test
  void asManyFiredSignalsAsHoldAPayoutWouldHoldIt() {
    assertThat(
            PayoutTakeoverVerdict.of(
                Set.of(NEW_IBAN, CONTACT_CHANGED, LARGE_PAYOUT), Set.of(), SIGNALS_THAT_HOLD))
        .isEqualTo(WOULD_HOLD);
  }

  @Test
  void asManyFiredSignalsAsHoldAPayoutWouldHoldItEvenWhenAnotherCheckFailed() {
    assertThat(
            PayoutTakeoverVerdict.of(
                Set.of(LARGE_PAYOUT, FOREIGN_COUNTRY, CONTACT_CHANGED),
                Set.of(NEW_IBAN),
                SIGNALS_THAT_HOLD))
        .isEqualTo(WOULD_HOLD);
  }

  @Test
  void firedSignalsThatOnlyAFailedCheckCouldMakeEnoughLeaveTheVerdictIncomplete() {
    assertThat(
            PayoutTakeoverVerdict.of(
                Set.of(NEW_IBAN, CONTACT_CHANGED), Set.of(LARGE_PAYOUT), SIGNALS_THAT_HOLD))
        .isEqualTo(INCOMPLETE);
  }

  @Test
  void aFailedCheckWouldSendThePayoutWhenItCouldNotHaveHeldItEvenIfItFired() {
    assertThat(
            PayoutTakeoverVerdict.of(Set.of(NEW_IBAN), Set.of(CONTACT_CHANGED), SIGNALS_THAT_HOLD))
        .isEqualTo(WOULD_SEND);
  }

  @Test
  void asManyFailedChecksAsHoldAPayoutWithNoSignalFiredLeaveTheVerdictIncomplete() {
    assertThat(
            PayoutTakeoverVerdict.of(
                Set.of(), Set.of(CONTACT_CHANGED, LARGE_PAYOUT, NEW_IBAN), SIGNALS_THAT_HOLD))
        .isEqualTo(INCOMPLETE);
  }

  @Test
  void oneFiredSignalTooFewWithEveryCheckAnsweredWouldSendThePayout() {
    assertThat(
            PayoutTakeoverVerdict.of(
                Set.of(FOREIGN_COUNTRY, NEW_IBAN), Set.of(), SIGNALS_THAT_HOLD))
        .isEqualTo(WOULD_SEND);
  }

  @Test
  void noFiredSignalWouldSendThePayout() {
    assertThat(PayoutTakeoverVerdict.of(Set.of(), Set.of(), SIGNALS_THAT_HOLD))
        .isEqualTo(WOULD_SEND);
  }

  @Test
  void moreFiredSignalsThanHoldAPayoutWouldHoldItToo() {
    assertThat(PayoutTakeoverVerdict.of(Set.of(NEW_IBAN, CONTACT_CHANGED), Set.of(), 1))
        .isEqualTo(WOULD_HOLD);
  }

  @Test
  void theNumberOfSignalsThatWouldHoldAPayoutIsAThreshold() {
    assertThat(PayoutTakeoverVerdict.of(Set.of(NEW_IBAN), Set.of(), 1)).isEqualTo(WOULD_HOLD);
  }
}
