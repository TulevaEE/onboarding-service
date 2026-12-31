package ee.tuleva.onboarding.comparisons.fundvalue;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.BDDMockito.given;

import ee.tuleva.onboarding.comparisons.fundvalue.persistence.FundValueRepository;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class StoredPricesReaderTest {

  @Mock private FundValueRepository fundValueRepository;
  @InjectMocks private StoredPricesReader reader;

  @Test
  void readsThePricesStoredByTheMomentAsFarBackAsTheLookbackOfTheEarliestPriceDate() {
    var storedBy = Instant.parse("2026-03-04T13:20:10Z");
    var earliestPriceDate = LocalDate.of(2026, 3, 3);
    var price =
        new FundValue(
            "IE00BFG1TM61.EUFUND",
            LocalDate.of(2026, 2, 17),
            new BigDecimal("12.345"),
            "EODHD",
            Instant.parse("2026-02-17T21:00:00Z"));
    given(fundValueRepository.findValuesStoredBy(LocalDate.of(2026, 2, 17), storedBy))
        .willReturn(List.of(price));

    var prices = reader.pricesStoredBy(storedBy, earliestPriceDate);

    assertThat(prices).isEqualTo(new StoredPrices(earliestPriceDate, List.of(price)));
  }
}
