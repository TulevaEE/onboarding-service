package ee.tuleva.onboarding.savings.fund.redemption;

import static ee.tuleva.onboarding.savings.fund.redemption.RedemptionHoldService.ReleaseOutcome.RELEASED;
import static ee.tuleva.onboarding.savings.fund.redemption.RedemptionHoldService.ReleaseOutcome.RELEASED_PAYOUT_FAILED;
import static ee.tuleva.onboarding.savings.fund.redemption.RedemptionHoldService.ReleaseOutcome.SKIPPED;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.then;
import static org.mockito.BDDMockito.times;
import static org.mockito.BDDMockito.willThrow;

import ee.tuleva.onboarding.aml.RedemptionRelease;
import ee.tuleva.onboarding.aml.RedemptionReleases;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class RedemptionReleaseJobTest {

  @Mock private RedemptionReleases redemptionReleases;
  @Mock private RedemptionHoldService redemptionHoldService;
  @Mock private RedemptionHoldNotifier notifier;
  @InjectMocks private RedemptionReleaseJob job;

  private final RedemptionRelease ofAHeldPayout =
      new RedemptionRelease(
          7L,
          UUID.fromString("2db696b5-00ee-4937-87b4-8192c675e4b5"),
          Instant.parse("2026-12-01T09:00:00.123456Z"),
          Set.of("PEP"),
          "specialist@example.com",
          "Contact person agreed");
  private final RedemptionRelease ofAHoldBeforeHoldTimes =
      new RedemptionRelease(
          8L,
          UUID.fromString("6f1c2a5e-8f3b-4d47-9a51-0c5e2b7d9e14"),
          null,
          Set.of("MANUAL"),
          "specialist@example.com",
          "Manual hold cleared");
  private final RedemptionRelease ofAChangedHold =
      new RedemptionRelease(
          9L,
          UUID.fromString("0b8f4e1a-3c2d-4e5f-8a9b-1c2d3e4f5a6b"),
          Instant.parse("2026-12-01T10:00:00Z"),
          Set.of("HIGH_RISK"),
          "specialist@example.com",
          "Client explained");

  @Test
  void appliesEachPendingRelease() {
    given(redemptionReleases.pending())
        .willReturn(List.of(ofAHeldPayout, ofAHoldBeforeHoldTimes, ofAChangedHold));
    given(redemptionHoldService.release(ofAHeldPayout)).willReturn(RELEASED);
    given(redemptionHoldService.release(ofAHoldBeforeHoldTimes)).willReturn(RELEASED);
    given(redemptionHoldService.release(ofAChangedHold)).willReturn(SKIPPED);

    job.applyReleases();

    then(redemptionHoldService).should().release(ofAHeldPayout);
    then(redemptionHoldService).should().release(ofAHoldBeforeHoldTimes);
    then(redemptionHoldService).should().release(ofAChangedHold);
  }

  @Test
  void appliesTheOthersWhenOneFails() {
    given(redemptionReleases.pending())
        .willReturn(List.of(ofAHeldPayout, ofAHoldBeforeHoldTimes, ofAChangedHold));
    willThrow(notFound(ofAHeldPayout)).given(redemptionHoldService).release(ofAHeldPayout);
    given(redemptionHoldService.release(ofAHoldBeforeHoldTimes)).willReturn(RELEASED);
    given(redemptionHoldService.release(ofAChangedHold)).willReturn(SKIPPED);

    job.applyReleases();

    then(redemptionHoldService).should().release(ofAHoldBeforeHoldTimes);
    then(redemptionHoldService).should().release(ofAChangedHold);
  }

  @Test
  void aFailureFollowedBySuccessTellsOpsNothing() {
    given(redemptionReleases.pending()).willReturn(List.of(ofAHeldPayout));
    given(redemptionHoldService.release(ofAHeldPayout))
        .willThrow(notFound(ofAHeldPayout))
        .willReturn(RELEASED);

    job.applyReleases();
    job.applyReleases();

    then(notifier).shouldHaveNoInteractions();
  }

  @Test
  void aSecondFailureInARowTellsOpsOnceAndFurtherFailuresNothingMore() {
    given(redemptionReleases.pending()).willReturn(List.of(ofAHeldPayout));
    given(redemptionHoldService.release(ofAHeldPayout)).willThrow(notFound(ofAHeldPayout));
    given(notifier.notifyReleaseNotApplied(ofAHeldPayout.requestId(), ofAHeldPayout.releaseId()))
        .willReturn(true);

    job.applyReleases();
    job.applyReleases();
    job.applyReleases();
    job.applyReleases();

    then(redemptionHoldService).should(times(4)).release(ofAHeldPayout);
    then(notifier)
        .should(times(1))
        .notifyReleaseNotApplied(ofAHeldPayout.requestId(), ofAHeldPayout.releaseId());
  }

  @Test
  void aSecondFailureInARowTellsOpsAboutEachRelease() {
    given(redemptionReleases.pending()).willReturn(List.of(ofAHeldPayout, ofAChangedHold));
    given(redemptionHoldService.release(ofAHeldPayout)).willThrow(notFound(ofAHeldPayout));
    given(redemptionHoldService.release(ofAChangedHold)).willThrow(notFound(ofAChangedHold));
    given(notifier.notifyReleaseNotApplied(ofAHeldPayout.requestId(), ofAHeldPayout.releaseId()))
        .willReturn(true);
    given(notifier.notifyReleaseNotApplied(ofAChangedHold.requestId(), ofAChangedHold.releaseId()))
        .willReturn(true);

    job.applyReleases();
    job.applyReleases();

    then(notifier)
        .should()
        .notifyReleaseNotApplied(ofAHeldPayout.requestId(), ofAHeldPayout.releaseId());
    then(notifier)
        .should()
        .notifyReleaseNotApplied(ofAChangedHold.requestId(), ofAChangedHold.releaseId());
  }

  @Test
  void aFailureAfterAnUndeliveredMessageTellsOpsAgain() {
    given(redemptionReleases.pending()).willReturn(List.of(ofAHeldPayout));
    given(redemptionHoldService.release(ofAHeldPayout)).willThrow(notFound(ofAHeldPayout));
    given(notifier.notifyReleaseNotApplied(ofAHeldPayout.requestId(), ofAHeldPayout.releaseId()))
        .willReturn(false)
        .willReturn(true);

    job.applyReleases();
    job.applyReleases();
    job.applyReleases();
    job.applyReleases();

    then(notifier)
        .should(times(2))
        .notifyReleaseNotApplied(ofAHeldPayout.requestId(), ofAHeldPayout.releaseId());
  }

  @Test
  void aSuccessClearsTheFailuresSoOnlyTwoNewFailuresInARowTellOpsAgain() {
    given(redemptionReleases.pending()).willReturn(List.of(ofAHeldPayout));
    given(redemptionHoldService.release(ofAHeldPayout))
        .willThrow(notFound(ofAHeldPayout), notFound(ofAHeldPayout))
        .willReturn(SKIPPED)
        .willThrow(notFound(ofAHeldPayout))
        .willReturn(RELEASED_PAYOUT_FAILED)
        .willThrow(notFound(ofAHeldPayout), notFound(ofAHeldPayout));
    given(notifier.notifyReleaseNotApplied(ofAHeldPayout.requestId(), ofAHeldPayout.releaseId()))
        .willReturn(true);

    for (int poll = 0; poll < 7; poll++) {
      job.applyReleases();
    }

    then(notifier)
        .should(times(2))
        .notifyReleaseNotApplied(ofAHeldPayout.requestId(), ofAHeldPayout.releaseId());
  }

  @Test
  void aPollWithoutTheReleaseClearsItsFailureSoTheNextFailureTellsOpsNothing() {
    given(redemptionReleases.pending())
        .willReturn(List.of(ofAHeldPayout))
        .willReturn(List.of(ofAChangedHold))
        .willReturn(List.of(ofAHeldPayout));
    given(redemptionHoldService.release(ofAHeldPayout)).willThrow(notFound(ofAHeldPayout));
    given(redemptionHoldService.release(ofAChangedHold)).willReturn(RELEASED);

    job.applyReleases();
    job.applyReleases();
    job.applyReleases();

    then(notifier).shouldHaveNoInteractions();
  }

  @Test
  void anEmptyPollClearsAFailureSoTheNextFailureTellsOpsNothing() {
    given(redemptionReleases.pending())
        .willReturn(List.of(ofAHeldPayout))
        .willReturn(List.of())
        .willReturn(List.of(ofAHeldPayout));
    given(redemptionHoldService.release(ofAHeldPayout)).willThrow(notFound(ofAHeldPayout));

    job.applyReleases();
    job.applyReleases();
    job.applyReleases();

    then(notifier).shouldHaveNoInteractions();
  }

  @Test
  void aFailedReadKeepsTheFailuresSoTheNextFailureTellsOps() {
    given(redemptionReleases.pending())
        .willReturn(List.of(ofAHeldPayout))
        .willThrow(new IllegalStateException("aml-service is down"))
        .willReturn(List.of(ofAHeldPayout));
    given(redemptionHoldService.release(ofAHeldPayout)).willThrow(notFound(ofAHeldPayout));
    given(notifier.notifyReleaseNotApplied(ofAHeldPayout.requestId(), ofAHeldPayout.releaseId()))
        .willReturn(true);

    job.applyReleases();
    job.applyReleases();
    job.applyReleases();

    then(notifier)
        .should()
        .notifyReleaseNotApplied(ofAHeldPayout.requestId(), ofAHeldPayout.releaseId());
  }

  @Test
  void otherReleasesAppliedInTheSamePollsDoNotClearAFailure() {
    given(redemptionReleases.pending())
        .willReturn(List.of(ofAHoldBeforeHoldTimes, ofAHeldPayout, ofAChangedHold));
    given(redemptionHoldService.release(ofAHoldBeforeHoldTimes)).willReturn(RELEASED);
    given(redemptionHoldService.release(ofAHeldPayout)).willThrow(notFound(ofAHeldPayout));
    given(redemptionHoldService.release(ofAChangedHold)).willReturn(SKIPPED);
    given(notifier.notifyReleaseNotApplied(ofAHeldPayout.requestId(), ofAHeldPayout.releaseId()))
        .willReturn(true);

    job.applyReleases();
    job.applyReleases();

    then(notifier)
        .should()
        .notifyReleaseNotApplied(ofAHeldPayout.requestId(), ofAHeldPayout.releaseId());
  }

  @Test
  void appliedOrSkippedReleasesTellOpsNothing() {
    given(redemptionReleases.pending())
        .willReturn(List.of(ofAHeldPayout, ofAHoldBeforeHoldTimes, ofAChangedHold));
    given(redemptionHoldService.release(ofAHeldPayout)).willReturn(RELEASED);
    given(redemptionHoldService.release(ofAHoldBeforeHoldTimes)).willReturn(RELEASED_PAYOUT_FAILED);
    given(redemptionHoldService.release(ofAChangedHold)).willReturn(SKIPPED);

    job.applyReleases();
    job.applyReleases();

    then(notifier).shouldHaveNoInteractions();
  }

  private static IllegalArgumentException notFound(RedemptionRelease release) {
    return new IllegalArgumentException("Redemption request not found: id=" + release.requestId());
  }

  @Test
  void appliesTheOthersAfterAReleaseWhosePayoutCouldNotBeSent() {
    given(redemptionReleases.pending()).willReturn(List.of(ofAHeldPayout, ofAHoldBeforeHoldTimes));
    given(redemptionHoldService.release(ofAHeldPayout)).willReturn(RELEASED_PAYOUT_FAILED);
    given(redemptionHoldService.release(ofAHoldBeforeHoldTimes)).willReturn(RELEASED);

    job.applyReleases();

    then(redemptionHoldService).should().release(ofAHoldBeforeHoldTimes);
  }

  @Test
  void appliesNothingWhenAmlServiceCannotAnswer() {
    given(redemptionReleases.pending()).willThrow(new IllegalStateException("aml-service is down"));

    job.applyReleases();

    then(redemptionHoldService).shouldHaveNoInteractions();
  }

  @Test
  void appliesNothingWhenNothingIsReleased() {
    given(redemptionReleases.pending()).willReturn(List.of());

    job.applyReleases();

    then(redemptionHoldService).shouldHaveNoInteractions();
  }
}
