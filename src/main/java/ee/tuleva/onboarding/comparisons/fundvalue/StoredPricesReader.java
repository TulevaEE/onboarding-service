package ee.tuleva.onboarding.comparisons.fundvalue;

import static ee.tuleva.onboarding.comparisons.fundvalue.PriorityPriceProvider.MAX_LOOKBACK_DAYS;

import ee.tuleva.onboarding.comparisons.fundvalue.persistence.FundValueRepository;
import java.time.Instant;
import java.time.LocalDate;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
public class StoredPricesReader {

  private final FundValueRepository fundValueRepository;

  public StoredPrices pricesStoredBy(Instant storedBy, LocalDate earliestPriceDate) {
    LocalDate earliestDate = earliestPriceDate.minusDays(MAX_LOOKBACK_DAYS);
    return new StoredPrices(
        earliestPriceDate, fundValueRepository.findValuesStoredBy(earliestDate, storedBy));
  }
}
