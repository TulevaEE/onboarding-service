package ee.tuleva.onboarding.savings.fund.redemption;

import static ee.tuleva.onboarding.banking.payment.OutgoingPaymentStatus.SUBMITTED;
import static ee.tuleva.onboarding.savings.fund.redemption.RedemptionHoldReason.ACCOUNT_TAKEOVER_SIGNALS;
import static ee.tuleva.onboarding.savings.fund.redemption.RedemptionHoldReason.HIGH_RISK;
import static ee.tuleva.onboarding.savings.fund.redemption.RedemptionHoldReason.MANUAL;
import static ee.tuleva.onboarding.savings.fund.redemption.RedemptionHoldReason.PEP;
import static ee.tuleva.onboarding.savings.fund.redemption.RedemptionHoldReason.SANCTION;
import static ee.tuleva.onboarding.savings.fund.redemption.RedemptionHoldService.ReleaseOutcome.RELEASED;
import static ee.tuleva.onboarding.savings.fund.redemption.RedemptionHoldService.ReleaseOutcome.RELEASED_PAYOUT_FAILED;
import static ee.tuleva.onboarding.savings.fund.redemption.RedemptionHoldService.ReleaseOutcome.SKIPPED;
import static ee.tuleva.onboarding.savings.fund.redemption.RedemptionHoldService.SYSTEM;
import static ee.tuleva.onboarding.savings.fund.redemption.RedemptionRequest.Status.*;
import static ee.tuleva.onboarding.savings.fund.redemption.RedemptionRequestFixture.redemptionRequestFixture;
import static ee.tuleva.onboarding.savings.fund.redemption.RedemptionVerdict.TakeoverSignal.CONTACT_CHANGED;
import static ee.tuleva.onboarding.savings.fund.redemption.RedemptionVerdict.TakeoverSignal.LARGE_PAYOUT;
import static ee.tuleva.onboarding.savings.fund.redemption.RedemptionVerdict.TakeoverSignal.NEW_IBAN;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

import ee.tuleva.onboarding.aml.RedemptionRelease;
import ee.tuleva.onboarding.banking.payment.OutgoingPaymentLookup;
import ee.tuleva.onboarding.banking.payment.OutgoingPaymentStatus;
import ee.tuleva.onboarding.time.ClockHolder;
import ee.tuleva.onboarding.time.TestClockHolder;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.transaction.support.TransactionCallback;
import org.springframework.transaction.support.TransactionTemplate;

@ExtendWith(MockitoExtension.class)
class RedemptionHoldServiceTest {

  private static final Instant HOLD_AT = Instant.parse("2026-12-01T09:00:00.123456Z");
  private static final String BY = "specialist@example.com";
  private static final String REASON = "Contact person agreed";

  @Mock private RedemptionRequestRepository repository;
  @Mock private RedemptionStatusService redemptionStatusService;
  @Mock private RedemptionPayoutService payoutService;
  @Mock private RedemptionHoldNotifier notifier;
  @Mock private TransactionTemplate transactionTemplate;
  @Mock private OutgoingPaymentLookup outgoingPaymentLookup;

  @InjectMocks private RedemptionHoldService service;

  private boolean inTransaction;

  @BeforeEach
  void setUp() {
    ClockHolder.setClock(TestClockHolder.clock);
  }

  @AfterEach
  void tearDown() {
    ClockHolder.setDefaultClock();
  }

  @Test
  void freeze_recordsTheHoldFreezesTheOrderAndNotifies() {
    var requestId = UUID.randomUUID();
    var request = redemptionRequestFixture().id(requestId).status(RESERVED).build();
    given(repository.findByIdForUpdate(requestId)).willReturn(Optional.of(request));
    given(notifier.notifyFrozen(request)).willReturn(true);

    service.freeze(requestId);

    assertThat(request.getHoldReasons()).containsExactly(SANCTION);
    assertThat(request.getHoldAt()).isEqualTo(TestClockHolder.now);
    assertThat(request.getHeldBy()).isEqualTo(SYSTEM);
    assertThat(request.getHoldNotifiedAt()).isEqualTo(TestClockHolder.now);
    assertThat(request.getHoldReleasedAt()).isNull();
    assertThat(request.hasActiveHold()).isTrue();
    verify(redemptionStatusService).changeStatus(requestId, FROZEN);
  }

  @Test
  void freeze_rejectsRequestThatIsNotReserved() {
    var requestId = UUID.randomUUID();
    var request = redemptionRequestFixture().id(requestId).status(VERIFIED).build();
    given(repository.findByIdForUpdate(requestId)).willReturn(Optional.of(request));

    assertThatThrownBy(() -> service.freeze(requestId)).isInstanceOf(IllegalStateException.class);

    verify(redemptionStatusService, never()).changeStatus(any(), any());
    assertThat(request.getHoldReasons()).isEmpty();
  }

