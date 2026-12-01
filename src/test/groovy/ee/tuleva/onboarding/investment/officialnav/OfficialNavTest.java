package ee.tuleva.onboarding.investment.officialnav;

import static ee.tuleva.onboarding.instrument.OfficialNavSource.BNP_PARIBAS;
import static ee.tuleva.onboarding.instrument.OfficialNavSource.VANGUARD;
import static org.assertj.core.api.Assertions.assertThat;

import ee.tuleva.onboarding.instrument.OfficialNavFeed;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.Test;

class OfficialNavTest {

  private static final Instant FETCHED_AT = Instant.parse("2026-11-30T18:00:00Z");
  private static final LocalDate NAV_DATE = LocalDate.of(2026, 11, 6);

  @Test
  void anIssuerNavIsStoredAtEightDecimalsInTheCurrencyTheFeedPublishesIn() {
    var feed = new OfficialNavFeed("IE000O58J820", VANGUARD, "E040", "USD");

    var nav = OfficialNav.publishedBy(feed, NAV_DATE, new BigDecimal("8.6963"), FETCHED_AT);

    assertThat(nav)
        .isEqualTo(
            new OfficialNav(
                "IE000O58J820",
                NAV_DATE,
                new BigDecimal("8.69630000"),
                "USD",
                VANGUARD,
                FETCHED_AT));
  }

  @Test
  void aEuroNavIsAlreadyInEuro() {
    var nav = nav("LU1291099718", "20.66620000", "EUR");

    assertThat(nav.inEur(date -> Optional.empty())).contains(nav);
  }

  @Test
  void aDollarNavIsDividedByTheLondonEurUsdRateOfItsOwnNavDate() {
    var nav = nav("IE000O58J820", "8.69630000", "USD");
    var londonRates = Map.of(NAV_DATE, new BigDecimal("1.11459"));

    assertThat(nav.inEur(date -> Optional.ofNullable(londonRates.get(date))))
        .contains(
            new OfficialNav(
                "IE000O58J820",
                NAV_DATE,
                new BigDecimal("7.80224118"),
                "EUR",
                VANGUARD,
                FETCHED_AT));
  }

  @Test
  void aDollarNavHasNoEuroValueWhileItsNavDateHasNoLondonRate() {
    var nav = nav("IE000O58J820", "8.69630000", "USD");
    var londonRates = Map.of(NAV_DATE.minusDays(1), new BigDecimal("1.11000"));

    assertThat(nav.inEur(date -> Optional.ofNullable(londonRates.get(date)))).isEmpty();
  }

  @Test
  void aNavInACurrencyWithoutALondonRateHasNoEuroValue() {
    var nav = nav("LU0476289540", "40.00000000", "CAD");

    assertThat(nav.inEur(date -> Optional.of(new BigDecimal("1.11459")))).isEmpty();
  }

  private static OfficialNav nav(String isin, String value, String currency) {
    return new OfficialNav(
        isin,
        NAV_DATE,
        new BigDecimal(value),
        currency,
        "EUR".equals(currency) ? BNP_PARIBAS : VANGUARD,
        FETCHED_AT);
  }
}
