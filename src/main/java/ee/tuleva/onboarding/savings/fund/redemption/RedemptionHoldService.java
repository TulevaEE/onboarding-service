package ee.tuleva.onboarding.savings.fund.redemption;

import static ee.tuleva.onboarding.savings.fund.redemption.RedemptionHoldReason.MANUAL;
import static ee.tuleva.onboarding.savings.fund.redemption.RedemptionHoldReason.SANCTION;
import static ee.tuleva.onboarding.savings.fund.redemption.RedemptionHoldService.ReleaseOutcome.RELEASED;
import static ee.tuleva.onboarding.savings.fund.redemption.RedemptionHoldService.ReleaseOutcome.RELEASED_PAYOUT_FAILED;
import static ee.tuleva.onboarding.savings.fund.redemption.RedemptionHoldService.ReleaseOutcome.SKIPPED;
import static ee.tuleva.onboarding.savings.fund.redemption.RedemptionRequest.Status.*;
import static ee.tuleva.onboarding.time.ClockHolder.clock;
import static java.util.Objects.requireNonNull;

import ee.tuleva.onboarding.aml.RedemptionRelease;
import ee.tuleva.onboarding.banking.payment.OutgoingPaymentLookup;
import ee.tuleva.onboarding.banking.payment.OutgoingPaymentStatus;
import ee.tuleva.onboarding.savings.fund.redemption.RedemptionRequest.Status;
import ee.tuleva.onboarding.savings.fund.redemption.RedemptionVerdict.TakeoverSignal;
import java.util.EnumSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Predicate;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

@Service
@Slf4j
@RequiredArgsConstructor
public class RedemptionHoldService {

  static final String SYSTEM = "SYSTEM";

  private static final List<Status> HOLDABLE_STATUSES =
      List.of(RESERVED, FROZEN, VERIFIED, PAYOUT_HELD);

  private static final Set<Status> STATUSES_BEFORE_PAYOUT = EnumSet.of(RESERVED, VERIFIED);

  private final RedemptionRequestRepository repository;
  private final RedemptionStatusService redemptionStatusService;
  private final RedemptionPayoutService payoutService;
  private final RedemptionHoldNotifier notifier;
  private final TransactionTemplate transactionTemplate;
  private final OutgoingPaymentLookup outgoingPaymentLookup;

  enum ReleaseOutcome {
    RELEASED,
    RELEASED_PAYOUT_FAILED,
    SKIPPED
  }

  @Transactional
  public void freeze(UUID id) {
    RedemptionRequest request = findForUpdate(id);
    if (request.getStatus() != RESERVED) {
      throw new IllegalStateException(
          "Only reserved redemptions can be frozen: id=" + id + ", status=" + request.getStatus());
    }
    request.startHold(Set.of(SANCTION), SYSTEM, null);
    repository.save(request);
    redemptionStatusService.changeStatus(id, FROZEN);
    markNotifiedIfSent(request, notifier::notifyFrozen);
    log.info("Redemption frozen: id={}, reason={}", id, SANCTION);
  }

  @Transactional
  public void holdPayout(
      UUID id, Set<RedemptionHoldReason> reasons, Set<TakeoverSignal> takeoverSignals) {
    TakeoverSignals signals = new TakeoverSignals(takeoverSignals);
    holdPayout(id, reasons, SYSTEM, signals, signals.holdComment());
  }

  @Transactional
  public void holdPayoutManually(UUID id, String by, String comment) {
    if (SYSTEM.equals(by)) {
      throw new IllegalArgumentException(
          "Manual hold cannot be attributed to the system: id=" + id + ", by=" + by);
    }
    holdPayout(id, Set.of(MANUAL), by, TakeoverSignals.NONE, comment);
  }

  private void holdPayout(
      UUID id,
      Set<RedemptionHoldReason> reasons,
      String by,
      TakeoverSignals takeoverSignals,
      @Nullable String comment) {
    RedemptionRequest request = findForUpdate(id);
    if (!STATUSES_BEFORE_PAYOUT.contains(request.getStatus())) {
      throw new IllegalStateException(
          "Payout can be held only before it is sent: id="
              + id
              + ", status="
              + request.getStatus());
    }
    if (request.hasActiveHold()) {
      addHoldReasons(request, reasons, takeoverSignals);
      return;
    }
    request.startHold(reasons, by, comment);
    repository.save(request);
    if (isFundedAwaitingPayout(request)) {
      redemptionStatusService.changeStatus(id, PAYOUT_HELD);
    }
    markNotifiedIfSent(request, notifier::notifyPayoutHold);
    log.info("Redemption payout held: id={}, reasons={}, by={}", id, reasons, by);
  }

  public void releaseFrozen(UUID id, String by, String reason) {
    release(id, by, reason, RedemptionHoldService::requireFrozen);
  }

  private static boolean requireFrozen(RedemptionRequest request) {
    if (request.getStatus() != FROZEN) {
      throw new RedemptionReleaseRefusedException(request);
    }
    return true;
  }

