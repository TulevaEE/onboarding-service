package ee.tuleva.onboarding.investment.epis;

import static java.math.RoundingMode.HALF_UP;

import java.math.BigDecimal;
import java.text.DecimalFormat;
import java.text.DecimalFormatSymbols;
import java.util.Locale;

final class WholeEuros {

  private WholeEuros() {}

  static String format(BigDecimal amount) {
    DecimalFormatSymbols symbols = DecimalFormatSymbols.getInstance(Locale.ROOT);
    symbols.setGroupingSeparator(' ');
    DecimalFormat format = new DecimalFormat("#,##0", symbols);
    format.setRoundingMode(HALF_UP);
    return format.format(amount);
  }
}
