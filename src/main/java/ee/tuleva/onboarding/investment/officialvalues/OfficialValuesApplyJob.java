package ee.tuleva.onboarding.investment.officialvalues;

import static ee.tuleva.onboarding.investment.JobRunSchedule.OFFICIAL_VALUES_APPLY;
import static ee.tuleva.onboarding.investment.JobRunSchedule.TIMEZONE;

import lombok.RequiredArgsConstructor;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Profile;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
@Profile({"production", "staging"})
@ConditionalOnProperty(name = "investment.official-values.apply-enabled", havingValue = "true")
class OfficialValuesApplyJob {

  private final OfficialValuesApplyService service;

  @Scheduled(cron = OFFICIAL_VALUES_APPLY, zone = TIMEZONE)
  @SchedulerLock(name = "OfficialValuesApplyJob", lockAtMostFor = "PT10M", lockAtLeastFor = "PT1M")
  void applyDue() {
    service.applyDue();
  }
}
