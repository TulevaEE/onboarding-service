package ee.tuleva.onboarding.savings.fund.nav;

import java.time.Clock;
import org.jspecify.annotations.Nullable;

public final class OnePriceRefresh {

  private final Runnable refreshPrices;
  private final Clock clock;
  private @Nullable NavPriceMoment moment;

  OnePriceRefresh(Runnable refreshPrices, Clock clock) {
    this.refreshPrices = refreshPrices;
    this.clock = clock;
  }

  NavPriceMoment moment() {
    if (moment == null) {
      refreshPrices.run();
      moment = NavPriceMoment.pricesStoredBy(clock.instant());
    }
    return moment;
  }
}
