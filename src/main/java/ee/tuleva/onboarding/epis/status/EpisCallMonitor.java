package ee.tuleva.onboarding.epis.status;

import static ee.tuleva.onboarding.epis.status.EpisCallOutcome.FAILED;
import static ee.tuleva.onboarding.epis.status.EpisStatus.DEGRADED;
import static ee.tuleva.onboarding.epis.status.EpisStatus.HEALTHY;
import static java.time.Instant.MIN;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
public class EpisCallMonitor {

  private static final Duration JUDGED_WINDOW = Duration.ofMinutes(5);
  private static final int FEWEST_CALLS_TO_START_DEGRADED = 10;
  private static final int MOST_CALLS_JUDGED = 1000;
  private static final Duration SLOW_MEDIAN_CALL = Duration.ofSeconds(10);
  private static final double FAILING_SHARE_OF_CALLS = 0.2;
  private static final Duration DEGRADED_AFTER_LAST_STRUGGLING_CALL = Duration.ofMinutes(5);

  private final Clock clock;
  private final Deque<EpisCall> calls = new ArrayDeque<>();
  private Instant degradedUntil = MIN;

  public synchronized void record(Duration duration, EpisCallOutcome outcome) {
    Instant now = clock.instant();
    calls.addLast(new EpisCall(now, duration, outcome));
    forgetCallsBefore(now.minus(JUDGED_WINDOW));
    if (isStruggling(now)) {
      degradedUntil = now.plus(DEGRADED_AFTER_LAST_STRUGGLING_CALL);
    }
  }

  public synchronized EpisStatus status() {
    return isDegradedAt(clock.instant()) ? DEGRADED : HEALTHY;
  }

  private boolean isDegradedAt(Instant moment) {
    return moment.isBefore(degradedUntil);
  }

  private void forgetCallsBefore(Instant cutoff) {
    while (!calls.isEmpty() && calls.getFirst().at().isBefore(cutoff)) {
      calls.removeFirst();
    }
    while (calls.size() > MOST_CALLS_JUDGED) {
      calls.removeFirst();
    }
  }

  private boolean isStruggling(Instant now) {
    return calls.size() >= fewestCallsToJudge(now) && (isSlow() || isFailing());
  }

  private int fewestCallsToJudge(Instant now) {
    return isDegradedAt(now) ? 1 : FEWEST_CALLS_TO_START_DEGRADED;
  }

  private boolean isSlow() {
    return medianDuration().compareTo(SLOW_MEDIAN_CALL) > 0;
  }

  private Duration medianDuration() {
    List<Duration> durations = calls.stream().map(EpisCall::duration).sorted().toList();
    int middle = durations.size() / 2;
    if (durations.size() % 2 == 1) {
      return durations.get(middle);
    }
    return durations.get(middle - 1).plus(durations.get(middle)).dividedBy(2);
  }

  private boolean isFailing() {
    long failed = calls.stream().filter(call -> call.outcome() == FAILED).count();
    return failed >= FAILING_SHARE_OF_CALLS * calls.size();
  }

  private record EpisCall(Instant at, Duration duration, EpisCallOutcome outcome) {}
}
