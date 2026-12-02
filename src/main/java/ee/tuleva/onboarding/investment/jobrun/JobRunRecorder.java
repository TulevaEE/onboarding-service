package ee.tuleva.onboarding.investment.jobrun;

import static ee.tuleva.onboarding.investment.jobrun.JobRunOutcome.FAILED;
import static ee.tuleva.onboarding.investment.jobrun.JobRunOutcome.SUCCEEDED;
import static ee.tuleva.onboarding.investment.jobrun.JobRunTriggerSource.MANUAL;
import static ee.tuleva.onboarding.investment.jobrun.JobRunTriggerSource.SCHEDULE;

import ee.tuleva.onboarding.investment.event.JobBusyException;
import java.time.Clock;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

@Slf4j
@Component
@RequiredArgsConstructor
public class JobRunRecorder {

  private static final int ERROR_SUMMARY_LENGTH = 2000;

  private final JobRunLog jobRunLog;
  private final Clock clock;

  @FunctionalInterface
  interface Job<E extends Throwable> {
    @Nullable Object run() throws E;
  }

  <E extends Throwable> @Nullable Object recordScheduled(String jobName, Job<E> job) throws E {
    return record(JobRun.builder().jobName(jobName).triggerSource(SCHEDULE), job);
  }

  public void recordTriggered(String jobName, long jobTriggerId, Runnable job) {
    record(
        JobRun.builder().jobName(jobName).triggerSource(MANUAL).jobTriggerId(jobTriggerId),
        () -> {
          job.run();
          return null;
        });
  }

  private <E extends Throwable> @Nullable Object record(JobRun.JobRunBuilder run, Job<E> job)
      throws E {
    run.startedAt(clock.instant());
    try {
      var result = job.run();
      save(run.outcome(SUCCEEDED));
      return result;
    } catch (JobBusyException busy) {
      throw busy;
    } catch (Throwable error) {
      save(run.outcome(FAILED).errorSummary(summaryOf(error)));
      throw error;
    }
  }

  private void save(JobRun.JobRunBuilder run) {
    var finished = run.finishedAt(clock.instant()).build();
    try {
      jobRunLog.save(finished);
    } catch (RuntimeException e) {
      log.error(
          "Job run could not be recorded: jobName={}, outcome={}",
          finished.jobName(),
          finished.outcome(),
          e);
    }
  }

  private static String summaryOf(Throwable error) {
    var summary = error.toString();
    return summary.length() > ERROR_SUMMARY_LENGTH
        ? summary.substring(0, ERROR_SUMMARY_LENGTH)
        : summary;
  }
}
