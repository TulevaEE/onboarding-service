package ee.tuleva.onboarding.comparisons.fundvalue;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.mock;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Optional;
import org.junit.jupiter.api.Test;

class LondonFixingRatesTest {

  private static final LocalDate DAY = LocalDate.of(2026, 11, 6);

  private final FundValueProvider fundValueProvider = mock(FundValueProvider.class);
  private final LondonFixingRates londonFixingRates = new LondonFixingRates(fundValueProvider);

  @Test
  void readsTheFourPmLondonEurUsdRateStoredForThatExactDay() {
    given(fundValueProvider.getValueForDate("EURUSD.LONDON_1600", DAY))
        .willReturn(
            Optional.of(
                new FundValue(
                    "EURUSD.LONDON_1600",
                    DAY,
                    new BigDecimal("1.11459"),
                    "EODHD",
                    Instant.parse("2026-11-09T10:00:00Z"))));

    assertThat(londonFixingRates.usdPerEurOn(DAY)).contains(new BigDecimal("1.11459"));
  }

  @Test
  void aDayWithoutAStoredRateHasNoRate() {
    given(fundValueProvider.getValueForDate("EURUSD.LONDON_1600", DAY))
        .willReturn(Optional.empty());

    assertThat(londonFixingRates.usdPerEurOn(DAY)).isEmpty();
  }
}
