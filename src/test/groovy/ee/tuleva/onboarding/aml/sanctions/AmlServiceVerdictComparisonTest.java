package ee.tuleva.onboarding.aml.sanctions;

import static ee.tuleva.onboarding.aml.sanctions.AmlServiceVerdictComparison.SubjectType.COMPANY;
import static ee.tuleva.onboarding.aml.sanctions.AmlServiceVerdictComparison.SubjectType.NAME;
import static ee.tuleva.onboarding.aml.sanctions.AmlServiceVerdictComparison.SubjectType.PERSON;
import static ee.tuleva.onboarding.aml.sanctions.VerdictComparisonFixtures.failingMeterRegistry;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;

import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.node.JsonNodeFactory;

class AmlServiceVerdictComparisonTest {

  private static final MatchResponse NO_HITS_BY_AML_SERVICE =
      new MatchResponse(
          JsonNodeFactory.instance.arrayNode(),
          JsonNodeFactory.instance.objectNode(),
          new AmlServiceVerdict(123L, false, false));

  @Test
  void countsAMalformedVerdictBySubjectType() {
    MeterRegistry meterRegistry = new SimpleMeterRegistry();

    new AmlServiceVerdictComparison(meterRegistry).countMalformed(COMPANY);

    assertThat(
            meterRegistry
                .get("aml.screening.verdict.malformed")
                .tag("subject", "COMPANY")
                .counter()
                .count())
        .isEqualTo(1.0);
  }

  @Test
  void neverFailsWhenTheMeterRegistryFails() {
    AmlServiceVerdictComparison comparison =
        new AmlServiceVerdictComparison(failingMeterRegistry());

    assertThatCode(
            () -> {
              comparison.compareSanction(PERSON, NO_HITS_BY_AML_SERVICE, true);
              comparison.comparePep(NAME, NO_HITS_BY_AML_SERVICE, false);
              comparison.countMalformed(COMPANY);
            })
        .doesNotThrowAnyException();
  }
}
