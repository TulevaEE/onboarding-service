package ee.tuleva.onboarding.savings.fund.redemption;

import static ee.tuleva.onboarding.notification.OperationsNotificationService.Channel.AML;
import static ee.tuleva.onboarding.savings.fund.redemption.RedemptionHoldReason.ACCOUNT_TAKEOVER_SIGNALS;
import static ee.tuleva.onboarding.savings.fund.redemption.RedemptionHoldReason.HIGH_RISK;
import static ee.tuleva.onboarding.savings.fund.redemption.RedemptionHoldReason.MANUAL;
import static ee.tuleva.onboarding.savings.fund.redemption.RedemptionHoldReason.PEP;
import static ee.tuleva.onboarding.savings.fund.redemption.RedemptionHoldReason.SANCTION;
import static ee.tuleva.onboarding.savings.fund.redemption.RedemptionHoldService.SYSTEM;
import static ee.tuleva.onboarding.savings.fund.redemption.RedemptionRequest.Status.FROZEN;
import static ee.tuleva.onboarding.savings.fund.redemption.RedemptionRequest.Status.PAYOUT_HELD;
import static ee.tuleva.onboarding.savings.fund.redemption.RedemptionRequest.Status.VERIFIED;
import static ee.tuleva.onboarding.savings.fund.redemption.RedemptionRequestFixture.redemptionRequestFixture;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.BDDMockito.willThrow;
import static org.mockito.Mockito.verify;

