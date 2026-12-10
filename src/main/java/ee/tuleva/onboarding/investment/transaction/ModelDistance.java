package ee.tuleva.onboarding.investment.transaction;

import static java.math.RoundingMode.HALF_UP;

import java.math.BigDecimal;
import java.util.Map;
import java.util.Optional;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

@NullMarked
public record ModelDistance(BigDecimal before, BigDecimal after) {

  private static final String BEFORE = "beforePercentagePoints";
  private static final String AFTER = "afterPercentagePoints";

  boolean grows() {
    return after.compareTo(before) > 0;
  }

  String describe() {
    return percentagePoints(before) + " → " + percentagePoints(after) + " pp";
  }

  Map<String, Object> payload() {
    return Map.of(BEFORE, percentagePoints(before), AFTER, percentagePoints(after));
  }

  static Optional<ModelDistance> fromPayload(@Nullable Object payload) {
    if (!(payload instanceof Map<?, ?> map)
        || !(map.get(BEFORE) instanceof String before)
        || !(map.get(AFTER) instanceof String after)) {
      return Optional.empty();
    }
    return Optional.of(
        new ModelDistance(
            new BigDecimal(before).movePointLeft(2), new BigDecimal(after).movePointLeft(2)));
  }

  private static String percentagePoints(BigDecimal share) {
    return share.movePointRight(2).setScale(2, HALF_UP).toPlainString();
  }
}