  @Test
  void holdPayout_recordsTheHoldAndNotifiesWithoutTouchingTheStatus() {
    var requestId = UUID.randomUUID();
    var request = redemptionRequestFixture().id(requestId).status(RESERVED).build();
    given(repository.findByIdForUpdate(requestId)).willReturn(Optional.of(request));
    given(notifier.notifyPayoutHold(request)).willReturn(true);

    service.holdPayout(requestId, Set.of(PEP), Set.of());

    assertThat(request.getHoldReasons()).containsExactly(PEP);
    assertThat(request.getHoldAt()).isEqualTo(TestClockHolder.now);
    assertThat(request.getHeldBy()).isEqualTo(SYSTEM);
    assertThat(request.getHoldNotifiedAt()).isEqualTo(TestClockHolder.now);
    assertThat(request.hasActiveHold()).isTrue();
    verify(redemptionStatusService, never()).changeStatus(any(), any());
  }

  @Test
  void holdPayout_writesTheTakeoverSignalsIntoTheSystemHoldsCommentInAFixedOrder() {
    var requestId = UUID.randomUUID();
    var request = redemptionRequestFixture().id(requestId).status(RESERVED).build();
    given(repository.findByIdForUpdate(requestId)).willReturn(Optional.of(request));
    given(notifier.notifyPayoutHold(request)).willReturn(true);

    service.holdPayout(
        requestId,
        Set.of(ACCOUNT_TAKEOVER_SIGNALS),
        Set.of(NEW_IBAN, CONTACT_CHANGED, LARGE_PAYOUT));

    assertThat(request.getHoldReasons()).containsExactly(ACCOUNT_TAKEOVER_SIGNALS);
    assertThat(request.getHoldComment())
        .isEqualTo("takeoverSignals=[LARGE_PAYOUT, NEW_IBAN, CONTACT_CHANGED]");
    assertThat(request.getHeldBy()).isEqualTo(SYSTEM);
  }

  @Test
  void holdPayout_namesASingleTakeoverSignalInTheCommentOfAHoldForAnotherReason() {
    var requestId = UUID.randomUUID();
    var request = redemptionRequestFixture().id(requestId).status(RESERVED).build();
    given(repository.findByIdForUpdate(requestId)).willReturn(Optional.of(request));

    service.holdPayout(requestId, Set.of(HIGH_RISK), Set.of(LARGE_PAYOUT));

    assertThat(request.getHoldReasons()).containsExactly(HIGH_RISK);
    assertThat(request.getHoldComment()).isEqualTo("takeoverSignals=[LARGE_PAYOUT]");
  }

  @Test
  void holdPayout_leavesTheCommentOutWhenNoTakeoverSignalWasRaised() {
    var requestId = UUID.randomUUID();
    var request = redemptionRequestFixture().id(requestId).status(RESERVED).build();
    given(repository.findByIdForUpdate(requestId)).willReturn(Optional.of(request));

    service.holdPayout(requestId, Set.of(PEP), Set.of());

    assertThat(request.getHoldComment()).isNull();
  }

  @Test
  void holdPayout_mergesTheTakeoverReasonIntoAnActiveManualHoldAndKeepsItsComment() {
    var requestId = UUID.randomUUID();
    var request =
        redemptionRequestFixture()
            .id(requestId)
            .status(RESERVED)
            .holdReasons(Set.of(MANUAL))
            .heldBy("AML Specialist")
            .holdComment("TKF volume alert")
            .build();
    given(repository.findByIdForUpdate(requestId)).willReturn(Optional.of(request));

    service.holdPayout(
        requestId,
        Set.of(ACCOUNT_TAKEOVER_SIGNALS),
        Set.of(NEW_IBAN, LARGE_PAYOUT, CONTACT_CHANGED));

    assertThat(request.getHoldReasons())
        .containsExactlyInAnyOrder(MANUAL, ACCOUNT_TAKEOVER_SIGNALS);
    assertThat(request.getHoldComment()).isEqualTo("TKF volume alert");
    assertThat(request.getHeldBy()).isEqualTo("AML Specialist");
    verify(repository).save(request);
    verify(notifier, never()).notifyPayoutHold(any());
  }

  @Test
  void holdPayoutManually_refusesAHoldAttributedToTheSystem() {
    var requestId = UUID.randomUUID();

    assertThatThrownBy(() -> service.holdPayoutManually(requestId, SYSTEM, "TKF volume alert"))
        .isInstanceOf(IllegalArgumentException.class);

    verifyNoInteractions(repository, notifier, redemptionStatusService);
  }

