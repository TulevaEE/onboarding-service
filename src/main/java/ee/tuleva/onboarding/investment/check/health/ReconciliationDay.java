package ee.tuleva.onboarding.investment.check.health;

import static java.math.RoundingMode.HALF_UP;

import ee.tuleva.onboarding.investment.position.FundPosition;
import ee.tuleva.onboarding.tulevafund.TulevaFund;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

record ReconciliationDay(
    TulevaFund fund,
    LocalDate navDate,
    LocalDate precedingNavDay,
    List<FundPosition> positions,
    List<FundPosition> previousPositions,
    BigDecimal thresholdShareOfNetAssets) {

  private static final int PERCENT_SCALE = 3;

  boolean exceedsThreshold(BigDecimal leftover) {
    return leftover.abs().compareTo(thresholdShareOfNetAssets.multiply(netAssets())) > 0;
  }

  String shareOfNetAssets(BigDecimal leftover) {
    return leftover
        .abs()
        .movePointRight(2)
        .divide(netAssets(), PERCENT_SCALE, HALF_UP)
        .toPlainString();
  }

  static String nextStep(
      LocalDate precedingNavDay, int entriesStillUnclassified, String stepWithSeb) {
    if (entriesStillUnclassified == 0) {
      return Character.toUpperCase(stepWithSeb.charAt(0)) + stepWithSeb.substring(1);
    }
    return ("Bank entries of the fund booked after %s still unclassified: %d. Classify them"
            + " first; if they don't explain the difference, %s")
        .formatted(precedingNavDay, entriesStillUnclassified, stepWithSeb);
  }

  private BigDecimal netAssets() {
    return PositionTotals.aum(positions);
  }

  static String euros(BigDecimal amount) {
    return amount.setScale(2, HALF_UP).toPlainString();
  }
}