import ee.tuleva.onboarding.notification.OperationsNotificationService;
import java.math.BigDecimal;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class RedemptionHoldNotifierTest {

  private static final UUID REQUEST_ID = UUID.fromString("2db696b5-00ee-4937-87b4-8192c675e4b5");

  @Mock private OperationsNotificationService notificationService;

  private RedemptionHoldNotifier notifier;

  @BeforeEach
  void setUp() {
    notifier = new RedemptionHoldNotifier(notificationService, "https://aml-service.test");
  }

  @Test
  void notifyHold_describesAFrozenOrderAsASanctionsHit() {
    var request =
        redemptionRequestFixture()
            .id(REQUEST_ID)
            .status(FROZEN)
            .holdReasons(Set.of(SANCTION))
            .build();

    assertThat(notifier.notifyHold(request)).isTrue();

    verify(notificationService)
        .sendMessage(
            "AML: SANCTIONS HIT, redemption frozen: id=2db696b5-00ee-4937-87b4-8192c675e4b5, "
                + "amount=10.00 EUR. The order is not executed until released: "
                + "POST /admin/redemptions/2db696b5-00ee-4937-87b4-8192c675e4b5/release",
            AML);
  }

  @Test
  void notifyHold_describesAFlaggedOrderAsAHeldPayout() {
    var request =
        redemptionRequestFixture()
            .id(REQUEST_ID)
            .status(VERIFIED)
            .holdReasons(Set.of(PEP, HIGH_RISK))
            .build();

    assertThat(notifier.notifyHold(request)).isTrue();

    verify(notificationService)
        .sendMessage(
            "AML: redemption will be executed but the payout is held for review: "
                + "id=2db696b5-00ee-4937-87b4-8192c675e4b5, amount=10.00 EUR, reasons=[PEP, HIGH_RISK]. "
                + "Vabasta AML rakenduses: https://aml-service.test",
            AML);
  }

  @Test
  void notifyHold_namesTheTakeoverSignalsASystemHoldRecordedInItsComment() {
    var request =
        redemptionRequestFixture()
            .id(REQUEST_ID)
            .status(VERIFIED)
            .holdReasons(Set.of(ACCOUNT_TAKEOVER_SIGNALS))
            .heldBy(SYSTEM)
            .holdComment("takeoverSignals=[LARGE_PAYOUT, NEW_IBAN, CONTACT_CHANGED]")
            .build();

    assertThat(notifier.notifyHold(request)).isTrue();

    verify(notificationService)
        .sendMessage(
            "AML: redemption will be executed but the payout is held for review: "
                + "id=2db696b5-00ee-4937-87b4-8192c675e4b5, amount=10.00 EUR, "
                + "reasons=[ACCOUNT_TAKEOVER_SIGNALS], takeoverSignals=[LARGE_PAYOUT, NEW_IBAN, CONTACT_CHANGED]. "
                + "Vabasta AML rakenduses: https://aml-service.test",
            AML);
  }

  @Test
  void notifyHold_keepsTheFreeTextCommentOfAManualHoldOutOfTheMessage() {
    var request =
        redemptionRequestFixture()
            .id(REQUEST_ID)
            .status(VERIFIED)
            .holdReasons(Set.of(MANUAL))
            .heldBy("AML Specialist")
            .holdComment("TKF volume alert")
            .build();

    assertThat(notifier.notifyHold(request)).isTrue();

    verify(notificationService)
        .sendMessage(
            "AML: redemption will be executed but the payout is held for review: "
                + "id=2db696b5-00ee-4937-87b4-8192c675e4b5, amount=10.00 EUR, reasons=[MANUAL]. "
                + "Vabasta AML rakenduses: https://aml-service.test",
            AML);
  }

  @Test
  void notifyPayoutHeldAtPricing_reportsThePricedAmount() {
    var request =
        redemptionRequestFixture()
            .id(REQUEST_ID)
            .status(PAYOUT_HELD)
            .holdReasons(Set.of(PEP))
            .cashAmount(new BigDecimal("25.00"))
            .navPerUnit(new BigDecimal("2.50000"))
            .build();

    assertThat(notifier.notifyPayoutHeldAtPricing(request)).isTrue();

    verify(notificationService)
        .sendMessage(
            "AML: redemption priced, payout held for review: "
                + "id=2db696b5-00ee-4937-87b4-8192c675e4b5, cashAmount=25.00 EUR, NAV=2.50000",
            AML);
  }

  @Test
  void notifyReleased_carriesOnlyTheRequestId() {
    assertThat(notifier.notifyReleased(REQUEST_ID)).isTrue();

    verify(notificationService)
        .sendMessage("AML: redemption released: id=2db696b5-00ee-4937-87b4-8192c675e4b5", AML);
  }

  @Test
  void notifyPayoutNotCompleted_asksOpsToCheckTheBankBeforeRetryingWithOnlyTheRequestId() {
    assertThat(notifier.notifyPayoutNotCompleted(REQUEST_ID)).isTrue();

    verify(notificationService)
        .sendMessage(
            "AML: redemption released, but its payout did not complete: "
                + "id=2db696b5-00ee-4937-87b4-8192c675e4b5. Check its error and whether the bank"
                + " received it before any retry: "
                + "POST /admin/redemptions/2db696b5-00ee-4937-87b4-8192c675e4b5/retry-payout",
            AML);
  }

  @Test
  void notifyReleaseNotApplied_saysItIsRetriedAndPointsToTheErrorLog() {
    assertThat(notifier.notifyReleaseNotApplied(REQUEST_ID, 7L)).isTrue();

    verify(notificationService)
        .sendMessage(
            "AML: a redemption release from the AML app failed on two polls in a row and is"
                + " retried every 5 minutes: id=2db696b5-00ee-4937-87b4-8192c675e4b5, releaseId=7."
                + " Check the error log.",
            AML);
  }

  @Test
  void notifyHold_reportsADeliveryFailureInsteadOfThrowing() {
    var request =
        redemptionRequestFixture()
            .id(REQUEST_ID)
            .status(FROZEN)
            .holdReasons(Set.of(SANCTION))
            .build();
    willThrow(new IllegalStateException("Slack unavailable"))
        .given(notificationService)
        .sendMessage(anyString(), any());

    assertThat(notifier.notifyHold(request)).isFalse();
  }
}
