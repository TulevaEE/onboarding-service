package ee.tuleva.onboarding.investment.jobrun;

import static ee.tuleva.onboarding.investment.jobrun.JobRunOutcome.FAILED;
import static ee.tuleva.onboarding.investment.jobrun.JobRunOutcome.SUCCEEDED;
import static ee.tuleva.onboarding.investment.jobrun.JobRunTriggerSource.MANUAL;
import static ee.tuleva.onboarding.investment.jobrun.JobRunTriggerSource.SCHEDULE;
import static java.time.ZoneOffset.UTC;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.then;
import static org.mockito.BDDMockito.willThrow;
import static org.mockito.Mockito.times;

import ch.qos.logback.classic.Logger;
import ee.tuleva.onboarding.investment.event.JobBusyException;
import ee.tuleva.onboarding.investment.event.JobLockLostException;
import java.time.Clock;
import java.time.Instant;
import java.time.YearMonth;
import java.util.concurrent.Executors;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.slf4j.LoggerFactory;

@ExtendWith(MockitoExtension.class)
class JobRunRecorderTest {

  private static final Instant NOW = Instant.parse("2026-12-02T07:00:00Z");

  private static final org.slf4j.Logger JOB_LOG = LoggerFactory.getLogger("OwnershipLimitCheckJob");

  @Mock JobRunLog jobRunLog;

  JobRunRecorder recorder;

  private final JobRunErrorAppender errorAppender = new JobRunErrorAppender();

  @BeforeEach
  void setUp() {
    recorder = new JobRunRecorder(jobRunLog, Clock.fixed(NOW, UTC));
    errorAppender.start();
    rootLogger().addAppender(errorAppender);
  }

  @AfterEach
  void detachTheErrorAppender() {
    rootLogger().detachAppender(errorAppender);
    errorAppender.stop();
  }

  private static Logger rootLogger() {
    return (Logger) LoggerFactory.getLogger(org.slf4j.Logger.ROOT_LOGGER_NAME);
  }

  @Test
  void aScheduledJobThatCatchesAndLogsItsErrorIsRecordedAsFailedWithTheErrorClass()
      throws Throwable {
    var error = new IllegalStateException("no positions for the month");

    var result =
        recorder.recordScheduled(
            "OwnershipLimitCheckJob",
            () -> {
              catchAndLog(error);
              return "notified";
            });

    assertThat(result).isEqualTo("notified");
    then(jobRunLog)
        .should()
        .save(run("OwnershipLimitCheckJob").outcome(FAILED).errorSummary(error.toString()).build());
  }

  @Test
  void aManuallyTriggeredRunThatCatchesAndLogsItsErrorIsRecordedAsFailed() {
    var error = new IllegalArgumentException();

    recorder.recordTriggered("LimitCheckJob", 42L, () -> catchAndLog(error));

    then(jobRunLog)
        .should()
        .save(
            run("LimitCheckJob")
                .triggerSource(MANUAL)
                .jobTriggerId(42L)
                .outcome(FAILED)
                .errorSummary("java.lang.IllegalArgumentException")
                .build());
  }

  @Test
  void theFirstOfSeveralCaughtErrorsIsTheOneRecorded() throws Throwable {
    var first = new IllegalStateException("first");

    recorder.recordScheduled(
        "LimitCheckJob",
        () -> {
          catchAndLog(first);
          catchAndLog(new IllegalArgumentException("second"));
          return null;
        });

    then(jobRunLog)
        .should()
        .save(run("LimitCheckJob").outcome(FAILED).errorSummary(first.toString()).build());
  }

  @Test
  void aThrownErrorIsRecordedOverAnEarlierCaughtOne() {
    var thrown = new IllegalArgumentException("thrown");

    assertThatThrownBy(
            () ->
                recorder.recordScheduled(
                    "LimitCheckJob",
                    () -> {
                      catchAndLog(new IllegalStateException("caught"));
                      throw thrown;
                    }))
        .isSameAs(thrown);
    then(jobRunLog)
        .should()
        .save(run("LimitCheckJob").outcome(FAILED).errorSummary(thrown.toString()).build());
  }

