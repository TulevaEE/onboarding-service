package ee.tuleva.onboarding.investment.transaction;

import static java.math.RoundingMode.HALF_UP;

import java.math.BigDecimal;
import java.util.Map;
import org.jspecify.annotations.NullMarked;

@NullMarked
public record ModelDistance(BigDecimal before, BigDecimal after) {

  boolean grows() {
    return after.compareTo(before) > 0;
  }

  String describe() {
    return percentagePoints(before) + " → " + percentagePoints(after) + " pp";
  }

  Map<String, Object> payload() {
    return Map.of(
        "beforePercentagePoints", percentagePoints(before),
        "afterPercentagePoints", percentagePoints(after));
  }

  private static String percentagePoints(BigDecimal share) {
    return share.movePointRight(2).setScale(2, HALF_UP).toPlainString();
  }
}
