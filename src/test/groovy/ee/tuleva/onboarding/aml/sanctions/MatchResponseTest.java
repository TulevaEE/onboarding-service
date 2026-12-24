package ee.tuleva.onboarding.aml.sanctions;

import static ee.tuleva.onboarding.aml.sanctions.ScreeningHit.POLITICALLY_EXPOSED;
import static ee.tuleva.onboarding.aml.sanctions.ScreeningHit.SANCTIONED;
import static org.assertj.core.api.Assertions.assertThat;

import java.util.EnumSet;
import java.util.Set;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.node.JsonNodeFactory;

class MatchResponseTest {

  @Test
  void keepsTheHitsItWasGivenWhateverHappensToTheirSetLater() {
    Set<ScreeningHit> hits = EnumSet.of(SANCTIONED);
    var response =
        new MatchResponse(
            JsonNodeFactory.instance.arrayNode(), JsonNodeFactory.instance.objectNode(), hits);

    hits.add(POLITICALLY_EXPOSED);

    assertThat(response.hits()).containsExactly(SANCTIONED);
    assertThat(response.sanctionHit()).isTrue();
    assertThat(response.pepHit()).isFalse();
  }
}
