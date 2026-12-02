package ee.tuleva.onboarding.investment.jobrun;

import static ee.tuleva.onboarding.investment.JobRunSchedule.JOB_RUN_RETENTION;
import static ee.tuleva.onboarding.investment.JobRunSchedule.TIMEZONE;

import java.time.Clock;
import java.time.Duration;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Slf4j
@Component
@RequiredArgsConstructor
class JobRunRetentionJob {

  private static final Duration RUNS_ARE_KEPT_FOR = Duration.ofDays(90);

  private final JobRunLog jobRunLog;
  private final Clock clock;

  @Scheduled(cron = JOB_RUN_RETENTION, zone = TIMEZONE)
  @SchedulerLock(name = "JobRunRetentionJob", lockAtMostFor = "PT10M", lockAtLeastFor = "PT1M")
  void deleteTheRunsOlderThanTheRetention() {
    var keptFrom = clock.instant().minus(RUNS_ARE_KEPT_FOR);
    int deleted = jobRunLog.deleteStartedBefore(keptFrom);
    log.info("Deleted job runs past their retention: deleted={}, keptFrom={}", deleted, keptFrom);
  }
}