  @Test
  void holdPayout_keepsTheHoldButNotTheNotifiedTimestampWhenTheMessageDidNotGoOut() {
    var requestId = UUID.randomUUID();
    var request = redemptionRequestFixture().id(requestId).status(VERIFIED).build();
    given(repository.findByIdForUpdate(requestId)).willReturn(Optional.of(request));
    given(notifier.notifyPayoutHold(request)).willReturn(false);

    service.holdPayoutManually(requestId, "AML Specialist", "TKF volume alert");

    assertThat(request.hasActiveHold()).isTrue();
    assertThat(request.getHoldReasons()).containsExactly(MANUAL);
    assertThat(request.getHoldComment()).isEqualTo("TKF volume alert");
    assertThat(request.getHeldBy()).isEqualTo("AML Specialist");
    assertThat(request.getHoldNotifiedAt()).isNull();
  }

  @Test
  void holdPayout_addsAReasonToAnActiveHoldInsteadOfFailing() {
    var requestId = UUID.randomUUID();
    var request =
        redemptionRequestFixture()
            .id(requestId)
            .status(RESERVED)
            .holdReasons(Set.of(MANUAL))
            .heldBy("AML Specialist")
            .build();
    given(repository.findByIdForUpdate(requestId)).willReturn(Optional.of(request));

    service.holdPayout(requestId, Set.of(PEP), Set.of());

    assertThat(request.getHoldReasons()).containsExactlyInAnyOrder(MANUAL, PEP);
    assertThat(request.getHeldBy()).isEqualTo("AML Specialist");
    verify(notifier, never()).notifyPayoutHold(any());
  }

  @Test
  void holdPayout_doesNotRepeatAReasonAlreadyOnTheHold() {
    var requestId = UUID.randomUUID();
    var request =
        redemptionRequestFixture().id(requestId).status(VERIFIED).holdReasons(Set.of(PEP)).build();
    given(repository.findByIdForUpdate(requestId)).willReturn(Optional.of(request));

    service.holdPayout(requestId, Set.of(PEP), Set.of());

    assertThat(request.getHoldReasons()).containsExactly(PEP);
    verify(repository, never()).save(any());
  }

  @Test
  void holdPayout_startsANewHoldAfterAnEarlierRelease() {
    var requestId = UUID.randomUUID();
    var request =
        redemptionRequestFixture()
            .id(requestId)
            .status(VERIFIED)
            .holdReasons(Set.of(PEP))
            .heldBy(SYSTEM)
            .holdNotifiedAt(TestClockHolder.now.minusSeconds(7200))
            .holdReleasedAt(TestClockHolder.now.minusSeconds(3600))
            .reviewedBy("AML Specialist")
            .reviewedAt(TestClockHolder.now.minusSeconds(3600))
            .build();
    given(repository.findByIdForUpdate(requestId)).willReturn(Optional.of(request));
    given(notifier.notifyPayoutHold(request)).willReturn(true);

    service.holdPayoutManually(requestId, "Ops", "TKF volume alert");

    assertThat(request.hasActiveHold()).isTrue();
    assertThat(request.getHoldReasons()).containsExactly(MANUAL);
    assertThat(request.getHoldComment()).isEqualTo("TKF volume alert");
    assertThat(request.getHeldBy()).isEqualTo("Ops");
    assertThat(request.getHoldAt()).isEqualTo(TestClockHolder.now);
    assertThat(request.getHoldNotifiedAt()).isEqualTo(TestClockHolder.now);
    assertThat(request.getHoldReleasedAt()).isNull();
    assertThat(request.getReviewedBy()).isEqualTo("AML Specialist");
  }

  @Test
  void holdPayout_takesAnAlreadyFundedRequestOutOfTheFundingQueueAtOnce() {
    var requestId = UUID.randomUUID();
    var batchId = UUID.randomUUID();
    var request =
        redemptionRequestFixture()
            .id(requestId)
            .status(VERIFIED)
            .cashAmount(new BigDecimal("25.00"))
            .batchId(batchId)
            .build();
    given(repository.findByIdForUpdate(requestId)).willReturn(Optional.of(request));
    given(outgoingPaymentLookup.findStatusForSource(batchId)).willReturn(Optional.of(SUBMITTED));
    given(notifier.notifyPayoutHold(request)).willReturn(true);

    service.holdPayoutManually(requestId, "AML Specialist", "TKF volume alert");

    verify(redemptionStatusService).changeStatus(requestId, PAYOUT_HELD);
  }

