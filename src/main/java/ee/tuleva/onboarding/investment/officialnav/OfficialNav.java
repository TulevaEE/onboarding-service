package ee.tuleva.onboarding.investment.officialnav;

import static java.math.RoundingMode.HALF_UP;

import ee.tuleva.onboarding.instrument.OfficialNavFeed;
import ee.tuleva.onboarding.instrument.OfficialNavSource;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Optional;
import java.util.function.Function;

public record OfficialNav(
    String isin,
    LocalDate navDate,
    BigDecimal nav,
    String currency,
    OfficialNavSource source,
    Instant fetchedAt) {

  static final String EUR = "EUR";
  static final String USD = "USD";
  private static final int STORED_NAV_SCALE = 8;

  static OfficialNav publishedBy(
      OfficialNavFeed feed, LocalDate navDate, BigDecimal nav, Instant fetchedAt) {
    return new OfficialNav(
        feed.isin(),
        navDate,
        nav.setScale(STORED_NAV_SCALE, HALF_UP),
        feed.currency(),
        feed.source(),
        fetchedAt);
  }

  Optional<OfficialNav> inEur(Function<LocalDate, Optional<BigDecimal>> usdPerEurOn) {
    return switch (currency) {
      case EUR -> Optional.of(this);
      case USD ->
          usdPerEurOn
              .apply(navDate)
              .map(
                  usdPerEur ->
                      new OfficialNav(
                          isin,
                          navDate,
                          nav.divide(usdPerEur, STORED_NAV_SCALE, HALF_UP),
                          EUR,
                          source,
                          fetchedAt));
      default -> Optional.empty();
    };
  }
}
