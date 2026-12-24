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

class EcbReferenceRatesTest {

  private static final LocalDate GOOD_FRIDAY = LocalDate.of(2027, 3, 26);
  private static final LocalDate TUESDAY_AFTER_EASTER = LocalDate.of(2027, 3, 30);

  private final FundValueProvider fundValueProvider = mock(FundValueProvider.class);
  private final EcbReferenceRates ecbReferenceRates = new EcbReferenceRates(fundValueProvider);

  @Test
  void readsTheEcbEuroReferenceRateOfTheDay() {
    var monthEnd = LocalDate.of(2026, 9, 30);
    given(fundValueProvider.getLatestValue("EURUSD.ECB", monthEnd))
        .willReturn(Optional.of(rate(monthEnd, "1.1355")));

    assertThat(ecbReferenceRates.usdPerEurOn(monthEnd)).contains(new BigDecimal("1.1355"));
  }

  @Test
  void aDayWithoutARateTakesTheLatestOneOfTheFourDaysBeforeOnceALaterRateIsStored() {
    given(fundValueProvider.getLatestValue("EURUSD.ECB", GOOD_FRIDAY))
        .willReturn(Optional.of(rate(GOOD_FRIDAY.minusDays(1), "1.0800")));
    given(
            fundValueProvider.findValuesBetweenDates(
                "EURUSD.ECB", GOOD_FRIDAY.plusDays(1), GOOD_FRIDAY.plusDays(4)))
        .willReturn(List.of(rate(TUESDAY_AFTER_EASTER, "1.0810")));

    assertThat(ecbReferenceRates.usdPerEurOn(GOOD_FRIDAY)).contains(new BigDecimal("1.0800"));
  }

  @Test
  void aDayWhoseRateIsNotStoredHasNoRateWhileNoLaterRateIsStored() {
    var day = LocalDate.of(2026, 12, 2);
    given(fundValueProvider.getLatestValue("EURUSD.ECB", day))
        .willReturn(Optional.of(rate(day.minusDays(1), "1.0890")));
    given(fundValueProvider.findValuesBetweenDates("EURUSD.ECB", day.plusDays(1), day.plusDays(4)))
        .willReturn(List.of());

    assertThat(ecbReferenceRates.usdPerEurOn(day)).isEmpty();
  }

  @Test
  void aRateOlderThanFourDaysIsNotUsed() {
    given(fundValueProvider.getLatestValue("EURUSD.ECB", GOOD_FRIDAY))
        .willReturn(Optional.of(rate(GOOD_FRIDAY.minusDays(5), "1.0790")));
    given(
            fundValueProvider.findValuesBetweenDates(
                "EURUSD.ECB", GOOD_FRIDAY.plusDays(1), GOOD_FRIDAY.plusDays(4)))
        .willReturn(List.of(rate(TUESDAY_AFTER_EASTER, "1.0810")));

    assertThat(ecbReferenceRates.usdPerEurOn(GOOD_FRIDAY)).isEmpty();
  }

  @Test
  void noStoredRateMeansNoRate() {
    given(fundValueProvider.getLatestValue("EURUSD.ECB", GOOD_FRIDAY)).willReturn(Optional.empty());

    assertThat(ecbReferenceRates.usdPerEurOn(GOOD_FRIDAY)).isEmpty();
  }

  private static FundValue rate(LocalDate day, String usdPerEur) {
    return new FundValue(
        "EURUSD.ECB", day, new BigDecimal(usdPerEur), "ECB", Instant.parse("2027-03-30T15:00:00Z"));
  }
}
