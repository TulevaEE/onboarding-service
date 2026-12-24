package ee.tuleva.onboarding.investment.transaction.ingest;

import static ee.tuleva.onboarding.investment.JobRunSchedule.IMPORT_BUSINESS_HOURS;
import static ee.tuleva.onboarding.investment.JobRunSchedule.TIMEZONE;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.springframework.context.annotation.Profile;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Slf4j
@Component
@Profile({"production", "staging"})
@RequiredArgsConstructor
class OrderEmailCopyImportJob {

  private final OrderEmailCopyImporter importer;

  @Scheduled(cron = IMPORT_BUSINESS_HOURS, zone = TIMEZONE)
  @SchedulerLock(name = "OrderEmailCopyImportJob", lockAtMostFor = "10m", lockAtLeastFor = "1m")
  public void run() {
    try {
      log.info("Order e-mail copy import completed: importedCount={}", importer.importNew());
    } catch (RuntimeException e) {
      log.error("Order e-mail copy import failed: error={}", e.getMessage(), e);
    }
  }
}
