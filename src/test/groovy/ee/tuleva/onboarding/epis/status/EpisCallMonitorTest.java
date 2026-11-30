package ee.tuleva.onboarding.epis.status;

import static ee.tuleva.onboarding.epis.status.EpisCallOutcome.FAILED;
import static ee.tuleva.onboarding.epis.status.EpisCallOutcome.SUCCEEDED;
import static ee.tuleva.onboarding.epis.status.EpisStatus.DEGRADED;
import static ee.tuleva.onboarding.epis.status.EpisStatus.HEALTHY;
import static java.time.temporal.ChronoUnit.MINUTES;
import static java.time.temporal.ChronoUnit.SECONDS;
import static org.assertj.core.api.Assertions.assertThat;

import ee.tuleva.onboarding.time.MutableClock;
import java.time.Duration;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;

class EpisCallMonitorTest {

  private static final Duration FAST = Duration.ofSeconds(2);
  private static final Duration SLOW = Duration.ofSeconds(11);

  private final MutableClock clock = new MutableClock();
  private final EpisCallMonitor monitor = new EpisCallMonitor(clock);

  @Test
  void healthyWhenNoCallsWereMade() {
    assertThat(monitor.status()).isEqualTo(HEALTHY);
  }

  @Test
  void healthyWhenCallsAreFast() {
    record(10, FAST, SUCCEEDED);

    assertThat(monitor.status()).isEqualTo(HEALTHY);
  }

  @Test
  void degradedWhenTheMedianCallTakesOverTenSeconds() {
    record(4, FAST, SUCCEEDED);
    record(6, SLOW, SUCCEEDED);

    assertThat(monitor.status()).isEqualTo(DEGRADED);
  }

  @Test
  void healthyWhenTheMiddleOfTheCallsAveragesUnderTenSeconds() {
    record(5, FAST, SUCCEEDED);
    record(5, SLOW, SUCCEEDED);

    assertThat(monitor.status()).isEqualTo(HEALTHY);
  }

  @Test
  void degradedWhenAFifthOfCallsFail() {
    record(8, FAST, SUCCEEDED);
    record(2, FAST, FAILED);

    assertThat(monitor.status()).isEqualTo(DEGRADED);
  }

  @Test
  void healthyWhenOneInTenCallsFails() {
    record(9, FAST, SUCCEEDED);
    record(1, FAST, FAILED);

    assertThat(monitor.status()).isEqualTo(HEALTHY);
  }

  @Test
  void healthyWhenFewerThanTenCallsWereMade() {
    record(9, SLOW, FAILED);

    assertThat(monitor.status()).isEqualTo(HEALTHY);
  }

  @Test
  void judgesOnlyTheLastFiveMinutesOfCalls() {
    record(5, SLOW, FAILED);
    clock.tick(6, MINUTES);
    record(5, SLOW, FAILED);

    assertThat(monitor.status()).isEqualTo(HEALTHY);
  }

  @Test
  void staysDegradedForFiveMinutesAfterTheLastStrugglingCall() {
    record(10, SLOW, SUCCEEDED);
    clock.tick(4, MINUTES);
    record(1, FAST, SUCCEEDED);
    clock.tick(2, MINUTES);
    record(10, FAST, SUCCEEDED);

    clock.tick(3, MINUTES);
    clock.tick(-1, SECONDS);

    assertThat(monitor.status()).isEqualTo(DEGRADED);
  }

  @Test
  void healthyFiveMinutesAfterTheLastStrugglingCall() {
    record(10, SLOW, SUCCEEDED);
    clock.tick(4, MINUTES);
    record(1, FAST, SUCCEEDED);
    clock.tick(2, MINUTES);
    record(10, FAST, SUCCEEDED);

    clock.tick(3, MINUTES);
    clock.tick(1, SECONDS);

    assertThat(monitor.status()).isEqualTo(HEALTHY);
  }

  @Test
  void staysDegradedWhileTheFewCallsThatArriveStillFail() {
    record(10, SLOW, FAILED);
    IntStream.range(0, 7)
        .forEach(
            minute -> {
              clock.tick(1, MINUTES);
              record(1, FAST, FAILED);
            });

    clock.tick(4, MINUTES);

    assertThat(monitor.status()).isEqualTo(DEGRADED);
  }

  @Test
  void judgesOnlyTheLatestThousandCalls() {
    record(1000, FAST, SUCCEEDED);
    record(210, FAST, FAILED);

    assertThat(monitor.status()).isEqualTo(DEGRADED);
  }

  private void record(int calls, Duration duration, EpisCallOutcome outcome) {
    IntStream.range(0, calls).forEach(call -> monitor.record(duration, outcome));
  }
}
