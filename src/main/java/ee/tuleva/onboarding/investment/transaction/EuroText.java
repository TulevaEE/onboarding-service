package ee.tuleva.onboarding.investment.transaction;

import static java.math.RoundingMode.HALF_UP;

import java.math.BigDecimal;
import java.util.Locale;
import org.jspecify.annotations.NullMarked;

@NullMarked
final class EuroText {

  private EuroText() {}

  static String of(BigDecimal amount) {
    return String.format(Locale.ENGLISH, "EUR %,.2f", amount.setScale(2, HALF_UP));
  }
}