  @Test
  void holdPayout_leavesARequestWhoseBatchTransferTheBankRejectedForTheNextBatchToFund() {
    var requestId = UUID.randomUUID();
    var batchId = UUID.randomUUID();
    var request =
        redemptionRequestFixture()
            .id(requestId)
            .status(VERIFIED)
            .cashAmount(new BigDecimal("25.00"))
            .batchId(batchId)
            .build();
    given(repository.findByIdForUpdate(requestId)).willReturn(Optional.of(request));
    given(outgoingPaymentLookup.findStatusForSource(batchId))
        .willReturn(Optional.of(OutgoingPaymentStatus.FAILED));
    given(notifier.notifyPayoutHold(request)).willReturn(true);

    service.holdPayoutManually(requestId, "AML Specialist", "TKF volume alert");

    verify(redemptionStatusService, never()).changeStatus(any(), any());
    assertThat(request.hasActiveHold()).isTrue();
  }

  @Test
  void holdPayout_leavesARequestWhoseBatchTransferWasNeverRecordedForTheNextBatchToFund() {
    var requestId = UUID.randomUUID();
    var batchId = UUID.randomUUID();
    var request =
        redemptionRequestFixture()
            .id(requestId)
            .status(VERIFIED)
            .cashAmount(new BigDecimal("25.00"))
            .batchId(batchId)
            .build();
    given(repository.findByIdForUpdate(requestId)).willReturn(Optional.of(request));
    given(outgoingPaymentLookup.findStatusForSource(batchId)).willReturn(Optional.empty());
    given(notifier.notifyPayoutHold(request)).willReturn(true);

    service.holdPayoutManually(requestId, "AML Specialist", "TKF volume alert");

    verify(redemptionStatusService, never()).changeStatus(any(), any());
    assertThat(request.hasActiveHold()).isTrue();
  }

  @Test
  void holdPayout_leavesAPricedRequestWhoseTransferNeverWentOutForTheNextBatchToFund() {
    var requestId = UUID.randomUUID();
    var request =
        redemptionRequestFixture()
            .id(requestId)
            .status(VERIFIED)
            .cashAmount(new BigDecimal("25.00"))
            .build();
    given(repository.findByIdForUpdate(requestId)).willReturn(Optional.of(request));
    given(notifier.notifyPayoutHold(request)).willReturn(true);

    service.holdPayoutManually(requestId, "AML Specialist", "TKF volume alert");

    verify(redemptionStatusService, never()).changeStatus(any(), any());
    assertThat(request.hasActiveHold()).isTrue();
  }

  @Test
  void holdPayout_leavesAnUnpricedRequestForTheBatchToPrice() {
    var requestId = UUID.randomUUID();
    var request = redemptionRequestFixture().id(requestId).status(VERIFIED).build();
    given(repository.findByIdForUpdate(requestId)).willReturn(Optional.of(request));
    given(notifier.notifyPayoutHold(request)).willReturn(true);

    service.holdPayoutManually(requestId, "AML Specialist", "TKF volume alert");

    verify(redemptionStatusService, never()).changeStatus(any(), any());
  }

  @Test
  void holdPayout_rejectsRequestWhosePayoutIsAlreadySent() {
    var requestId = UUID.randomUUID();
    var request = redemptionRequestFixture().id(requestId).status(REDEEMED).build();
    given(repository.findByIdForUpdate(requestId)).willReturn(Optional.of(request));

    assertThatThrownBy(() -> service.holdPayoutManually(requestId, "AML Specialist", "too late"))
        .isInstanceOf(IllegalStateException.class);

    assertThat(request.getHoldReasons()).isEmpty();
  }

  @Test
  void releaseFrozen_recordsTheReviewAndPutsItBackInTheQueue() {
    runTransactionsInline();
    var requestId = UUID.randomUUID();
    var request =
        redemptionRequestFixture()
            .id(requestId)
            .status(FROZEN)
            .holdReasons(Set.of(SANCTION))
            .build();
    given(repository.findByIdForUpdate(requestId)).willReturn(Optional.of(request));

    service.releaseFrozen(requestId, "Contact person", "False positive, namesake");

    assertThat(request.getReviewedBy()).isEqualTo("Contact person");
    assertThat(request.getReviewReason()).isEqualTo("False positive, namesake");
    assertThat(request.getReviewedAt()).isEqualTo(TestClockHolder.now);
    assertThat(request.getHoldReleasedAt()).isEqualTo(TestClockHolder.now);
    assertThat(request.getRequeuedAt()).isEqualTo(TestClockHolder.now);
    assertThat(request.hasActiveHold()).isFalse();
    verify(redemptionStatusService).changeStatus(requestId, VERIFIED);
    verify(notifier).notifyReleased(requestId);
    verify(payoutService, never()).trySendReleasedPayout(any());
  }

