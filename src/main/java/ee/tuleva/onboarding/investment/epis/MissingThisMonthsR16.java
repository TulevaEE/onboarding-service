package ee.tuleva.onboarding.investment.epis;

import java.time.YearMonth;
import org.jspecify.annotations.Nullable;

public record MissingThisMonthsR16(YearMonth paymentMonth, @Nullable YearMonth newestLoaded) {

  public MissingThisMonthsR16(YearMonth paymentMonth) {
    this(paymentMonth, null);
  }
}
