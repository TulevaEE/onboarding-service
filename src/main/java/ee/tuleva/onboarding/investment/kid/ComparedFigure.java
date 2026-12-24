package ee.tuleva.onboarding.investment.kid;

import static ee.tuleva.onboarding.investment.kid.FigureWeight.ART_15_2_C_MODERATE_RETURN_AT_THE_HOLDING_PERIOD;
import static ee.tuleva.onboarding.investment.kid.FigureWeight.COST_DIFFERING_AT_PRINTED_PRECISION;

import java.math.BigDecimal;
import org.jspecify.annotations.Nullable;

record ComparedFigure(
    String label,
    FigureUnit unit,
    FigureWeight weight,
    BigDecimal printed,
    @Nullable BigDecimal calculated) {

  private static final BigDecimal ART_15_2_C_MODERATE_RETURN_MOVES_BY_MORE_THAN_FIVE_POINTS =
      new BigDecimal("0.05");
  private static final int FRACTION_TO_PERCENTAGE_POINTS = 2;

  boolean needsReview() {
    var monthsFigure = calculated;
    if (monthsFigure == null) {
      return true;
    }
    return switch (weight) {
      case ART_15_2_C_MODERATE_RETURN_AT_THE_HOLDING_PERIOD ->
          monthsFigure
                  .subtract(printed)
                  .abs()
                  .compareTo(ART_15_2_C_MODERATE_RETURN_MOVES_BY_MORE_THAN_FIVE_POINTS)
              > 0;
      case COST_DIFFERING_AT_PRINTED_PRECISION -> changed();
      case INFORMATION -> false;
    };
  }

  boolean changed() {
    var monthsFigure = calculated;
    return monthsFigure == null || monthsFigure.compareTo(printed) != 0;
  }

  boolean isTheModerateReturnAtTheHoldingPeriod() {
    return weight == ART_15_2_C_MODERATE_RETURN_AT_THE_HOLDING_PERIOD;
  }

  boolean isACostFigure() {
    return weight == COST_DIFFERING_AT_PRINTED_PRECISION;
  }

  String describe() {
    var monthsFigure = calculated;
    if (monthsFigure == null) {
      return "%s %s → kuu arvutuses puudub".formatted(label, unit.format(printed));
    }
    var shown = "%s %s → %s".formatted(label, unit.format(printed), unit.format(monthsFigure));
    return isTheModerateReturnAtTheHoldingPeriod()
        ? shown + " (muutus %s pp)".formatted(percentagePoints(monthsFigure.subtract(printed)))
        : shown;
  }

  private static String percentagePoints(BigDecimal change) {
    var shown =
        change.movePointRight(FRACTION_TO_PERCENTAGE_POINTS).toPlainString().replace('.', ',');
    return change.signum() > 0 ? "+" + shown : shown;
  }
}
