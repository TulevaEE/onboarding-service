package ee.tuleva.onboarding.savings.fund.nav;

import static ee.tuleva.onboarding.savings.fund.nav.NavPriceMoment.USUAL_CUTOFF;
import static ee.tuleva.onboarding.savings.fund.nav.NavPriceMoment.pricesStoredBy;
import static org.assertj.core.api.Assertions.assertThat;

import ee.tuleva.onboarding.comparisons.fundvalue.StoredPrices;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import org.junit.jupiter.api.Test;

class NavPriceMomentTest {

  private static final Instant NAV_CUTOFF = Instant.parse("2025-01-15T13:20:00Z");
  private static final StoredPrices STORED_PRICES =
      new StoredPrices(LocalDate.of(2025, 1, 14), List.of());

  @Test
  void theUsualCutoffTakesPricesStoredUpToFiveMinutesAfterTheNavCutoff() {
    assertThat(USUAL_CUTOFF.priceCutoff(NAV_CUTOFF))
        .isEqualTo(Instant.parse("2025-01-15T13:25:00Z"));
  }

  @Test
  void aRefreshThatFinishedBeforeTheUsualCutoffLeavesOutPricesStoredAfterIt() {
    var refreshFinished = Instant.parse("2025-01-15T13:20:14Z");

    assertThat(pricesStoredBy(refreshFinished, STORED_PRICES).priceCutoff(NAV_CUTOFF))
        .isEqualTo(refreshFinished);
  }

  @Test
  void aRefreshThatFinishedAfterTheUsualCutoffStillStopsAtTheUsualCutoff() {
    var refreshFinished = Instant.parse("2025-01-15T13:40:00Z");

    assertThat(pricesStoredBy(refreshFinished, STORED_PRICES).priceCutoff(NAV_CUTOFF))
        .isEqualTo(Instant.parse("2025-01-15T13:25:00Z"));
  }
}