  @Test
  void anErrorLoggedWithoutAnExceptionLeavesTheRunSucceeded() throws Throwable {
    recorder.recordScheduled(
        "LimitCheckJob",
        () -> {
          JOB_LOG.error("Limit breached: fund={}", "TUK75");
          return null;
        });

    then(jobRunLog).should().save(run("LimitCheckJob").outcome(SUCCEEDED).build());
  }

  @Test
  void aWarningWithAnExceptionLeavesTheRunSucceeded() throws Throwable {
    recorder.recordScheduled(
        "CustodianOrderEmailAlerter",
        () -> {
          JOB_LOG.warn("Alert kept for the next run", new IllegalStateException());
          return null;
        });

    then(jobRunLog).should().save(run("CustodianOrderEmailAlerter").outcome(SUCCEEDED).build());
  }

  @Test
  void anErrorLoggedBeforeTheRunStartedLeavesTheRunSucceeded() throws Throwable {
    catchAndLog(new IllegalStateException("before the run"));

    recorder.recordScheduled("LimitCheckJob", () -> null);

    then(jobRunLog).should().save(run("LimitCheckJob").outcome(SUCCEEDED).build());
  }

  @Test
  void anErrorLoggedOnAnotherThreadLeavesTheRunSucceeded() throws Throwable {
    recorder.recordScheduled(
        "LimitCheckJob",
        () -> {
          try (var otherThread = Executors.newSingleThreadExecutor()) {
            otherThread.submit(() -> catchAndLog(new IllegalStateException())).get();
          }
          return null;
        });

    then(jobRunLog).should().save(run("LimitCheckJob").outcome(SUCCEEDED).build());
  }

  @Test
  void aCaughtErrorInANestedRunFailsBothRuns() throws Throwable {
    recorder.recordScheduled(
        "LimitCheckJob",
        () ->
            recorder.recordScheduled(
                "FeeAccrualPositionSyncJob",
                () -> {
                  catchAndLog(new IllegalStateException());
                  return null;
                }));

    then(jobRunLog)
        .should()
        .save(
            run("FeeAccrualPositionSyncJob")
                .outcome(FAILED)
                .errorSummary("java.lang.IllegalStateException")
                .build());
    then(jobRunLog)
        .should()
        .save(
            run("LimitCheckJob")
                .outcome(FAILED)
                .errorSummary("java.lang.IllegalStateException")
                .build());
  }

  @Test
  void aCaughtErrorAfterANestedRunEndedFailsOnlyTheOuterRun() throws Throwable {
    recorder.recordScheduled(
        "LimitCheckJob",
        () -> {
          recorder.recordScheduled("FeeAccrualPositionSyncJob", () -> null);
          catchAndLog(new IllegalStateException());
          return null;
        });

    then(jobRunLog).should().save(run("FeeAccrualPositionSyncJob").outcome(SUCCEEDED).build());
    then(jobRunLog)
        .should()
        .save(
            run("LimitCheckJob")
                .outcome(FAILED)
                .errorSummary("java.lang.IllegalStateException")
                .build());
  }

  @Test
  void aCaughtErrorLongerThanTheSummaryIsCutToTheSummaryLength() throws Throwable {
    var error = new IllegalStateException("x".repeat(5000));

    recorder.recordScheduled(
        "LimitCheckJob",
        () -> {
          catchAndLog(error);
          return null;
        });

    then(jobRunLog)
        .should()
        .save(
            run("LimitCheckJob")
                .outcome(FAILED)
                .errorSummary(error.toString().substring(0, 2000))
                .build());
  }

  private static void catchAndLog(RuntimeException error) {
    try {
      throw error;
    } catch (RuntimeException e) {
      JOB_LOG.error("Ownership limit check failed: month={}", YearMonth.of(2026, 11), e);
    }
  }

  @Test
  void aScheduledJobThatReturnsIsRecordedAsSucceeded() throws Throwable {
    var result = recorder.recordScheduled("KidCalculationJob", () -> "done");

    assertThat(result).isEqualTo("done");
    then(jobRunLog).should().save(run("KidCalculationJob").outcome(SUCCEEDED).build());
  }

  @Test
  void aScheduledJobThatThrowsIsRecordedAsFailedAndItsErrorStillPropagates() {
    var error = new IllegalStateException("no NAV for the day");

    assertThatThrownBy(
            () ->
                recorder.recordScheduled(
                    "OfficialNavJob",
                    () -> {
                      throw error;
                    }))
        .isSameAs(error);
    then(jobRunLog)
        .should()
        .save(run("OfficialNavJob").outcome(FAILED).errorSummary(error.toString()).build());
  }