  @ParameterizedTest
  @CsvSource(
      delimiter = '|',
      value = {
        "RESERVED | Only a frozen redemption (a sanctions hit) is released here, a held payout is"
            + " released in the AML app once the redemption is verified",
        "VERIFIED | Only a frozen redemption (a sanctions hit) is released here, a held payout is"
            + " released in the AML app",
        "PAYOUT_HELD | Only a frozen redemption (a sanctions hit) is released here, a held payout"
            + " is released in the AML app",
        "FAILED | Only a frozen redemption (a sanctions hit) is released here, a held payout is"
            + " released in the AML app"
      })
  void releaseFrozen_refusesAHoldWhichTheAmlAppReleases(
      RedemptionRequest.Status status, String refusal) {
    runTransactionsInline();
    var requestId = UUID.randomUUID();
    var request =
        redemptionRequestFixture()
            .id(requestId)
            .status(status)
            .cashAmount(new BigDecimal("25.00"))
            .holdReasons(Set.of(PEP))
            .holdAt(HOLD_AT)
            .build();
    given(repository.findByIdForUpdate(requestId)).willReturn(Optional.of(request));

    assertThatThrownBy(() -> service.releaseFrozen(requestId, "Ops", "reviewed"))
        .isInstanceOf(RedemptionReleaseRefusedException.class)
        .hasMessage(refusal + ": id=" + requestId + ", status=" + status);

    assertThat(request.hasActiveHold()).isTrue();
    assertThat(request.getReviewedBy()).isNull();
    verify(repository, never()).save(any());
    verify(redemptionStatusService, never()).changeStatus(any(), any());
    verify(notifier, never()).notifyReleased(any());
    verifyNoInteractions(payoutService);
  }

  @ParameterizedTest
  @EnumSource(
      value = RedemptionRequest.Status.class,
      names = {"CANCELLED", "REDEEMED", "PROCESSED"})
  void releaseFrozen_refusesAHoldInAStatusItCanNoLongerBeReleasedIn(
      RedemptionRequest.Status status) {
    runTransactionsInline();
    var requestId = UUID.randomUUID();
    var request =
        redemptionRequestFixture()
            .id(requestId)
            .status(status)
            .holdReasons(Set.of(PEP))
            .holdAt(HOLD_AT)
            .build();
    given(repository.findByIdForUpdate(requestId)).willReturn(Optional.of(request));

    assertThatThrownBy(() -> service.releaseFrozen(requestId, "Ops", "reviewed"))
        .isInstanceOf(RedemptionReleaseRefusedException.class)
        .hasMessage("Nothing to release in this status: id=" + requestId + ", status=" + status);

    assertThat(request.hasActiveHold()).isTrue();
    verify(repository, never()).save(any());
    verify(notifier, never()).notifyReleased(any());
  }

  @Test
  void releaseFrozen_refusesARequestWithNoHoldInForce() {
    runTransactionsInline();
    var requestId = UUID.randomUUID();
    var request = redemptionRequestFixture().id(requestId).status(VERIFIED).build();
    given(repository.findByIdForUpdate(requestId)).willReturn(Optional.of(request));

    assertThatThrownBy(() -> service.releaseFrozen(requestId, "Ops", "reviewed"))
        .isInstanceOf(RedemptionReleaseRefusedException.class)
        .hasMessage(
            "Nothing to release, the redemption has no hold in force: id="
                + requestId
                + ", status=VERIFIED");

    assertThat(request.getReviewedBy()).isNull();
    verify(repository, never()).save(any());
    verify(notifier, never()).notifyReleased(any());
  }

