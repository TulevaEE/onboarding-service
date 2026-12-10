package ee.tuleva.onboarding.config.openinview;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;

import org.junit.jupiter.api.Test;

class OpenInViewRelianceRecorderTest {

  OpenInViewRelianceRecorder recorder = new OpenInViewRelianceRecorder();

  @Test
  void aFailingCheckDoesNotReachTheCallerAndIsCounted() {
    assertThatCode(
            () ->
                recorder.safely(
                    "flush",
                    () -> {
                      throw new IllegalStateException();
                    }))
        .doesNotThrowAnyException();

    assertThat(recorder.failedChecks()).containsExactly("flush");
  }

  @Test
  void aCheckFailingOnAMissingHibernateMethodDoesNotReachTheCaller() {
    assertThatCode(
            () ->
                recorder.safely(
                    "transaction begin",
                    () -> {
                      throw new NoSuchMethodError();
                    }))
        .doesNotThrowAnyException();

    assertThat(recorder.failedChecks()).containsExactly("transaction begin");
  }

  @Test
  void aCheckThatRunsRecordsNoFailure() {
    recorder.safely("flush", () -> {});

    assertThat(recorder.failedChecks()).isEmpty();
  }
}
