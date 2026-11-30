package ee.tuleva.onboarding.investment.officialnav;

import static ee.tuleva.onboarding.investment.JobRunSchedule.OFFICIAL_NAV_FETCH;
import static ee.tuleva.onboarding.investment.JobRunSchedule.TIMEZONE;
import static java.util.function.Function.identity;
import static java.util.stream.Collectors.toMap;

import ee.tuleva.onboarding.instrument.InstrumentReferenceService;
import ee.tuleva.onboarding.instrument.OfficialNavFeed;
import ee.tuleva.onboarding.instrument.OfficialNavSource;
import java.time.Clock;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import lombok.extern.slf4j.Slf4j;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Slf4j
@Component
public class OfficialNavJob {

  private static final int DAYS_ASKED_AGAIN_FOR_A_NAV_PUBLISHED_LATE = 7;

  private final InstrumentReferenceService instrumentReferenceService;
  private final Map<OfficialNavSource, IssuerNavClient> clientsBySource;
  private final OfficialNavRepository repository;
  private final Clock clock;
  private final LocalDate historyFrom;

  OfficialNavJob(
      InstrumentReferenceService instrumentReferenceService,
      List<IssuerNavClient> clients,
      OfficialNavRepository repository,
      Clock clock,
      @Value("${official-nav.history-from}") String historyFrom) {
    this.instrumentReferenceService = instrumentReferenceService;
    this.clientsBySource = clients.stream().collect(toMap(IssuerNavClient::source, identity()));
    this.repository = repository;
    this.clock = clock;
    this.historyFrom = LocalDate.parse(historyFrom);
  }

  @Scheduled(cron = OFFICIAL_NAV_FETCH, zone = TIMEZONE)
  @SchedulerLock(name = "OfficialNavJob", lockAtMostFor = "30m", lockAtLeastFor = "1m")
  void fetchNewOfficialNavs() {
    instrumentReferenceService.officialNavFeeds().forEach(this::fetchNewNavs);
  }

  private void fetchNewNavs(OfficialNavFeed feed) {
    try {
      var from =
          repository
              .findLatestNavDate(feed.isin())
              .map(day -> day.minusDays(DAYS_ASKED_AGAIN_FOR_A_NAV_PUBLISHED_LATE))
              .filter(day -> day.isAfter(historyFrom))
              .orElse(historyFrom);
      var today = LocalDate.now(clock);
      if (from.isAfter(today)) {
        return;
      }
      var stored = store(feed, from, today);
      if (stored > 0) {
        log.info(
            "Official NAVs stored: isin={}, source={}, from={}, to={}, stored={}",
            feed.isin(),
            feed.source(),
            from,
            today,
            stored);
      }
    } catch (RuntimeException e) {
      log.error(
          "Official NAV fetch failed, the next run tries again: isin={}, source={}",
          feed.isin(),
          feed.source(),
          e);
    }
  }

  private long store(OfficialNavFeed feed, LocalDate from, LocalDate to) {
    var fetchedAt = clock.instant();
    return clientFor(feed).publishedNavs(feed, from, to).entrySet().stream()
        .filter(published -> !published.getKey().isBefore(from) && !published.getKey().isAfter(to))
        .filter(published -> published.getValue().signum() > 0)
        .map(
            published ->
                OfficialNav.publishedBy(feed, published.getKey(), published.getValue(), fetchedAt))
        .map(repository::insertIfAbsent)
        .filter(Boolean::booleanValue)
        .count();
  }

  private IssuerNavClient clientFor(OfficialNavFeed feed) {
    var client = clientsBySource.get(feed.source());
    if (client == null) {
      throw new IllegalStateException(
          "No official NAV client for source: isin=" + feed.isin() + ", source=" + feed.source());
    }
    return client;
  }
}
