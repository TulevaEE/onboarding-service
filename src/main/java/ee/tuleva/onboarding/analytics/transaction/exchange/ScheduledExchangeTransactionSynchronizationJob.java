package ee.tuleva.onboarding.analytics.transaction.exchange;

import ee.tuleva.onboarding.deadline.MandateDeadlinesService;
import java.time.Clock;
import java.time.LocalDate;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.springframework.context.annotation.Profile;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Slf4j
@Component
@RequiredArgsConstructor
@Profile("!dev")
public class ScheduledExchangeTransactionSynchronizationJob {

  private final ExchangeTransactionSynchronizer exchangeTransactionSynchronizer;
  private final MandateDeadlinesService mandateDeadlinesService;
  private final Clock clock;

  @Scheduled(cron = "0 0 2 * * ?", zone = "Europe/Tallinn")
  @SchedulerLock(
      name = "ScheduledExchangeTransactionSynchronizationJob_run",
      lockAtMostFor = "23h",
      lockAtLeastFor = "30m")
  public void run() {
    log.info("Starting exchange transactions synchronization job");

    // Get the period start date for yesterday to ensure we capture all transactions
    // from the correct period, even when running at the beginning of a new period
    LocalDate yesterday = LocalDate.now(clock).minusDays(1);
    LocalDate startDate = mandateDeadlinesService.getPeriodStartDate(yesterday);

    try {
      exchangeTransactionSynchronizer.sync(startDate, Optional.empty(), Optional.empty(), false);
      log.info("Transactions exchange synchronization job completed");
    } catch (Exception e) {
      log.error(
          "Exchange transaction synchronization job failed: startDate={}, error={}",
          startDate,
          e.getMessage(),
          e);
    }
  }
}
