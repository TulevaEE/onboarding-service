package ee.tuleva.onboarding.comparisons.fundvalue;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.mock;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;

class LondonFixingRatesTest {

  private static final LocalDate CHRISTMAS_DAY = LocalDate.of(2026, 12, 25);
  private static final LocalDate MONDAY_AFTER_CHRISTMAS = LocalDate.of(2026, 12, 28);

  private final FundValueProvider fundValueProvider = mock(FundValueProvider.class);
  private final LondonFixingRates londonFixingRates = new LondonFixingRates(fundValueProvider);

  @Test
  void readsTheFourPmLondonEurUsdRateOfTheDay() {
    var day = LocalDate.of(2026, 11, 6);
    given(fundValueProvider.getLatestValue("EURUSD.LONDON_1600", day))
        .willReturn(Optional.of(fixing(day, "1.11459")));

    assertThat(londonFixingRates.usdPerEurOn(day)).contains(new BigDecimal("1.11459"));
  }

  @Test
  void aDayWithoutAFixingTakesTheLatestOneOfTheFourDaysBeforeOnceALaterFixingIsStored() {
    given(fundValueProvider.getLatestValue("EURUSD.LONDON_1600", CHRISTMAS_DAY))
        .willReturn(Optional.of(fixing(CHRISTMAS_DAY.minusDays(1), "1.17200")));
    given(
            fundValueProvider.findValuesBetweenDates(
                "EURUSD.LONDON_1600", CHRISTMAS_DAY.plusDays(1), CHRISTMAS_DAY.plusDays(4)))
        .willReturn(List.of(fixing(MONDAY_AFTER_CHRISTMAS, "1.17400")));

    assertThat(londonFixingRates.usdPerEurOn(CHRISTMAS_DAY)).contains(new BigDecimal("1.17200"));
  }

  @Test
  void aDayWhoseFixingIsNotStoredHasNoRateWhileNoLaterFixingIsStored() {
    var day = LocalDate.of(2026, 12, 2);
    given(fundValueProvider.getLatestValue("EURUSD.LONDON_1600", day))
        .willReturn(Optional.of(fixing(day.minusDays(1), "1.16100")));
    given(
            fundValueProvider.findValuesBetweenDates(
                "EURUSD.LONDON_1600", day.plusDays(1), day.plusDays(4)))
        .willReturn(List.of());

    assertThat(londonFixingRates.usdPerEurOn(day)).isEmpty();
  }

  @Test
  void aFixingOlderThanFourDaysIsNotUsedEvenOnceALaterFixingIsStored() {
    given(fundValueProvider.getLatestValue("EURUSD.LONDON_1600", CHRISTMAS_DAY))
        .willReturn(Optional.of(fixing(CHRISTMAS_DAY.minusDays(5), "1.17000")));
    given(
            fundValueProvider.findValuesBetweenDates(
                "EURUSD.LONDON_1600", CHRISTMAS_DAY.plusDays(1), CHRISTMAS_DAY.plusDays(4)))
        .willReturn(List.of(fixing(MONDAY_AFTER_CHRISTMAS, "1.17400")));

    assertThat(londonFixingRates.usdPerEurOn(CHRISTMAS_DAY)).isEmpty();
  }

  @Test
  void noStoredFixingMeansNoRate() {
    given(fundValueProvider.getLatestValue("EURUSD.LONDON_1600", CHRISTMAS_DAY))
        .willReturn(Optional.empty());

    assertThat(londonFixingRates.usdPerEurOn(CHRISTMAS_DAY)).isEmpty();
  }

  private static FundValue fixing(LocalDate day, String rate) {
    return new FundValue(
        "EURUSD.LONDON_1600",
        day,
        new BigDecimal(rate),
        "EODHD",
        Instant.parse("2026-12-28T10:00:00Z"));
  }
}
