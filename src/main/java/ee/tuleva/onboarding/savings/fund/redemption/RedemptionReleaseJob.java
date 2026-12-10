package ee.tuleva.onboarding.savings.fund.redemption;

import static java.util.function.Function.identity;
import static java.util.stream.Collectors.counting;
import static java.util.stream.Collectors.groupingBy;
import static java.util.stream.Collectors.toSet;

import ee.tuleva.onboarding.aml.RedemptionRelease;
import ee.tuleva.onboarding.aml.RedemptionReleases;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Slf4j
@Component
@RequiredArgsConstructor
class RedemptionReleaseJob {

  private final RedemptionReleases redemptionReleases;
  private final RedemptionHoldService redemptionHoldService;
  private final RedemptionHoldNotifier notifier;
  private final Set<Long> releaseIdsFailedOnce = ConcurrentHashMap.newKeySet();
  private final Set<Long> releaseIdsReported = ConcurrentHashMap.newKeySet();

  @Scheduled(cron = "0 */5 * * * *", zone = "Europe/Tallinn")
  @SchedulerLock(
      name = "RedemptionReleaseJob_applyReleases",
      lockAtMostFor = "15m",
      lockAtLeastFor = "1m")
  public void applyReleases() {
    List<RedemptionRelease> releases;
    try {
      releases = redemptionReleases.pending();
    } catch (Exception e) {
      log.error("Failed to read the redemption releases, applying none this time", e);
      return;
    }
    forgetFailuresOfReleasesNoLongerPending(releases);
    if (releases.isEmpty()) {
      return;
    }
    Map<Applied, Long> counts =
        releases.stream().map(this::apply).collect(groupingBy(identity(), counting()));
    log.info(
        "Applied the redemption releases: released={}, releasedWithPayoutFailed={}, skipped={},"
            + " failed={}",
        counts.getOrDefault(Applied.RELEASED, 0L),
        counts.getOrDefault(Applied.RELEASED_PAYOUT_FAILED, 0L),
        counts.getOrDefault(Applied.SKIPPED, 0L),
        counts.getOrDefault(Applied.FAILED, 0L));
  }

  private enum Applied {
    RELEASED,
    RELEASED_PAYOUT_FAILED,
    SKIPPED,
    FAILED
  }

  private Applied apply(RedemptionRelease release) {
    try {
      var outcome = redemptionHoldService.release(release);
      forgetFailures(release.releaseId());
      return switch (outcome) {
        case RELEASED -> Applied.RELEASED;
        case RELEASED_PAYOUT_FAILED -> Applied.RELEASED_PAYOUT_FAILED;
        case SKIPPED -> Applied.SKIPPED;
      };
    } catch (Exception e) {
      log.error(
          "Failed to apply a redemption release: id={}, releaseId={}",
          release.requestId(),
          release.releaseId(),
          e);
      reportWhenFailingAgain(release);
      return Applied.FAILED;
    }
  }

  private void reportWhenFailingAgain(RedemptionRelease release) {
    long releaseId = release.releaseId();
    if (releaseIdsFailedOnce.add(releaseId) || releaseIdsReported.contains(releaseId)) {
      return;
    }
    if (notifier.notifyReleaseNotApplied(release.requestId(), releaseId)) {
      releaseIdsReported.add(releaseId);
    }
  }

  private void forgetFailuresOfReleasesNoLongerPending(List<RedemptionRelease> releases) {
    Set<Long> pendingReleaseIds =
        releases.stream().map(RedemptionRelease::releaseId).collect(toSet());
    releaseIdsFailedOnce.retainAll(pendingReleaseIds);
    releaseIdsReported.retainAll(pendingReleaseIds);
  }

  private void forgetFailures(long releaseId) {
    releaseIdsFailedOnce.remove(releaseId);
    releaseIdsReported.remove(releaseId);
  }
}
