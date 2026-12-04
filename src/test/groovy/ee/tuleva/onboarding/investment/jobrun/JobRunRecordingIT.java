package ee.tuleva.onboarding.investment.jobrun;

import static java.time.ZoneOffset.UTC;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.transaction.annotation.Propagation.NOT_SUPPORTED;

import ee.tuleva.onboarding.config.SchedulerLockConfiguration;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Clock;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import lombok.extern.slf4j.Slf4j;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.jdbc.test.autoconfigure.JdbcTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.EnableAspectJAutoProxy;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.test.context.TestPropertySource;
import org.springframework.transaction.annotation.Transactional;

@JdbcTest
@Import({
  JobRunRecordingAspect.class,
  JobRunRecorder.class,
  JobRunLog.class,
  SchedulerLockConfiguration.class,
  JobRunRecordingIT.Jobs.class
})
@TestPropertySource(properties = "scheduling.enabled=true")
@Transactional(propagation = NOT_SUPPORTED)
class JobRunRecordingIT {

  private static final Instant NOW = Instant.parse("2026-12-02T07:00:00Z");
  private static final String SUCCEEDING_JOB = "JobRunRecordingIT.SucceedingJob";
  private static final String FAILING_JOB = "JobRunRecordingIT.FailingJob";
  private static final String LOCKED_JOB = "JobRunRecordingIT.LockedJob";
  private static final String NOTIFYING_JOB = "JobRunRecordingIT.NotifyingJob";
  private static final IllegalStateException NOTIFIED_ERROR =
      new IllegalStateException("no positions for the month");

  @TestConfiguration
  @EnableAspectJAutoProxy(proxyTargetClass = true)
  static class Jobs {
    @Bean
    Clock clock() {
      return Clock.fixed(NOW, UTC);
    }

    @Bean
    SucceedingJob succeedingJob() {
      return new SucceedingJob();
    }

    @Bean
    FailingJob failingJob() {
      return new FailingJob();
    }

    @Bean
    LockedJob lockedJob() {
      return new LockedJob();
    }

    @Bean
    NotifyingJob notifyingJob() {
      return new NotifyingJob();
    }
  }

  @Slf4j
  static class NotifyingJob {
    @Scheduled(cron = "-")
    @SchedulerLock(name = NOTIFYING_JOB, lockAtMostFor = "PT1M")
    void run() {
      try {
        throw NOTIFIED_ERROR;
      } catch (IllegalStateException e) {
        log.error("Ownership limit check failed, notifying: month={}", "2026-11", e);
      }
    }
  }

  static class SucceedingJob {
    private final AtomicInteger runs = new AtomicInteger();

    @Scheduled(cron = "-")
    @SchedulerLock(name = SUCCEEDING_JOB, lockAtMostFor = "PT1M")
    void run() {
      runs.incrementAndGet();
    }

    int runs() {
      return runs.get();
    }
  }

  static class FailingJob {
    @Scheduled(cron = "-")
    @SchedulerLock(name = FAILING_JOB, lockAtMostFor = "PT1M")
    void run() {
      throw new IllegalStateException("no NAV for the day");
    }
  }

  static class LockedJob {
    private final AtomicInteger runs = new AtomicInteger();

    @Scheduled(cron = "-")
    @SchedulerLock(name = LOCKED_JOB, lockAtMostFor = "PT1M")
    void run() {
      runs.incrementAndGet();
    }

    int runs() {
      return runs.get();
    }
  }

  record Row(
      String jobName,
      String triggerSource,
      @Nullable Long jobTriggerId,
      Instant startedAt,
      Instant finishedAt,
      String outcome,
      @Nullable String errorSummary) {}

  @Autowired SucceedingJob succeedingJob;
  @Autowired FailingJob failingJob;
  @Autowired LockedJob lockedJob;
  @Autowired NotifyingJob notifyingJob;
  @Autowired JobRunRecorder recorder;
  @Autowired JdbcClient jdbcClient;

  @BeforeEach
  @AfterEach
  void emptyTheTables() {
    jdbcClient.sql("DELETE FROM investment_job_run").update();
    jdbcClient.sql("DELETE FROM investment_job_trigger").update();
    jdbcClient
        .sql("DELETE FROM shedlock WHERE name IN (:names)")
        .param("names", List.of(SUCCEEDING_JOB, FAILING_JOB, LOCKED_JOB, NOTIFYING_JOB))
        .update();
  }

  @Test
  void aScheduledJobThatReturnsWritesASucceededRunUnderItsLockName() {
    succeedingJob.run();

    assertThat(succeedingJob.runs()).isEqualTo(1);
    assertThat(recordedRuns())
        .containsExactly(new Row(SUCCEEDING_JOB, "SCHEDULE", null, NOW, NOW, "SUCCEEDED", null));
  }

  @Test
  void aScheduledJobThatThrowsWritesAFailedRunWithItsErrorClassAndStillThrows() {
    assertThatThrownBy(failingJob::run).isInstanceOf(IllegalStateException.class);

    assertThat(recordedRuns())
        .containsExactly(
            new Row(
                FAILING_JOB,
                "SCHEDULE",
                null,
                NOW,
                NOW,
                "FAILED",
                new IllegalStateException("no NAV for the day").toString()));
  }

  @Test
  void aScheduledJobThatCatchesItsErrorAndLogsItWritesAFailedRunWithTheErrorClassAndReturns() {
    notifyingJob.run();

    assertThat(recordedRuns())
        .containsExactly(
            new Row(
                NOTIFYING_JOB, "SCHEDULE", null, NOW, NOW, "FAILED", NOTIFIED_ERROR.toString()));
  }

  @Test
  void aScheduledJobWhoseLockAnotherInstanceHoldsDoesNotRunAndWritesNoRun() {
    jdbcClient
        .sql(
            """
            INSERT INTO shedlock (name, lock_until, locked_at, locked_by)
            VALUES (:name, TIMESTAMP '2999-01-01 00:00:00', TIMESTAMP '2026-01-01 00:00:00',
                    'another-instance')
            """)
        .param("name", LOCKED_JOB)
        .update();

    lockedJob.run();

    assertThat(lockedJob.runs()).isZero();
    assertThat(recordedRuns()).isEmpty();
  }

  @Test
  void aManuallyTriggeredRunWritesItsTriggerId() {
    var key = new GeneratedKeyHolder();
    jdbcClient
        .sql(
            "INSERT INTO investment_job_trigger (job_name, status)"
                + " VALUES ('LimitCheckJob', 'PROCESSING')")
        .update(key, "id");
    long triggerId = key.getKey().longValue();

    recorder.recordTriggered("LimitCheckJob", triggerId, () -> {});

    assertThat(recordedRuns())
        .containsExactly(
            new Row("LimitCheckJob", "MANUAL", triggerId, NOW, NOW, "SUCCEEDED", null));
  }

  private List<Row> recordedRuns() {
    return jdbcClient
        .sql(
            """
            SELECT job_name, trigger_source, job_trigger_id, started_at, finished_at, outcome,
                   error_summary
            FROM investment_job_run
            ORDER BY id
            """)
        .query((row, rowNum) -> row(row))
        .list();
  }

  private static Row row(ResultSet row) throws SQLException {
    return new Row(
        row.getString("job_name"),
        row.getString("trigger_source"),
        row.getObject("job_trigger_id", Long.class),
        row.getObject("started_at", OffsetDateTime.class).toInstant(),
        row.getObject("finished_at", OffsetDateTime.class).toInstant(),
        row.getString("outcome"),
        row.getString("error_summary"));
  }
}
