package ee.tuleva.onboarding.institutionalsector;

import lombok.RequiredArgsConstructor;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
class InstitutionalSectorImportJob {

  private final InstitutionalSectorImporter importer;

  @Scheduled(cron = "0 0 5 * * MON", zone = "Europe/Tallinn")
  @SchedulerLock(
      name = "InstitutionalSectorImportJob",
      lockAtMostFor = "30m",
      lockAtLeastFor = "1m")
  void importList() {
    importer.importList();
  }
}
