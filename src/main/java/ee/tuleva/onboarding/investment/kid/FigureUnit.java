package ee.tuleva.onboarding.investment.kid;

import java.math.BigDecimal;

enum FigureUnit {
  EUR,
  PERCENT;

  private static final int FRACTION_TO_PERCENT = 2;

  String format(BigDecimal value) {
    return switch (this) {
      case EUR -> value.toPlainString() + " €";
      case PERCENT ->
          value.movePointRight(FRACTION_TO_PERCENT).toPlainString().replace('.', ',') + "%";
    };
  }
}
