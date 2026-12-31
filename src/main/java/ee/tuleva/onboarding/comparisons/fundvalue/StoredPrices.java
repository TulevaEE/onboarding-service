package ee.tuleva.onboarding.comparisons.fundvalue;

import static java.util.Comparator.comparing;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;

public record StoredPrices(LocalDate earliestPriceDate, List<FundValue> prices) {

  public StoredPrices {
    prices = List.copyOf(prices);
  }

  Optional<FundValue> latestValue(String key, LocalDate priceDate, Instant updatedBefore) {
    if (priceDate.isBefore(earliestPriceDate)) {
      throw new IllegalStateException(
          "Price date before the captured prices: key=%s, priceDate=%s, earliestPriceDate=%s"
              .formatted(key, priceDate, earliestPriceDate));
    }
    return prices.stream()
        .filter(price -> price.key().equals(key))
        .filter(price -> !price.date().isAfter(priceDate))
        .filter(price -> !price.updatedAt().isAfter(updatedBefore))
        .max(comparing(FundValue::date));
  }

  @Override
  public String toString() {
    return "StoredPrices[earliestPriceDate=%s, prices=%d]"
        .formatted(earliestPriceDate, prices.size());
  }
}
