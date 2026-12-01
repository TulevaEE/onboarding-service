package ee.tuleva.onboarding.investment;

import ee.tuleva.onboarding.time.ClockHolder;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import org.jspecify.annotations.Nullable;

public class SettableClock extends Clock {

  private volatile @Nullable Clock fixedClock;

  public void fixAt(Instant instant, ZoneId zone) {
    fixedClock = Clock.fixed(instant, zone);
  }

  public void reset() {
    fixedClock = null;
  }

  @Override
  public ZoneId getZone() {
    return current().getZone();
  }

  @Override
  public Clock withZone(ZoneId zone) {
    return current().withZone(zone);
  }

  @Override
  public Instant instant() {
    return current().instant();
  }

  private Clock current() {
    Clock fixed = fixedClock;
    return fixed != null ? fixed : ClockHolder.clock();
  }
}
