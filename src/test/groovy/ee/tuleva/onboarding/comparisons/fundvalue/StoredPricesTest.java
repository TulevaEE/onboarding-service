package ee.tuleva.onboarding.comparisons.fundvalue;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import org.junit.jupiter.api.Test;

class StoredPricesTest {

  private static final String KEY = "IE00BFG1TM61.EUFUND";
  private static final LocalDate PRICE_DATE = LocalDate.of(2026, 3, 3);
  private static final Instant PRICE_CUTOFF = Instant.parse("2026-03-04T13:20:10Z");

  private final FundValue dayBefore =
      new FundValue(
          KEY,
          PRICE_DATE.minusDays(1),
          new BigDecimal("12.300"),
          "EODHD",
          Instant.parse("2026-03-02T21:00:00Z"));
  private final FundValue priceDay =
      new FundValue(
          KEY,
          PRICE_DATE,
          new BigDecimal("12.345"),
          "EODHD",
          Instant.parse("2026-03-03T21:00:00Z"));

  @Test
  void theLatestPriceIsTheNewestOneDatedOnOrBeforeThePriceDate() {
    var dayAfter =
        new FundValue(
            KEY,
            PRICE_DATE.plusDays(1),
            new BigDecimal("12.400"),
            "EODHD",
            Instant.parse("2026-03-04T09:00:00Z"));
    var prices = new StoredPrices(PRICE_DATE, List.of(dayBefore, dayAfter, priceDay));

    assertThat(prices.latestValue(KEY, PRICE_DATE, PRICE_CUTOFF)).hasValue(priceDay);
  }

  @Test
  void aPriceStoredAfterThePriceCutoffIsLeftOut() {
    var storedLate =
        new FundValue(
            KEY, PRICE_DATE, new BigDecimal("12.345"), "EODHD", PRICE_CUTOFF.plusSeconds(1));
    var prices = new StoredPrices(PRICE_DATE, List.of(dayBefore, storedLate));

    assertThat(prices.latestValue(KEY, PRICE_DATE, PRICE_CUTOFF)).hasValue(dayBefore);
  }

  @Test
  void aPriceStoredExactlyAtThePriceCutoffIsKept() {
    var storedAtCutoff =
        new FundValue(KEY, PRICE_DATE, new BigDecimal("12.345"), "EODHD", PRICE_CUTOFF);
    var prices = new StoredPrices(PRICE_DATE, List.of(storedAtCutoff));

    assertThat(prices.latestValue(KEY, PRICE_DATE, PRICE_CUTOFF)).hasValue(storedAtCutoff);
  }

  @Test
  void anotherKeysPriceIsNotThisKeysPrice() {
    var prices = new StoredPrices(PRICE_DATE, List.of(priceDay));

    assertThat(prices.latestValue("IE00BFG1TM61.BLACKROCK", PRICE_DATE, PRICE_CUTOFF)).isEmpty();
  }

  @Test
  void aPriceDateBeforeTheEarliestCapturedPriceDateCannotBeAnswered() {
    var prices = new StoredPrices(PRICE_DATE, List.of(dayBefore, priceDay));

    assertThatThrownBy(() -> prices.latestValue(KEY, PRICE_DATE.minusDays(1), PRICE_CUTOFF))
        .isInstanceOf(IllegalStateException.class);
  }

  @Test
  void describesItselfByItsWindowAndSizeRatherThanByEveryPrice() {
    var prices = new StoredPrices(PRICE_DATE, List.of(dayBefore, priceDay));

    assertThat(prices).hasToString("StoredPrices[earliestPriceDate=2026-03-03, prices=2]");
  }
}
