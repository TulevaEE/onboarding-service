package ee.tuleva.onboarding.investment.event.trigger;

import ee.tuleva.onboarding.investment.event.JobBusyException;
import java.time.Clock;
import java.time.Duration;
import lombok.RequiredArgsConstructor;
import net.javacrumbs.shedlock.core.LockConfiguration;
import net.javacrumbs.shedlock.core.LockProvider;
import net.javacrumbs.shedlock.core.SimpleLock;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
class JobRerunLocks {

  private static final Duration A_STOPPED_RERUN_HOLDS_ITS_JOBS_LOCK_AT_MOST = Duration.ofHours(1);

  private final ObjectProvider<LockProvider> lockProvider;
  private final Clock clock;

  Runnable lock(RerunnableJob job) {
    SimpleLock lock =
        lockProvider()
            .lock(
                new LockConfiguration(
                    clock.instant(),
                    job.lockName(),
                    A_STOPPED_RERUN_HOLDS_ITS_JOBS_LOCK_AT_MOST,
                    Duration.ZERO))
            .orElseThrow(
                () ->
                    new JobBusyException(
                        "Job already running: jobName=%s, lockName=%s"
                            .formatted(job.name(), job.lockName())));
    return switch (job.locking()) {
      case HELD_BY_THE_RERUN -> lock::unlock;
      case TAKEN_BY_THE_JOB -> {
        lock.unlock();
        yield () -> {};
      }
    };
  }

  private LockProvider lockProvider() {
    LockProvider provider = lockProvider.getIfAvailable();
    if (provider == null) {
      throw new IllegalStateException(
          "Job rerun refused to run unlocked: no ShedLock LockProvider on this node"
              + " (scheduling.enabled=false)");
    }
    return provider;
  }
}
