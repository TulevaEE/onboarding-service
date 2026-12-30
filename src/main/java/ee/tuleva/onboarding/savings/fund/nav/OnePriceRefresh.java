package ee.tuleva.onboarding.savings.fund.nav;

import ee.tuleva.onboarding.comparisons.fundvalue.StoredPricesReader;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import org.jspecify.annotations.Nullable;

public final class OnePriceRefresh {

  private final Runnable refreshPrices;
  private final StoredPricesReader storedPricesReader;
  private final Clock clock;
  private @Nullable NavPriceMoment moment;

  OnePriceRefresh(Runnable refreshPrices, StoredPricesReader storedPricesReader, Clock clock) {
    this.refreshPrices = refreshPrices;
    this.storedPricesReader = storedPricesReader;
    this.clock = clock;
  }

  NavPriceMoment moment(LocalDate earliestPriceDate) {
    if (moment == null) {
      refreshPrices.run();
      Instant refreshFinished = clock.instant();
      moment =
          NavPriceMoment.pricesStoredBy(
              refreshFinished,
              storedPricesReader.pricesStoredBy(refreshFinished, earliestPriceDate));
    }
    return moment;
  }
}
