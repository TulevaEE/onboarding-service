package ee.tuleva.onboarding.savings.fund.nav;

import static ee.tuleva.onboarding.savings.fund.nav.NavPriceMoment.pricesStoredBy;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.then;
import static org.mockito.Mockito.verifyNoInteractions;

import ee.tuleva.onboarding.comparisons.fundvalue.StoredPrices;
import ee.tuleva.onboarding.comparisons.fundvalue.StoredPricesReader;
import ee.tuleva.onboarding.time.MutableClock;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class OnePriceRefreshTest {

  private static final LocalDate EARLIEST_PRICE_DATE = LocalDate.of(2025, 1, 14);
  private static final Instant REFRESH_FINISHED = Instant.parse("2025-01-15T13:20:10Z");

  private final MutableClock clock = new MutableClock(Instant.parse("2025-01-15T13:20:00Z"));
  private final AtomicInteger refreshes = new AtomicInteger();
  @Mock private StoredPricesReader storedPricesReader;

  @Test
  void refreshesOnceAndHandsEveryFundThePricesStoredByTheEndOfThatRefresh() {
    var storedPrices = new StoredPrices(EARLIEST_PRICE_DATE, List.of());
    given(storedPricesReader.pricesStoredBy(REFRESH_FINISHED, EARLIEST_PRICE_DATE))
        .willReturn(storedPrices);
    var prices = new OnePriceRefresh(this::refreshTakingTenSeconds, storedPricesReader, clock);

    var firstFund = prices.moment(EARLIEST_PRICE_DATE);
    clock.tick(5);
    var secondFund = prices.moment(EARLIEST_PRICE_DATE);

    assertThat(firstFund).isEqualTo(pricesStoredBy(REFRESH_FINISHED, storedPrices));
    assertThat(secondFund).isSameAs(firstFund);
    assertThat(refreshes).hasValue(1);
    then(storedPricesReader).should().pricesStoredBy(REFRESH_FINISHED, EARLIEST_PRICE_DATE);
  }

  @Test
  void refreshesAndReadsNothingUntilAFundNeedsPrices() {
    new OnePriceRefresh(this::refreshTakingTenSeconds, storedPricesReader, clock);

    assertThat(refreshes).hasValue(0);
    verifyNoInteractions(storedPricesReader);
  }

  private void refreshTakingTenSeconds() {
    refreshes.incrementAndGet();
    clock.tick(10);
  }
}
