package ee.tuleva.onboarding.investment.jobrun;

import static ee.tuleva.onboarding.investment.jobrun.JobRunOutcome.FAILED;
import static ee.tuleva.onboarding.investment.jobrun.JobRunOutcome.SUCCEEDED;
import static ee.tuleva.onboarding.investment.jobrun.JobRunTriggerSource.MANUAL;
import static ee.tuleva.onboarding.investment.jobrun.JobRunTriggerSource.SCHEDULE;

import ee.tuleva.onboarding.investment.event.JobBusyException;
import ee.tuleva.onboarding.investment.event.JobLockLostException;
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
    var errorsLogged = ErrorsLoggedDuringJobRuns.start();
    @Nullable Object result;
    try {
      result = job.run();
    } catch (Throwable error) {
      errorsLogged.end();
      if (!neverStarted(error)) {
        save(failed(run, error.toString()));
      }
      throw error;
    }
    save(
        errorsLogged
            .end()
            .map(loggedError -> failed(run, loggedError))
            .orElseGet(() -> run.outcome(SUCCEEDED)));
    return result;
  }

  private static boolean neverStarted(Throwable error) {
    return error instanceof JobBusyException && !(error instanceof JobLockLostException);
  }

  private static JobRun.JobRunBuilder failed(JobRun.JobRunBuilder run, String error) {
    return run.outcome(FAILED).errorSummary(cutToTheSummaryLength(error));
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

  private static String cutToTheSummaryLength(String error) {
    return error.length() > ERROR_SUMMARY_LENGTH ? error.substring(0, ERROR_SUMMARY_LENGTH) : error;
  }
}
