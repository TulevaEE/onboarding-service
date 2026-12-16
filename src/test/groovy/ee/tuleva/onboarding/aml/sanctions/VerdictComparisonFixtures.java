package ee.tuleva.onboarding.aml.sanctions;

import static java.util.stream.Collectors.toMap;

import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.Meter;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.util.Map;
import java.util.stream.Stream;

public class VerdictComparisonFixtures {

  public static MatchResponse withVerdict(MatchResponse response, AmlServiceVerdict verdict) {
    return new MatchResponse(response.results(), response.query(), verdict);
  }

  public static Map<String, Double> verdictComparisons(MeterRegistry meterRegistry) {
    return Stream.of("match", "mismatch")
        .flatMap(
            outcome ->
                meterRegistry.find("aml.screening.verdict." + outcome).counters().stream()
                    .map(counter -> Map.entry(key(outcome, counter), counter.count())))
        .collect(toMap(Map.Entry::getKey, Map.Entry::getValue));
  }

  public static MeterRegistry failingMeterRegistry() {
    return new SimpleMeterRegistry() {
      @Override
      protected Counter newCounter(Meter.Id id) {
        throw new IllegalStateException("Meter registry failed: name=" + id.getName());
      }
    };
  }

  private static String key(String outcome, Counter counter) {
    return outcome
        + ":"
        + counter.getId().getTag("subject")
        + ":"
        + counter.getId().getTag("check");
  }
}
