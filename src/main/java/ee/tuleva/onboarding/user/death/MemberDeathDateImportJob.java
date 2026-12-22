package ee.tuleva.onboarding.user.death;

import lombok.RequiredArgsConstructor;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
class MemberDeathDateImportJob {

  private final MemberDeathDateImporter importer;

  @Scheduled(cron = "0 30 5 * * MON", zone = "Europe/Tallinn")
  @SchedulerLock(name = "MemberDeathDateImportJob", lockAtMostFor = "30m", lockAtLeastFor = "1m")
  void importDatesOfDeath() {
    importer.importDatesOfDeath();
  }
}
