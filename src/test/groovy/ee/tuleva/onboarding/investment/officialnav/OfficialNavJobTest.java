package ee.tuleva.onboarding.investment.officialnav;

import static ee.tuleva.onboarding.instrument.OfficialNavSource.BNP_PARIBAS;
import static ee.tuleva.onboarding.instrument.OfficialNavSource.INVESCO;
import static java.time.ZoneOffset.UTC;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.then;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;

import ee.tuleva.onboarding.instrument.InstrumentReferenceService;
import ee.tuleva.onboarding.instrument.OfficialNavFeed;
import ee.tuleva.onboarding.instrument.OfficialNavSource;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.SortedMap;
import java.util.TreeMap;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class OfficialNavJobTest {

  private static final Instant NOW = Instant.parse("2026-11-30T18:00:00Z");
  private static final LocalDate TODAY = LocalDate.of(2026, 11, 30);
  private static final String HISTORY_FROM = "2026-01-01";
  private static final OfficialNavFeed INVESCO_EM =
      new OfficialNavFeed("IE00BMDBMY19", INVESCO, null, "USD");
  private static final OfficialNavFeed BNP_EUROPE =
      new OfficialNavFeed("LU1291099718", BNP_PARIBAS, null, "EUR");

  private final InstrumentReferenceService instrumentReferenceService =
      mock(InstrumentReferenceService.class);
  private final OfficialNavRepository repository = mock(OfficialNavRepository.class);
  private final FakeIssuer invesco = new FakeIssuer(INVESCO);
  private final FakeIssuer bnpParibas = new FakeIssuer(BNP_PARIBAS);
  private OfficialNavJob job;

  @BeforeEach
  void setUp() {
    job =
        new OfficialNavJob(
            instrumentReferenceService,
            List.of(invesco, bnpParibas),
            repository,
            Clock.fixed(NOW, UTC),
            HISTORY_FROM);
    given(repository.insertIfAbsent(any())).willReturn(true);
  }

  @Test
  void asksTheIssuerFromAWeekBeforeTheNewestStoredNavUpToToday() {
    given(instrumentReferenceService.officialNavFeeds()).willReturn(List.of(INVESCO_EM));
    given(repository.findLatestNavDate("IE00BMDBMY19"))
        .willReturn(Optional.of(LocalDate.of(2026, 11, 26)));
    invesco.publishes(
        Map.of(
            LocalDate.of(2026, 11, 18), "50.00000",
            LocalDate.of(2026, 11, 27), "52.41741"));

    job.fetchNewOfficialNavs();

    assertThat(invesco.requests)
        .containsExactly(new Request(INVESCO_EM, LocalDate.of(2026, 11, 19), TODAY));
    then(repository)
        .should()
        .insertIfAbsent(nav(INVESCO_EM, LocalDate.of(2026, 11, 27), "52.41741"));
    then(repository)
        .should(never())
        .insertIfAbsent(nav(INVESCO_EM, LocalDate.of(2026, 11, 18), "50.00000"));
  }

  @Test
  void storesANavPublishedLateForADayBeforeTheNewestStoredOne() {
    given(instrumentReferenceService.officialNavFeeds()).willReturn(List.of(INVESCO_EM));
    given(repository.findLatestNavDate("IE00BMDBMY19"))
        .willReturn(Optional.of(LocalDate.of(2026, 11, 27)));
    invesco.publishes(Map.of(LocalDate.of(2026, 11, 25), "50.78648"));

    job.fetchNewOfficialNavs();

    then(repository)
        .should()
        .insertIfAbsent(nav(INVESCO_EM, LocalDate.of(2026, 11, 25), "50.78648"));
  }

  @Test
  void neverAsksForDaysBeforeTheHistoryStart() {
    given(instrumentReferenceService.officialNavFeeds()).willReturn(List.of(BNP_EUROPE));
    given(repository.findLatestNavDate("LU1291099718"))
        .willReturn(Optional.of(LocalDate.of(2026, 1, 3)));

    job.fetchNewOfficialNavs();

    assertThat(bnpParibas.requests)
        .containsExactly(new Request(BNP_EUROPE, LocalDate.of(2026, 1, 1), TODAY));
  }

  @Test
  void backfillsFromTheHistoryStartWhenTheInstrumentHasNoStoredNavYet() {
    given(instrumentReferenceService.officialNavFeeds()).willReturn(List.of(BNP_EUROPE));
    given(repository.findLatestNavDate("LU1291099718")).willReturn(Optional.empty());
    bnpParibas.publishes(
        Map.of(
            LocalDate.of(2025, 12, 31), "18.1000",
            LocalDate.of(2026, 1, 2), "18.2000"));

    job.fetchNewOfficialNavs();

    assertThat(bnpParibas.requests)
        .containsExactly(new Request(BNP_EUROPE, LocalDate.of(2026, 1, 1), TODAY));
    then(repository).should().insertIfAbsent(nav(BNP_EUROPE, LocalDate.of(2026, 1, 2), "18.2000"));
    then(repository)
        .should(never())
        .insertIfAbsent(nav(BNP_EUROPE, LocalDate.of(2025, 12, 31), "18.1000"));
  }

  @Test
  void storesNoNavThatIsNotAboveZero() {
    given(instrumentReferenceService.officialNavFeeds()).willReturn(List.of(INVESCO_EM));
    given(repository.findLatestNavDate("IE00BMDBMY19"))
        .willReturn(Optional.of(LocalDate.of(2026, 11, 26)));
    invesco.publishes(Map.of(LocalDate.of(2026, 11, 27), "0"));

    job.fetchNewOfficialNavs();

    then(repository).should(never()).insertIfAbsent(any());
  }

  @Test
  void asksNothingWhileTheHistoryStartIsStillAhead() {
    var jobStartingNextMonth =
        new OfficialNavJob(
            instrumentReferenceService,
            List.of(invesco, bnpParibas),
            repository,
            Clock.fixed(NOW, UTC),
            "2026-12-01");
    given(instrumentReferenceService.officialNavFeeds()).willReturn(List.of(INVESCO_EM));
    given(repository.findLatestNavDate("IE00BMDBMY19")).willReturn(Optional.empty());

    jobStartingNextMonth.fetchNewOfficialNavs();

    assertThat(invesco.requests).isEmpty();
  }

  @Test
  void anIssuerThatFailsDoesNotStopTheOtherInstrumentsFromBeingFetched() {
    given(instrumentReferenceService.officialNavFeeds())
        .willReturn(List.of(INVESCO_EM, BNP_EUROPE));
    given(repository.findLatestNavDate(any())).willReturn(Optional.of(LocalDate.of(2026, 11, 26)));
    invesco.fails();
    bnpParibas.publishes(Map.of(LocalDate.of(2026, 11, 27), "20.6662"));

    job.fetchNewOfficialNavs();

    then(repository)
        .should()
        .insertIfAbsent(nav(BNP_EUROPE, LocalDate.of(2026, 11, 27), "20.6662"));
  }

  @Test
  void anInstrumentWhoseSourceHasNoClientDoesNotStopTheOthers() {
    var withoutClient = new OfficialNavFeed("IE000QWCYQT0", OfficialNavSource.AMUNDI, null, "USD");
    given(instrumentReferenceService.officialNavFeeds())
        .willReturn(List.of(withoutClient, BNP_EUROPE));
    given(repository.findLatestNavDate(any())).willReturn(Optional.of(LocalDate.of(2026, 11, 26)));
    bnpParibas.publishes(Map.of(LocalDate.of(2026, 11, 27), "20.6662"));

    job.fetchNewOfficialNavs();

    then(repository)
        .should()
        .insertIfAbsent(nav(BNP_EUROPE, LocalDate.of(2026, 11, 27), "20.6662"));
  }

  private static OfficialNav nav(OfficialNavFeed feed, LocalDate navDate, String value) {
    return OfficialNav.publishedBy(feed, navDate, new BigDecimal(value), NOW);
  }

  private record Request(OfficialNavFeed feed, LocalDate from, LocalDate to) {}

  private static final class FakeIssuer extends IssuerNavClient {

    private final List<Request> requests = new ArrayList<>();
    private SortedMap<LocalDate, BigDecimal> navs = new TreeMap<>();
    private boolean failing;

    private FakeIssuer(OfficialNavSource source) {
      super(source);
    }

    void publishes(Map<LocalDate, String> published) {
      navs = new TreeMap<>();
      published.forEach((date, value) -> navs.put(date, new BigDecimal(value)));
    }

    void fails() {
      failing = true;
    }

    @Override
    SortedMap<LocalDate, BigDecimal> navsFor(OfficialNavFeed feed, LocalDate from, LocalDate to) {
      requests.add(new Request(feed, from, to));
      if (failing) {
        throw new IllegalStateException("Issuer unavailable: source=" + source());
      }
      return navs;
    }
  }
}
