package ee.tuleva.onboarding.investment.jobrun;

import java.sql.Timestamp;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
@RequiredArgsConstructor
class JobRunLog {

  private final JdbcClient jdbcClient;

  void save(JobRun run) {
    jdbcClient
        .sql(
            """
            INSERT INTO investment_job_run
              (job_name, trigger_source, job_trigger_id, started_at, finished_at, outcome,
               error_summary)
            VALUES
              (:jobName, :triggerSource, :jobTriggerId, :startedAt, :finishedAt, :outcome,
               :errorSummary)
            """)
        .param("jobName", run.jobName())
        .param("triggerSource", run.triggerSource().name())
        .param("jobTriggerId", run.jobTriggerId())
        .param("startedAt", Timestamp.from(run.startedAt()))
        .param("finishedAt", Timestamp.from(run.finishedAt()))
        .param("outcome", run.outcome().name())
        .param("errorSummary", run.errorSummary())
        .update();
  }
}