  @Test
  void aManuallyTriggeredRunIsRecordedWithItsTriggerId() {
    recorder.recordTriggered("LimitCheckJob", 42L, () -> {});

    then(jobRunLog)
        .should()
        .save(
            run("LimitCheckJob")
                .triggerSource(MANUAL)
                .jobTriggerId(42L)
                .outcome(SUCCEEDED)
                .build());
  }

  @Test
  void aManuallyTriggeredRunThatThrowsIsRecordedAsFailedAndItsErrorStillPropagates() {
    var error = new IllegalArgumentException();

    assertThatThrownBy(
            () ->
                recorder.recordTriggered(
                    "LimitCheckJob",
                    42L,
                    () -> {
                      throw error;
                    }))
        .isSameAs(error);
    then(jobRunLog)
        .should()
        .save(
            run("LimitCheckJob")
                .triggerSource(MANUAL)
                .jobTriggerId(42L)
                .outcome(FAILED)
                .errorSummary(error.toString())
                .build());
  }

  @Test
  void aJobThatFoundItsLockBusyDidNotRunAndIsNotRecorded() {
    var busy = new JobBusyException("ReportImportJob is running");

    assertThatThrownBy(
            () ->
                recorder.recordTriggered(
                    "ReportImportJob",
                    7L,
                    () -> {
                      throw busy;
                    }))
        .isSameAs(busy);
    then(jobRunLog).shouldHaveNoInteractions();
  }

  @Test
  void anErrorLongerThanTheSummaryIsCutToTheSummaryLength() {
    var error = new IllegalStateException("x".repeat(5000));

    assertThatThrownBy(
            () ->
                recorder.recordScheduled(
                    "OfficialNavJob",
                    () -> {
                      throw error;
                    }))
        .isSameAs(error);
    then(jobRunLog)
        .should()
        .save(
            run("OfficialNavJob")
                .outcome(FAILED)
                .errorSummary(error.toString().substring(0, 2000))
                .build());
  }

  @Test
  void aRunThatLostItsLockPartwayIsRecordedAsFailedAndItsErrorStillPropagates() {
    var lost = new JobLockLostException("SebPendingTransactionReconciliationJob lost its lock");

    assertThatThrownBy(
            () ->
                recorder.recordScheduled(
                    "SebPendingTransactionReconciliationJob",
                    () -> {
                      throw lost;
                    }))
        .isSameAs(lost);
    then(jobRunLog)
        .should()
        .save(
            run("SebPendingTransactionReconciliationJob")
                .outcome(FAILED)
                .errorSummary(lost.toString())
                .build());
  }

  @Test
  void anErrorWhileRecordingAReturnedRunIsNotRecordedAsTheJobsFailure() {
    var recordingError = new StackOverflowError();
    willThrow(recordingError).given(jobRunLog).save(any());

    assertThatThrownBy(() -> recorder.recordScheduled("KidCalculationJob", () -> "done"))
        .isSameAs(recordingError);
    then(jobRunLog).should(times(1)).save(any());
    then(jobRunLog).should().save(run("KidCalculationJob").outcome(SUCCEEDED).build());
  }

  @Test
  void aJobStillSucceedsWhenItsRunCannotBeRecorded() throws Throwable {
    willThrow(new IllegalStateException("database down")).given(jobRunLog).save(any());

    var result = recorder.recordScheduled("KidCalculationJob", () -> "done");

    assertThat(result).isEqualTo("done");
  }

  @Test
  void aJobsOwnErrorPropagatesWhenItsRunCannotBeRecorded() {
    willThrow(new IllegalStateException("database down")).given(jobRunLog).save(any());
    var error = new IllegalArgumentException();

    assertThatThrownBy(
            () ->
                recorder.recordScheduled(
                    "OfficialNavJob",
                    () -> {
                      throw error;
                    }))
        .isSameAs(error);
  }

  private static JobRun.JobRunBuilder run(String jobName) {
    return JobRun.builder().jobName(jobName).triggerSource(SCHEDULE).startedAt(NOW).finishedAt(NOW);
  }
}
