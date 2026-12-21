package ee.tuleva.onboarding.aml.sanctions;

import static ee.tuleva.onboarding.aml.sanctions.ScreeningHit.POLITICALLY_EXPOSED;
import static ee.tuleva.onboarding.aml.sanctions.ScreeningHit.SANCTIONED;

import java.util.Set;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ArrayNode;

public record MatchResponse(ArrayNode results, JsonNode query, Set<ScreeningHit> hits) {

  public MatchResponse {
    hits = Set.copyOf(hits);
  }

  public boolean sanctionHit() {
    return hits.contains(SANCTIONED);
  }

  public boolean pepHit() {
    return hits.contains(POLITICALLY_EXPOSED);
  }
}
