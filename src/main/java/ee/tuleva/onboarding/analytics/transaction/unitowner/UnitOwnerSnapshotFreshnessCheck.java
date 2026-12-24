package ee.tuleva.onboarding.analytics.transaction.unitowner;

import java.time.Clock;
import java.time.LocalDate;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.springframework.context.annotation.Profile;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Slf4j
@Component
@RequiredArgsConstructor
@Profile("production")
public class UnitOwnerSnapshotFreshnessCheck {

  private final UnitOwnerRepository unitOwnerRepository;
  private final Clock clock;

  @Scheduled(cron = "0 0 6 * * *", zone = "Europe/Tallinn")
  @SchedulerLock(
      name = "UnitOwnerSnapshotFreshnessCheck_alertWhenTodaysSnapshotIsMissing",
      lockAtMostFor = "23h",
      lockAtLeastFor = "30m")
  public void alertWhenTodaysSnapshotIsMissing() {
    LocalDate today = LocalDate.now(clock);
    var latestSnapshotDate = unitOwnerRepository.findLatestSnapshotDate();
    if (latestSnapshotDate.filter(today::equals).isPresent()) {
      return;
    }
    log.error(
        "Unit owner snapshot is stale, so new unit owners get no first payment email, guardian"
            + " lookup or III pillar screening until a sync succeeds: latestSnapshotDate={},"
            + " today={}",
        latestSnapshotDate.orElse(null),
        today);
  }
}
