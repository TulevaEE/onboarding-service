package ee.tuleva.onboarding.investment.config;

import java.time.LocalDate;
import org.jspecify.annotations.Nullable;

public record InstrumentTradingException(
    String isin,
    LocalDate effectiveDate,
    @Nullable String orderVenue,
    @Nullable Boolean fastSell,
    long changeId) {

  boolean namesASetting() {
    return orderVenue != null || fastSell != null;
  }
}
