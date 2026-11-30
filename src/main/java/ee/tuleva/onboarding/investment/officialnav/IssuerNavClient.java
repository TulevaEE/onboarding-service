package ee.tuleva.onboarding.investment.officialnav;

import ee.tuleva.onboarding.instrument.OfficialNavFeed;
import ee.tuleva.onboarding.instrument.OfficialNavSource;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.SortedMap;

abstract class IssuerNavClient {

  private final OfficialNavSource source;

  IssuerNavClient(OfficialNavSource source) {
    this.source = source;
  }

  final OfficialNavSource source() {
    return source;
  }

  final SortedMap<LocalDate, BigDecimal> publishedNavs(
      OfficialNavFeed feed, LocalDate from, LocalDate to) {
    feed.requireSource(source);
    return navsFor(feed, from, to);
  }

  abstract SortedMap<LocalDate, BigDecimal> navsFor(
      OfficialNavFeed feed, LocalDate from, LocalDate to);
}
