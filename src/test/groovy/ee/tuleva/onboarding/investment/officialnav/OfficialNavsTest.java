package ee.tuleva.onboarding.investment.officialnav;

import static ee.tuleva.onboarding.instrument.OfficialNavSource.VANGUARD;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.mock;

import ee.tuleva.onboarding.comparisons.fundvalue.LondonFixingRates;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Optional;
import org.junit.jupiter.api.Test;

class OfficialNavsTest {

  private static final Instant FETCHED_AT = Instant.parse("2026-11-30T18:00:00Z");
  private static final LocalDate MONTH_END = LocalDate.of(2026, 11, 30);
  private static final LocalDate LAST_NAV_DATE = LocalDate.of(2026, 11, 27);

  private final OfficialNavRepository repository = mock(OfficialNavRepository.class);
  private final LondonFixingRates londonFixingRates = mock(LondonFixingRates.class);
  private final OfficialNavs officialNavs = new OfficialNavs(repository, londonFixingRates);

  @Test
  void theLatestDollarNavOnOrBeforeTheDayIsConvertedAtTheLondonRateOfItsOwnNavDate() {
    given(repository.findLatestOnOrBefore("IE000O58J820", MONTH_END))
        .willReturn(
            Optional.of(
                new OfficialNav(
                    "IE000O58J820",
                    LAST_NAV_DATE,
                    new BigDecimal("8.69630000"),
                    "USD",
                    VANGUARD,
                    FETCHED_AT)));
    given(londonFixingRates.usdPerEurOn(LAST_NAV_DATE))
        .willReturn(Optional.of(new BigDecimal("1.11459")));

    assertThat(officialNavs.latestInEurOnOrBefore("IE000O58J820", MONTH_END))
        .contains(
            new OfficialNav(
                "IE000O58J820",
                LAST_NAV_DATE,
                new BigDecimal("7.80224118"),
                "EUR",
                VANGUARD,
                FETCHED_AT));
  }

  @Test
  void theIssuerHasPublishedADateOnceItsNewestStoredNavIsForThatDateOrALaterOne() {
    given(repository.findLatestNavDate("IE000O58J820")).willReturn(Optional.of(LAST_NAV_DATE));

    assertThat(officialNavs.hasPublishedOnOrAfter("IE000O58J820", LAST_NAV_DATE.minusDays(1)))
        .isTrue();
    assertThat(officialNavs.hasPublishedOnOrAfter("IE000O58J820", LAST_NAV_DATE)).isTrue();
    assertThat(officialNavs.hasPublishedOnOrAfter("IE000O58J820", MONTH_END)).isFalse();
  }

  @Test
  void anInstrumentWithNoStoredNavHasPublishedNoDate() {
    given(repository.findLatestNavDate("IE000O58J820")).willReturn(Optional.empty());

    assertThat(officialNavs.hasPublishedOnOrAfter("IE000O58J820", MONTH_END)).isFalse();
  }

  @Test
  void anInstrumentWithNoStoredNavHasNoEuroNav() {
    given(repository.findLatestOnOrBefore("IE000O58J820", MONTH_END)).willReturn(Optional.empty());

    assertThat(officialNavs.latestInEurOnOrBefore("IE000O58J820", MONTH_END)).isEmpty();
  }
}
