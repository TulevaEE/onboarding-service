package ee.tuleva.onboarding.investment.jobrun;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.Optional;
import org.jspecify.annotations.Nullable;

final class ErrorsLoggedDuringJobRuns {

  private static final ThreadLocal<@Nullable Deque<Run>> RUNNING_ON_THIS_THREAD =
      new ThreadLocal<>();

  private ErrorsLoggedDuringJobRuns() {}

  static Run start() {
    var runs = RUNNING_ON_THIS_THREAD.get();
    if (runs == null) {
      runs = new ArrayDeque<>();
      RUNNING_ON_THIS_THREAD.set(runs);
    }
    var run = new Run();
    runs.push(run);
    return run;
  }

  static void logged(String errorSummary) {
    var runs = RUNNING_ON_THIS_THREAD.get();
    if (runs != null) {
      runs.forEach(run -> run.logged(errorSummary));
    }
  }

  static final class Run {

    private @Nullable String firstError;

    private void logged(String errorSummary) {
      if (firstError == null) {
        firstError = errorSummary;
      }
    }

    Optional<String> end() {
      var runs = RUNNING_ON_THIS_THREAD.get();
      if (runs != null) {
        runs.remove(this);
        if (runs.isEmpty()) {
          RUNNING_ON_THIS_THREAD.remove();
        }
      }
      return Optional.ofNullable(firstError);
    }
  }
}
