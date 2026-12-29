package ee.tuleva.onboarding.savings.fund.nav;

import java.time.Duration;
import java.time.Instant;

public sealed interface NavPriceMoment {

  NavPriceMoment USUAL_CUTOFF = new UsualCutoff();

  static NavPriceMoment pricesStoredBy(Instant refreshFinished) {
    return new StoredByRefresh(refreshFinished);
  }

  Instant priceCutoff(Instant navCutoff);

  record UsualCutoff() implements NavPriceMoment {
    private static final Duration AFTER_NAV_CUTOFF = Duration.ofMinutes(5);

    @Override
    public Instant priceCutoff(Instant navCutoff) {
      return navCutoff.plus(AFTER_NAV_CUTOFF);
    }
  }

  record StoredByRefresh(Instant refreshFinished) implements NavPriceMoment {
    @Override
    public Instant priceCutoff(Instant navCutoff) {
      Instant usualPriceCutoff = USUAL_CUTOFF.priceCutoff(navCutoff);
      return refreshFinished.isBefore(usualPriceCutoff) ? refreshFinished : usualPriceCutoff;
    }
  }
}
