package ee.tuleva.onboarding.aml.sanctions;

import java.util.function.BooleanSupplier;
import org.jspecify.annotations.Nullable;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ArrayNode;

public record MatchResponse(
    ArrayNode results, JsonNode query, @Nullable AmlServiceVerdict amlServiceVerdict) {

  public MatchResponse(final ArrayNode results, final JsonNode query) {
    this(results, query, null);
  }

  public boolean sanctionHitOrElse(final BooleanSupplier localHit) {
    return amlServiceVerdict == null ? localHit.getAsBoolean() : amlServiceVerdict.sanctionHit();
  }

  public boolean pepHitOrElse(final BooleanSupplier localHit) {
    return amlServiceVerdict == null ? localHit.getAsBoolean() : amlServiceVerdict.pepHit();
  }
}
