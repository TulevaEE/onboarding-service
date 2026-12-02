package ee.tuleva.onboarding.savings.fund.redemption;

import static java.util.function.Function.identity;
import static java.util.stream.Collectors.counting;
import static java.util.stream.Collectors.groupingBy;

import ee.tuleva.onboarding.aml.RedemptionRelease;
import ee.tuleva.onboarding.aml.RedemptionReleases;
import java.util.List;
import java.util.Map;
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
      return switch (redemptionHoldService.release(release)) {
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
      return Applied.FAILED;
    }
  }
}
