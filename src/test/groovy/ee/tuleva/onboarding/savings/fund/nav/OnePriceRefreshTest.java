package ee.tuleva.onboarding.savings.fund.nav;

import static ee.tuleva.onboarding.savings.fund.nav.NavPriceMoment.pricesStoredBy;
import static org.assertj.core.api.Assertions.assertThat;

import ee.tuleva.onboarding.time.MutableClock;
import java.time.Instant;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

class OnePriceRefreshTest {

  private final MutableClock clock = new MutableClock(Instant.parse("2025-01-15T13:20:00Z"));
  private final AtomicInteger refreshes = new AtomicInteger();

  @Test
  void refreshesOnceAndHandsEveryFundTheMomentThatRefreshFinished() {
    var prices = new OnePriceRefresh(this::refreshTakingTenSeconds, clock);

    var firstFund = prices.moment();
    clock.tick(5);
    var secondFund = prices.moment();

    assertThat(firstFund).isEqualTo(pricesStoredBy(Instant.parse("2025-01-15T13:20:10Z")));
    assertThat(secondFund).isEqualTo(firstFund);
    assertThat(refreshes).hasValue(1);
  }

  @Test
  void refreshesNothingUntilAFundNeedsPrices() {
    new OnePriceRefresh(this::refreshTakingTenSeconds, clock);

    assertThat(refreshes).hasValue(0);
  }

  private void refreshTakingTenSeconds() {
    refreshes.incrementAndGet();
    clock.tick(10);
  }
}