  ReleaseOutcome release(RedemptionRelease approved) {
    return release(
        approved.requestId(),
        approved.by(),
        approved.reason(),
        request -> isReleasableBy(request, approved));
  }

  private ReleaseOutcome release(
      UUID id, String by, String reason, Predicate<RedemptionRequest> releasable) {
    Optional<Released> released =
        requireNonNull(
            transactionTemplate.execute(
                tx ->
                    Optional.of(findForUpdate(id))
                        .filter(releasable)
                        .map(request -> recordRelease(request, by, reason))));
    if (released.isEmpty()) {
      return SKIPPED;
    }
    return switch (released.get().from()) {
      case PAYOUT_HELD -> payOutReleased(id, released.get().claimedPayout());
      case FAILED -> {
        notifier.notifyPayoutNotCompleted(id);
        yield RELEASED;
      }
      default -> {
        notifier.notifyReleased(id);
        yield RELEASED;
      }
    };
  }

  private record Released(Status from, Optional<RedemptionRequest> claimedPayout) {}

  private ReleaseOutcome payOutReleased(UUID id, Optional<RedemptionRequest> claimedPayout) {
    if (claimedPayout.filter(payoutService::trySendReleasedPayout).isPresent()) {
      notifier.notifyReleased(id);
      return RELEASED;
    }
    notifier.notifyPayoutNotCompleted(id);
    return RELEASED_PAYOUT_FAILED;
  }

  private Released recordRelease(RedemptionRequest request, String by, String reason) {
    Status status = request.getStatus();
    if (status == FROZEN) {
      requeue(request, by, reason);
    } else {
      recordReview(request, by, reason);
    }
    log.info("Redemption released: id={}, from={}, by={}", request.getId(), status, by);
    return new Released(status, Optional.of(request).filter(payoutService::claimReleasedPayout));
  }

  private void requeue(RedemptionRequest request, String by, String reason) {
    request.setRequeuedAt(clock().instant());
    recordReview(request, by, reason);
    redemptionStatusService.changeStatus(request.getId(), VERIFIED);
  }

  private static boolean isReleasableBy(RedemptionRequest request, RedemptionRelease approved) {
    if (request.isReleasableAs(approved.heldAt(), approved.reasons())) {
      return true;
    }
    log.warn(
        "Redemption release skipped, the request no longer holds what was released: id={},"
            + " releaseId={}, status={}, activeHold={}, holdAt={}, releasedHoldAt={},"
            + " holdReasons={}, releasedReasons={}",
        request.getId(),
        approved.releaseId(),
        request.getStatus(),
        request.hasActiveHold(),
        request.getHoldAt(),
        approved.heldAt(),
        request.getHoldReasons(),
        approved.reasons());
    return false;
  }

  public void resendUnsentHoldNotifications() {
    for (RedemptionRequest request : repository.findWithUnsentHoldNotification(HOLDABLE_STATUSES)) {
      if (notifier.notifyHold(request)) {
        repository.markHoldNotified(request.getId(), clock().instant());
      }
    }
  }

  private void addHoldReasons(
      RedemptionRequest request,
      Set<RedemptionHoldReason> reasons,
      TakeoverSignals takeoverSignals) {
    Set<RedemptionHoldReason> merged = EnumSet.noneOf(RedemptionHoldReason.class);
    merged.addAll(request.getHoldReasons());
    if (merged.addAll(reasons)) {
      request.setHoldReasons(merged);
      repository.save(request);
    }
    log.info(
        "Redemption already on hold, reasons merged: id={}, reasons={}, takeoverSignals={}",
        request.getId(),
        request.getHoldReasons(),
        takeoverSignals.inSignalOrder());
  }

  private void recordReview(RedemptionRequest request, String by, String reason) {
    request.setReviewedBy(by);
    request.setReviewReason(reason);
    request.setReviewedAt(clock().instant());
    request.setHoldReleasedAt(clock().instant());
    repository.save(request);
  }

  private void markNotifiedIfSent(
      RedemptionRequest request, Predicate<RedemptionRequest> notification) {
    if (notification.test(request)) {
      request.setHoldNotifiedAt(clock().instant());
      repository.save(request);
    }
  }

  private boolean isFundedAwaitingPayout(RedemptionRequest request) {
    UUID batchId = request.getBatchId();
    return request.getStatus() == VERIFIED && batchId != null && transferWentOut(batchId);
  }

  private boolean transferWentOut(UUID batchId) {
    return outgoingPaymentLookup
        .findStatusForSource(batchId)
        .filter(status -> status != OutgoingPaymentStatus.FAILED)
        .isPresent();
  }

  private RedemptionRequest findForUpdate(UUID id) {
    return repository
        .findByIdForUpdate(id)
        .orElseThrow(() -> new IllegalArgumentException("Redemption request not found: id=" + id));
  }
}
