package ee.tuleva.onboarding.investment.kid;

import static ee.tuleva.onboarding.investment.JobRunSchedule.KID_CALCULATION_EACH_WORKING_DAY;
import static ee.tuleva.onboarding.investment.JobRunSchedule.TIMEZONE;

import ee.tuleva.onboarding.investment.event.JobBusyException;
import ee.tuleva.onboarding.investment.event.RunKidCalculationRequested;
import java.time.Clock;
import java.time.Duration;
import lombok.RequiredArgsConstructor;
import net.javacrumbs.shedlock.core.LockConfiguration;
import net.javacrumbs.shedlock.core.LockProvider;
import net.javacrumbs.shedlock.core.SimpleLock;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.springframework.context.annotation.Profile;
import org.springframework.context.event.EventListener;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
@Profile({"production", "staging"})
public class KidCalculationJob {

  private static final String LOCK = "KidCalculationJob";
  private static final Duration LOCK_AT_MOST_FOR = Duration.ofMinutes(15);

  private final KidCalculationService service;
  private final KidCalculationNotifier notifier;
  private final LockProvider lockProvider;
  private final Clock clock;

  @Scheduled(cron = KID_CALCULATION_EACH_WORKING_DAY, zone = TIMEZONE)
  @SchedulerLock(name = LOCK, lockAtMostFor = "PT15M", lockAtLeastFor = "PT1M")
  void calculateTheMissingMonths() {
    notifier.notifyRuns(service.calculateTheMissingMonths());
  }

  @EventListener(RunKidCalculationRequested.class)
  void onKidCalculationRequested() {
    SimpleLock lock =
        lockProvider
            .lock(new LockConfiguration(clock.instant(), LOCK, LOCK_AT_MOST_FOR, Duration.ZERO))
            .orElseThrow(
                () -> new JobBusyException("KID calculation already running: lockName=" + LOCK));
    try {
      notifier.notifyRuns(service.calculateTheMissingMonths());
    } finally {
      lock.unlock();
    }
  }
}
