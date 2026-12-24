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

  private static final int TWO_SIGNALS_HOLD = 2;

  @Test
  void twoFiredSignalsWouldHoldThePayout() {
    assertThat(
            PayoutTakeoverVerdict.of(Set.of(NEW_IBAN, CONTACT_CHANGED), Set.of(), TWO_SIGNALS_HOLD))
        .isEqualTo(WOULD_HOLD);
  }

  @Test
  void twoFiredSignalsWouldHoldThePayoutEvenWhenAnotherCheckFailed() {
    assertThat(
            PayoutTakeoverVerdict.of(
                Set.of(LARGE_PAYOUT, FOREIGN_COUNTRY), Set.of(NEW_IBAN), TWO_SIGNALS_HOLD))
        .isEqualTo(WOULD_HOLD);
  }

  @Test
  void oneFiredSignalAndAFailedCheckLeaveTheVerdictIncomplete() {
    assertThat(PayoutTakeoverVerdict.of(Set.of(NEW_IBAN), Set.of(LARGE_PAYOUT), TWO_SIGNALS_HOLD))
        .isEqualTo(INCOMPLETE);
  }

  @Test
  void aFailedCheckWithNoSignalFiredWouldSendThePayoutAsItCouldNotHaveHeldItEvenIfItFired() {
    assertThat(PayoutTakeoverVerdict.of(Set.of(), Set.of(CONTACT_CHANGED), TWO_SIGNALS_HOLD))
        .isEqualTo(WOULD_SEND);
  }

  @Test
  void twoFailedChecksWithNoSignalFiredLeaveTheVerdictIncomplete() {
    assertThat(
            PayoutTakeoverVerdict.of(
                Set.of(), Set.of(CONTACT_CHANGED, LARGE_PAYOUT), TWO_SIGNALS_HOLD))
        .isEqualTo(INCOMPLETE);
  }

  @Test
  void oneFiredSignalAndAFailedCheckWouldSendThePayoutWhenThreeSignalsHoldIt() {
    assertThat(PayoutTakeoverVerdict.of(Set.of(NEW_IBAN), Set.of(LARGE_PAYOUT), 3))
        .isEqualTo(WOULD_SEND);
  }

  @Test
  void oneFiredSignalWithEveryCheckAnsweredWouldSendThePayout() {
    assertThat(PayoutTakeoverVerdict.of(Set.of(FOREIGN_COUNTRY), Set.of(), TWO_SIGNALS_HOLD))
        .isEqualTo(WOULD_SEND);
  }

  @Test
  void noFiredSignalWouldSendThePayout() {
    assertThat(PayoutTakeoverVerdict.of(Set.of(), Set.of(), TWO_SIGNALS_HOLD))
        .isEqualTo(WOULD_SEND);
  }

  @Test
  void theNumberOfSignalsThatWouldHoldAPayoutIsAThreshold() {
    assertThat(PayoutTakeoverVerdict.of(Set.of(NEW_IBAN, CONTACT_CHANGED), Set.of(), 3))
        .isEqualTo(WOULD_SEND);
  }
}
