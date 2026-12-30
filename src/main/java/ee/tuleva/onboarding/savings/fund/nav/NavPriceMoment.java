package ee.tuleva.onboarding.savings.fund.nav;

import ee.tuleva.onboarding.comparisons.fundvalue.PositionPriceResolver;
import ee.tuleva.onboarding.comparisons.fundvalue.ResolvedPrice;
import ee.tuleva.onboarding.comparisons.fundvalue.StoredPrices;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Optional;

public sealed interface NavPriceMoment {

  NavPriceMoment USUAL_CUTOFF = new UsualCutoff();

  static NavPriceMoment pricesStoredBy(Instant refreshFinished, StoredPrices storedPrices) {
    return new StoredByRefresh(refreshFinished, storedPrices);
  }

  Instant priceCutoff(Instant navCutoff);

  Optional<ResolvedPrice> resolve(
      PositionPriceResolver resolver, String isin, LocalDate priceDate, Instant navCutoff);

  record UsualCutoff() implements NavPriceMoment {
    private static final Duration AFTER_NAV_CUTOFF = Duration.ofMinutes(5);

    @Override
    public Instant priceCutoff(Instant navCutoff) {
      return navCutoff.plus(AFTER_NAV_CUTOFF);
    }

    @Override
    public Optional<ResolvedPrice> resolve(
        PositionPriceResolver resolver, String isin, LocalDate priceDate, Instant navCutoff) {
      return resolver.resolve(isin, priceDate, priceCutoff(navCutoff));
    }
  }

  record StoredByRefresh(Instant refreshFinished, StoredPrices storedPrices)
      implements NavPriceMoment {
    @Override
    public Instant priceCutoff(Instant navCutoff) {
      Instant usualPriceCutoff = USUAL_CUTOFF.priceCutoff(navCutoff);
      return refreshFinished.isBefore(usualPriceCutoff) ? refreshFinished : usualPriceCutoff;
    }

    @Override
    public Optional<ResolvedPrice> resolve(
        PositionPriceResolver resolver, String isin, LocalDate priceDate, Instant navCutoff) {
      return resolver.resolve(isin, priceDate, priceCutoff(navCutoff), storedPrices);
    }
  }
}
