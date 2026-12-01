package ee.tuleva.onboarding.investment.officialnav;

import static java.util.stream.Collectors.toMap;

import ee.tuleva.onboarding.instrument.OfficialNavFeed;
import ee.tuleva.onboarding.instrument.OfficialNavSource;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.Map;
import java.util.Map.Entry;
import java.util.Optional;
import java.util.SortedMap;
import java.util.TreeMap;
import java.util.stream.Collector;
import tools.jackson.databind.JsonNode;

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

  static Optional<Entry<LocalDate, BigDecimal>> navOn(Optional<LocalDate> date, JsonNode nav) {
    return date.flatMap(day -> nav.decimalValueOpt().map(value -> Map.entry(day, value)));
  }

  static Optional<LocalDate> isoDate(JsonNode date) {
    return date.stringValueOpt()
        .flatMap(
            text -> {
              try {
                return Optional.of(LocalDate.parse(text));
              } catch (DateTimeParseException e) {
                return Optional.empty();
              }
            });
  }

  static Collector<Entry<LocalDate, BigDecimal>, ?, SortedMap<LocalDate, BigDecimal>> byNavDate() {
    return toMap(Entry::getKey, Entry::getValue, (first, second) -> first, TreeMap::new);
  }
}
