package ee.tuleva.onboarding.savings.fund.nav;

import ee.tuleva.onboarding.comparisons.fundvalue.FundValueIndexingJob;
import ee.tuleva.onboarding.comparisons.fundvalue.StoredPricesReader;
import java.time.Clock;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

@Slf4j
@Component
@RequiredArgsConstructor
@Profile({"production", "staging"})
class NavPriceRefresher {

  private final FundValueIndexingJob fundValueIndexingJob;
  private final StoredPricesReader storedPricesReader;
  private final Clock clock;

  OnePriceRefresh onePriceRefresh() {
    return new OnePriceRefresh(this::refreshPrices, storedPricesReader, clock);
  }

  private void refreshPrices() {
    try {
      fundValueIndexingJob.refreshForNavCalculation();
    } catch (Exception e) {
      log.error("Failed to refresh fund values, continuing with NAV calculation", e);
    }
  }
}
