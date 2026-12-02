package ee.tuleva.onboarding.investment.jobrun;

import static ee.tuleva.onboarding.investment.jobrun.JobRunOutcome.SUCCEEDED;
import static ee.tuleva.onboarding.investment.jobrun.JobRunTriggerSource.MANUAL;
import static ee.tuleva.onboarding.investment.jobrun.JobRunTriggerSource.SCHEDULE;
import static java.time.ZoneOffset.UTC;
import static java.time.temporal.ChronoUnit.DAYS;
import static java.time.temporal.ChronoUnit.SECONDS;
import static org.assertj.core.api.Assertions.assertThat;

import java.time.Clock;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.jdbc.test.autoconfigure.JdbcTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.support.GeneratedKeyHolder;

@JdbcTest
@Import({JobRunRetentionJob.class, JobRunLog.class, JobRunRetentionJobIT.FixedClock.class})
class JobRunRetentionJobIT {

  private static final Instant NOW = Instant.parse("2026-12-02T01:40:00Z");
  private static final Instant NINETY_DAYS_AGO = NOW.minus(90, DAYS);

  @TestConfiguration
  static class FixedClock {
    @Bean
    Clock clock() {
      return Clock.fixed(NOW, UTC);
    }
  }

  @Autowired JobRunRetentionJob job;
  @Autowired JobRunLog jobRunLog;
  @Autowired JdbcClient jdbcClient;

  @Test
  void aRunStartedMoreThanNinetyDaysAgoIsDeleted() {
    save(scheduledRun("TransactionCommandJob", NINETY_DAYS_AGO.minus(1, SECONDS)));

    job.deleteTheRunsOlderThanTheRetention();

    assertThat(remainingStarts()).isEmpty();
  }

  @Test
  void aRunStartedNinetyDaysAgoOrLaterIsKept() {
    save(scheduledRun("TransactionCommandJob", NINETY_DAYS_AGO));
    save(scheduledRun("TransactionCommandJob", NOW.minus(1, DAYS)));

    job.deleteTheRunsOlderThanTheRetention();

    assertThat(remainingStarts()).containsExactly(NINETY_DAYS_AGO, NOW.minus(1, DAYS));
  }

  @Test
  void anOldManuallyTriggeredRunIsDeletedAndItsTriggerKept() {
    long triggerId = aTrigger();
    save(
        run("LimitCheckJob", NINETY_DAYS_AGO.minus(1, DAYS))
            .triggerSource(MANUAL)
            .jobTriggerId(triggerId)
            .build());

    job.deleteTheRunsOlderThanTheRetention();

    assertThat(remainingStarts()).isEmpty();
    assertThat(
            jdbcClient
                .sql("SELECT count(*) FROM investment_job_trigger WHERE id = :id")
                .param("id", triggerId)
                .query(Long.class)
                .single())
        .isEqualTo(1);
  }

  private void save(JobRun run) {
    jobRunLog.save(run);
  }

  private static JobRun scheduledRun(String jobName, Instant startedAt) {
    return run(jobName, startedAt).triggerSource(SCHEDULE).build();
  }

  private static JobRun.JobRunBuilder run(String jobName, Instant startedAt) {
    return JobRun.builder()
        .jobName(jobName)
        .startedAt(startedAt)
        .finishedAt(startedAt)
        .outcome(SUCCEEDED);
  }

  private long aTrigger() {
    var key = new GeneratedKeyHolder();
    jdbcClient
        .sql(
            "INSERT INTO investment_job_trigger (job_name, status)"
                + " VALUES ('LimitCheckJob', 'COMPLETED')")
        .update(key, "id");
    return key.getKey().longValue();
  }

  private List<Instant> remainingStarts() {
    return jdbcClient
        .sql("SELECT started_at FROM investment_job_run ORDER BY started_at")
        .query((row, rowNum) -> row.getObject("started_at", OffsetDateTime.class).toInstant())
        .list();
  }
}