  @Test
  void releaseFrozen_throwsWhenRedemptionNotFound() {
    runTransactionsInline();
    var requestId = UUID.randomUUID();
    given(repository.findByIdForUpdate(requestId)).willReturn(Optional.empty());

    assertThatThrownBy(() -> service.releaseFrozen(requestId, "Contact person", "reason"))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void release_verifiedRequest_clearsTheHoldWithoutChangingTheStatusOrDealingDay() {
    runTransactionsInline();
    var request = heldRequest(VERIFIED, Set.of(PEP));

    assertThat(service.release(approvedRelease(request.getId(), HOLD_AT, "PEP")))
        .isEqualTo(RELEASED);

    assertThat(request.hasActiveHold()).isFalse();
    assertThat(request.getReviewedBy()).isEqualTo(BY);
    assertThat(request.getReviewedAt()).isEqualTo(TestClockHolder.now);
    assertThat(request.getHoldReleasedAt()).isEqualTo(TestClockHolder.now);
    assertThat(request.getRequeuedAt()).isNull();
    assertThat(request.getHoldReasons()).containsExactly(PEP);
    verify(redemptionStatusService, never()).changeStatus(any(), any());
    verify(payoutService, never()).trySendReleasedPayout(any());
    verify(notifier).notifyReleased(request.getId());
  }

  @Test
  void release_heldPayout_claimsThePayoutWithTheReleaseThenSendsItBeforeTellingOps() {
    runTransactionsInline();
    var request = heldRequest(PAYOUT_HELD, Set.of(HIGH_RISK, PEP));
    claimingOnlyInTheReleaseTransaction(request);
    sendingOnlyOutsideTheReleaseTransaction(request, true);

    assertThat(service.release(approvedRelease(request.getId(), HOLD_AT, "HIGH_RISK", "PEP")))
        .isEqualTo(RELEASED);

    assertThat(request.hasActiveHold()).isFalse();
    assertThat(request.getReviewedAt()).isEqualTo(TestClockHolder.now);
    var inOrder = inOrder(payoutService, notifier);
    inOrder.verify(payoutService).claimReleasedPayout(request);
    inOrder.verify(payoutService).trySendReleasedPayout(request);
    inOrder.verify(notifier).notifyReleased(request.getId());
    verify(notifier, never()).notifyPayoutNotCompleted(any());
    verify(redemptionStatusService, never()).changeStatus(any(), any());
  }

  @Test
  void release_failedPayoutUnderHold_clearsTheHoldAndTellsOpsThePayoutDidNotComplete() {
    runTransactionsInline();
    var request = heldRequest(FAILED, Set.of(PEP));

    assertThat(service.release(approvedRelease(request.getId(), HOLD_AT, "PEP")))
        .isEqualTo(RELEASED);

    assertThat(request.hasActiveHold()).isFalse();
    assertThat(request.getStatus()).isEqualTo(FAILED);
    verify(notifier).notifyPayoutNotCompleted(request.getId());
    verify(notifier, never()).notifyReleased(any());
    verify(payoutService, never()).trySendReleasedPayout(any());
    verify(redemptionStatusService, never()).changeStatus(any(), any());
  }

  @Test
  void release_storesWhoReleasedItAndWhyVerbatimForAmlServiceToCloseItsAlert() {
    runTransactionsInline();
    var request = heldRequest(VERIFIED, Set.of(PEP));
    var by = " Specialist@Example.com";
    var reason = "  Kontaktisik nõustus.\n";

    service.release(new RedemptionRelease(7L, request.getId(), HOLD_AT, Set.of("PEP"), by, reason));

    assertThat(request.getReviewedBy()).isEqualTo(by);
    assertThat(request.getReviewReason()).isEqualTo(reason);
  }

  @Test
  void release_releasesAHoldOlderThanTheRecordOfWhenHoldsBegin() {
    runTransactionsInline();
    var request = heldRequest(VERIFIED, Set.of(PEP));
    request.setHoldAt(null);

    assertThat(service.release(approvedRelease(request.getId(), null, "PEP"))).isEqualTo(RELEASED);

    assertThat(request.hasActiveHold()).isFalse();
  }

  @Test
  void release_releasesAHoldThatBeganExactlyWhenTheReleasedOneDid() {
    runTransactionsInline();
    var request = heldRequest(VERIFIED, Set.of(PEP));

    assertThat(service.release(approvedRelease(request.getId(), HOLD_AT, "PEP")))
        .isEqualTo(RELEASED);
  }

  @ParameterizedTest
  @ValueSource(
      strings = {
        "2026-12-01T09:00:00.123455Z",
        "2026-12-01T09:00:00.123457Z",
        "2026-12-01T09:00:00.123456001Z"
      })
  void release_skipsAHoldThatBeganAtAnotherTime(String heldAt) {
    runTransactionsInline();
    var request = heldRequest(PAYOUT_HELD, Set.of(PEP));

    assertThat(service.release(approvedRelease(request.getId(), Instant.parse(heldAt), "PEP")))
        .isEqualTo(SKIPPED);

    assertThatTheHoldIsUntouched(request);
  }

  @Test
  void release_skipsAHoldOlderThanTheRecordOfWhenHoldsBeginForAReleaseOfALaterOne() {
    runTransactionsInline();
    var request = heldRequest(PAYOUT_HELD, Set.of(PEP));
    request.setHoldAt(null);

    assertThat(service.release(approvedRelease(request.getId(), HOLD_AT, "PEP")))
        .isEqualTo(SKIPPED);

    assertThatTheHoldIsUntouched(request);
  }

  @Test
  void release_skipsAHoldWithATimeForAReleaseOfAHoldOlderThanTheRecord() {
    runTransactionsInline();
    var request = heldRequest(PAYOUT_HELD, Set.of(PEP));

    assertThat(service.release(approvedRelease(request.getId(), null, "PEP"))).isEqualTo(SKIPPED);

    assertThatTheHoldIsUntouched(request);
  }

  @Test
  void release_skipsAHoldAReasonWasMergedIntoSinceItsRelease() {
    runTransactionsInline();
    var request = heldRequest(PAYOUT_HELD, Set.of(PEP, MANUAL));

    assertThat(service.release(approvedRelease(request.getId(), HOLD_AT, "PEP")))
        .isEqualTo(SKIPPED);

    assertThatTheHoldIsUntouched(request);
  }

  @Test
  void release_skipsAHoldWithFewerReasonsThanTheReleaseApproved() {
    runTransactionsInline();
    var request = heldRequest(VERIFIED, Set.of(PEP));

    assertThat(service.release(approvedRelease(request.getId(), HOLD_AT, "PEP", "MANUAL")))
        .isEqualTo(SKIPPED);

    assertThatTheHoldIsUntouched(request);
  }

  @Test
  void release_skipsAFrozenRequestWhichOnlyTheAdminReleases() {
    runTransactionsInline();
    var request = heldRequest(FROZEN, Set.of(SANCTION));

    assertThat(service.release(approvedRelease(request.getId(), HOLD_AT, "SANCTION")))
        .isEqualTo(SKIPPED);

    assertThatTheHoldIsUntouched(request);
    assertThat(request.getStatus()).isEqualTo(FROZEN);
  }

  @ParameterizedTest
  @EnumSource(
      value = RedemptionRequest.Status.class,
      names = {"VERIFIED", "PAYOUT_HELD", "FAILED"})
  void release_skipsAHoldReleasedAlready(RedemptionRequest.Status status) {
    runTransactionsInline();
    var request = heldRequest(status, Set.of(PEP));
    var releasedAt = TestClockHolder.now.minusSeconds(60);
    request.setHoldReleasedAt(releasedAt);
    request.setReviewedBy("specialist@example.com");
    request.setReviewReason("Contact person agreed");
    request.setReviewedAt(releasedAt);

    assertThat(service.release(approvedRelease(request.getId(), HOLD_AT, "PEP")))
        .isEqualTo(SKIPPED);

    assertThat(request.getReviewedAt()).isEqualTo(releasedAt);
    assertThat(request.getHoldReleasedAt()).isEqualTo(releasedAt);
    verify(repository, never()).save(any());
    verify(notifier, never()).notifyReleased(any());
    verifyNoInteractions(payoutService);
  }

  @Test
  void release_tellsOpsOnlyThatAReleasedPayoutDidNotCompleteWhenItCouldNotBeSent() {
    runTransactionsInline();
    var request = heldRequest(PAYOUT_HELD, Set.of(PEP));
    claimingOnlyInTheReleaseTransaction(request);
    sendingOnlyOutsideTheReleaseTransaction(request, false);

    assertThat(service.release(approvedRelease(request.getId(), HOLD_AT, "PEP")))
        .isEqualTo(RELEASED_PAYOUT_FAILED);

    assertThat(request.hasActiveHold()).isFalse();
    assertThat(request.getReviewedBy()).isEqualTo(BY);
    verify(notifier).notifyPayoutNotCompleted(request.getId());
    verify(notifier, never()).notifyReleased(any());
  }

  @Test
  void release_keepsTheReleaseAndTellsOpsWhenTheHeldPayoutCannotBeClaimed() {
    runTransactionsInline();
    var request = heldRequest(PAYOUT_HELD, Set.of(PEP));
    given(payoutService.claimReleasedPayout(request)).willReturn(false);

    assertThat(service.release(approvedRelease(request.getId(), HOLD_AT, "PEP")))
        .isEqualTo(RELEASED_PAYOUT_FAILED);

    assertThat(request.hasActiveHold()).isFalse();
    assertThat(request.getReviewedBy()).isEqualTo(BY);
    assertThat(request.getStatus()).isEqualTo(PAYOUT_HELD);
    verify(payoutService, never()).trySendReleasedPayout(any());
    verify(notifier).notifyPayoutNotCompleted(request.getId());
    verify(notifier, never()).notifyReleased(any());
  }

  @Test
  void release_letsAnUnexpectedFailureToClaimTheHeldPayoutThroughWithoutTellingOps() {
    runTransactionsInline();
    var request = heldRequest(PAYOUT_HELD, Set.of(PEP));
    var failure = new IllegalStateException("status change failed");
    given(payoutService.claimReleasedPayout(request)).willThrow(failure);

    assertThatThrownBy(() -> service.release(approvedRelease(request.getId(), HOLD_AT, "PEP")))
        .isSameAs(failure);

    verify(payoutService, never()).trySendReleasedPayout(any());
    verifyNoInteractions(notifier);
  }

  @Test
  void release_skipsARequestTheClientCancelledAfterAmlServiceListedIt() {
    runTransactionsInline();
    var request = heldRequest(CANCELLED, Set.of(PEP));

    assertThat(service.release(approvedRelease(request.getId(), HOLD_AT, "PEP")))
        .isEqualTo(SKIPPED);

    assertThatTheHoldIsUntouched(request);
  }

  @ParameterizedTest
  @EnumSource(
      value = RedemptionRequest.Status.class,
      names = {"RESERVED", "REDEEMED", "PROCESSED"})
  void release_skipsARequestOfAStatusThatIsNotReleasable(RedemptionRequest.Status status) {
    runTransactionsInline();
    var request = heldRequest(status, Set.of(PEP));

    assertThat(service.release(approvedRelease(request.getId(), HOLD_AT, "PEP")))
        .isEqualTo(SKIPPED);

    assertThatTheHoldIsUntouched(request);
  }

  @Test
  void release_throwsWhenRedemptionNotFound() {
    runTransactionsInline();
    var requestId = UUID.randomUUID();
    given(repository.findByIdForUpdate(requestId)).willReturn(Optional.empty());

    assertThatThrownBy(() -> service.release(approvedRelease(requestId, HOLD_AT, "PEP")))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void resendUnsentHoldNotifications_marksOnlyTheDeliveredOnesWithoutRewritingTheRow() {
    var frozen =
        redemptionRequestFixture()
            .id(UUID.randomUUID())
            .status(FROZEN)
            .holdReasons(Set.of(SANCTION))
            .build();
    var held =
        redemptionRequestFixture()
            .id(UUID.randomUUID())
            .status(PAYOUT_HELD)
            .holdReasons(Set.of(PEP))
            .build();
    given(
            repository.findWithUnsentHoldNotification(
                List.of(RESERVED, FROZEN, VERIFIED, PAYOUT_HELD)))
        .willReturn(List.of(frozen, held));
    given(notifier.notifyHold(frozen)).willReturn(true);
    given(notifier.notifyHold(held)).willReturn(false);

    service.resendUnsentHoldNotifications();

    verify(repository).markHoldNotified(frozen.getId(), TestClockHolder.now);
    verify(repository, never()).markHoldNotified(eq(held.getId()), any());
    verify(repository, never()).save(any());
  }

  private RedemptionRequest heldRequest(
      RedemptionRequest.Status status, Set<RedemptionHoldReason> reasons) {
    var request =
        redemptionRequestFixture()
            .id(UUID.randomUUID())
            .status(status)
            .cashAmount(new BigDecimal("25.00"))
            .holdReasons(reasons)
            .holdAt(HOLD_AT)
            .heldBy(SYSTEM)
            .build();
    given(repository.findByIdForUpdate(request.getId())).willReturn(Optional.of(request));
    return request;
  }

  private static RedemptionRelease approvedRelease(
      UUID requestId, @Nullable Instant heldAt, String... reasons) {
    return new RedemptionRelease(7L, requestId, heldAt, Set.of(reasons), BY, REASON);
  }

  private void assertThatTheHoldIsUntouched(RedemptionRequest request) {
    assertThat(request.hasActiveHold()).isTrue();
    assertThat(request.getReviewedBy()).isNull();
    assertThat(request.getReviewReason()).isNull();
    assertThat(request.getReviewedAt()).isNull();
    verify(repository, never()).save(any());
    verify(redemptionStatusService, never()).changeStatus(any(), any());
    verify(notifier, never()).notifyReleased(any());
    verify(notifier, never()).notifyPayoutNotCompleted(any());
    verifyNoInteractions(payoutService);
  }

  private void claimingOnlyInTheReleaseTransaction(RedemptionRequest request) {
    given(payoutService.claimReleasedPayout(request))
        .willAnswer(
            invocation -> {
              assertThat(inTransaction).isTrue();
              return true;
            });
  }

  private void sendingOnlyOutsideTheReleaseTransaction(RedemptionRequest request, boolean paid) {
    given(payoutService.trySendReleasedPayout(request))
        .willAnswer(
            invocation -> {
              assertThat(inTransaction).isFalse();
              return paid;
            });
  }

  private void runTransactionsInline() {
    doAnswer(
            invocation -> {
              TransactionCallback<?> callback = invocation.getArgument(0);
              inTransaction = true;
              try {
                return callback.doInTransaction(null);
              } finally {
                inTransaction = false;
              }
            })
        .when(transactionTemplate)
        .execute(any());
  }
}
