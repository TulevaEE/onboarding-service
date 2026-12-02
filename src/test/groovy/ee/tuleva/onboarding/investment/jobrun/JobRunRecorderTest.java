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

import ee.tuleva.onboarding.investment.event.JobBusyException;
import java.time.Clock;
import java.time.Instant;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class JobRunRecorderTest {

  private static final Instant NOW = Instant.parse("2026-12-02T07:00:00Z");

  @Mock JobRunLog jobRunLog;

  JobRunRecorder recorder;

  @BeforeEach
  void setUp() {
    recorder = new JobRunRecorder(jobRunLog, Clock.fixed(NOW, UTC));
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
        .save(
            run("OfficialNavJob")
                .outcome(FAILED)
                .errorSummary("java.lang.IllegalStateException: no NAV for the day")
                .build());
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
                .errorSummary("java.lang.IllegalArgumentException")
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
