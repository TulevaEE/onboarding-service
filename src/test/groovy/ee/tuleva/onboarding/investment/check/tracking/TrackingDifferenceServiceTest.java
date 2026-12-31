package ee.tuleva.onboarding.investment.check.tracking;

import static ee.tuleva.onboarding.comparisons.fundvalue.PriceSource.EODHD;
import static ee.tuleva.onboarding.instrument.InstrumentReferenceFixture.anInstrument;
import static ee.tuleva.onboarding.instrument.InstrumentReferenceServiceFixture.instrumentReferenceService;
import static ee.tuleva.onboarding.investment.TrackingCheckType.BENCHMARK;
import static ee.tuleva.onboarding.investment.TrackingCheckType.BENCHMARK_MODEL;
import static ee.tuleva.onboarding.investment.TrackingCheckType.MODEL_PORTFOLIO;
import static ee.tuleva.onboarding.investment.check.tracking.GapCause.CHECK_FAILED;
import static ee.tuleva.onboarding.investment.check.tracking.GapCause.MISSING_NAV;
import static ee.tuleva.onboarding.investment.config.InvestmentParameter.BENCHMARK_MODEL_BREACH_THRESHOLD;
import static ee.tuleva.onboarding.investment.config.InvestmentParameter.TRACKING_BREACH_THRESHOLD;
import static ee.tuleva.onboarding.investment.position.AccountType.*;
import static ee.tuleva.onboarding.tulevafund.TulevaFund.TUK00;
import static ee.tuleva.onboarding.tulevafund.TulevaFund.TUK75;
import static java.math.BigDecimal.ZERO;
import static java.util.Arrays.asList;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.catchThrowableOfType;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import ee.tuleva.onboarding.comparisons.fundvalue.FundValue;
import ee.tuleva.onboarding.comparisons.fundvalue.FundValueProvider;
import ee.tuleva.onboarding.comparisons.fundvalue.PositionPriceResolver;
import ee.tuleva.onboarding.comparisons.fundvalue.PriorityPriceProvider;
import ee.tuleva.onboarding.comparisons.fundvalue.ResolvedPrice;
import ee.tuleva.onboarding.comparisons.fundvalue.SourcedPrice;
import ee.tuleva.onboarding.comparisons.fundvalue.ValidationStatus;
import ee.tuleva.onboarding.deadline.PublicHolidays;
import ee.tuleva.onboarding.instrument.BenchmarkCategoryProxy;
import ee.tuleva.onboarding.instrument.InstrumentReference;
import ee.tuleva.onboarding.instrument.InstrumentReferenceService;
import ee.tuleva.onboarding.investment.config.InvestmentParameter;
import ee.tuleva.onboarding.investment.config.InvestmentParameterRepository;
import ee.tuleva.onboarding.investment.fees.FeeAccrual;
import ee.tuleva.onboarding.investment.fees.FeeAccrualRepository;
import ee.tuleva.onboarding.investment.fees.FeeChargedToFundPolicy;
import ee.tuleva.onboarding.investment.fees.FeeType;
import ee.tuleva.onboarding.investment.portfolio.ModelPortfolioAllocation;
import ee.tuleva.onboarding.investment.portfolio.ModelPortfolioAllocationRepository;
import ee.tuleva.onboarding.investment.position.FundPosition;
import ee.tuleva.onboarding.investment.position.FundPositionRepository;
import ee.tuleva.onboarding.investment.transaction.ExecutedPriceSource;
import ee.tuleva.onboarding.tulevafund.TulevaFund;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.assertj.core.api.recursive.comparison.RecursiveComparisonConfiguration;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.slf4j.LoggerFactory;

@ExtendWith(MockitoExtension.class)
class TrackingDifferenceServiceTest {

  @Mock FundPositionRepository fundPositionRepository;
  @Mock ModelPortfolioAllocationRepository modelPortfolioAllocationRepository;
  @Mock FundValueProvider fundValueProvider;
  @Mock PriorityPriceProvider priorityPriceProvider;
  @Mock PositionPriceResolver positionPriceResolver;
  @Mock NavReportHoldings navReportHoldings;
  @Mock ExecutedPriceSource executedPriceSource;
  final PublicHolidays publicHolidays = new PublicHolidays();
  @Mock FeeAccrualRepository feeAccrualRepository;
  @Mock FeeChargedToFundPolicy feeChargedToFundPolicy;
  @Mock TrackingDifferenceEventRepository eventRepository;
  @Mock InvestmentParameterRepository parameterRepository;
  @Mock ee.tuleva.onboarding.savings.FundNavQueryService fundNavQueryService;

  private TrackingDifferenceService service;
  private final ListAppender<ILoggingEvent> serviceLogs = new ListAppender<>();

  private static final LocalDate CHECK_DATE = LocalDate.of(2026, 4, 10);
  private static final LocalDate PREVIOUS_DATE = LocalDate.of(2026, 4, 9);
  private static final LocalDate GOOD_FRIDAY = LocalDate.of(2026, 4, 3);
  private static final BigDecimal TRACKING_BREACH_THRESHOLD_VALUE = new BigDecimal("0.001");
  private static final BigDecimal LOOSER_BENCHMARK_MODEL_BREACH_THRESHOLD_VALUE =
      new BigDecimal("0.0015");
  private static final BigDecimal TWELVE_BASIS_POINT_GAP = new BigDecimal("0.001200");
  private static final Clock FIXED_CLOCK =
      Clock.fixed(Instant.parse("2026-04-10T16:00:00Z"), ZoneId.of("Europe/Tallinn"));

  @BeforeEach
  void setUp() {
    lenient()
        .when(fundValueProvider.getLatestValue(anyString(), any(LocalDate.class)))
        .thenReturn(Optional.empty());
    lenient()
        .when(fundNavQueryService.findLatestNavPerUnit(anyString(), any(LocalDate.class)))
        .thenReturn(Optional.empty());
    lenient()
        .when(fundNavQueryService.findLatestNavDateOnOrBefore(anyString(), any(LocalDate.class)))
        .thenReturn(Optional.empty());
    lenient()
        .when(
            parameterRepository.findLatestValue(
                eq(InvestmentParameter.TRACKING_BREACH_THRESHOLD), any(LocalDate.class)))
        .thenReturn(new BigDecimal("0.005"));
    lenient()
        .when(
            parameterRepository.findLatestValue(
                eq(InvestmentParameter.TRACKING_MAX_DAILY_RETURN), any(LocalDate.class)))
        .thenReturn(new BigDecimal("0.5"));
    lenient()
        .when(
            parameterRepository.findLatestValue(
                eq(InvestmentParameter.ESCALATION_LOOKBACK_DAYS), any(LocalDate.class)))
        .thenReturn(new BigDecimal("10"));
    lenient()
        .when(
            parameterRepository.findLatestValue(
                eq(InvestmentParameter.ESCALATION_THRESHOLD_DAYS), any(LocalDate.class)))
        .thenReturn(new BigDecimal("3"));
    lenient()
        .when(
            parameterRepository.findLatestValue(
                eq(InvestmentParameter.ESCALATION_NET_TD_THRESHOLD), any(LocalDate.class)))
        .thenReturn(new BigDecimal("0.005"));
    lenient().when(navReportHoldings.find(any(), any())).thenReturn(new HoldingsAtNav(List.of()));
    chargeEveryFeeToTheFund();
    var calculator = new TrackingDifferenceCalculator(parameterRepository);
    var consecutiveBreachTracker =
        new ConsecutiveBreachTracker(eventRepository, calculator, publicHolidays);
    service =
        new TrackingDifferenceService(
            FIXED_CLOCK,
            fundPositionRepository,
            modelPortfolioAllocationRepository,
            publicHolidays,
            feeAccrualRepository,
            feeChargedToFundPolicy,
            eventRepository,
            calculator,
            fundNavQueryService,
            new SecurityDataBuilder(
                new HoldingPrices(
                    navReportHoldings, positionPriceResolver, publicHolidays, executedPriceSource)),
            new NavNetAssets(navReportHoldings),
            consecutiveBreachTracker,
            new BenchmarkCheckBuilder(
                calculator,
                new BenchmarkPrices(fundValueProvider, priorityPriceProvider),
                new BenchmarkLegResolver(trackedInstruments()),
                consecutiveBreachTracker),
            new StaleFundReturnDetector(eventRepository, fundNavQueryService, publicHolidays),
            new MissingNavClassifier(
                FIXED_CLOCK,
                modelPortfolioAllocationRepository,
                fundNavQueryService,
                publicHolidays));
    serviceLogs.start();
    serviceLogger().addAppender(serviceLogs);
  }

  // The whole point of the daily run: a date that already has a check is not recomputed, and a
  // date that has positions but no check is. Before this there was no scheduled run at all, so a
  // day nobody asked about stayed uncomputed indefinitely.
  @Test
  void fillGapsChecksOnlyTheNavDatesThatHaveNoCheckYet() {
    var from = CHECK_DATE.minusDays(30);
    var alreadyChecked = LocalDate.of(2026, 4, 8);
    given(fundPositionRepository.findDistinctNavDatesByFundBetween(TUK75, from, CHECK_DATE))
        .willReturn(asList(alreadyChecked, PREVIOUS_DATE, CHECK_DATE));
    given(eventRepository.findDistinctCheckDates(TUK75, from, CHECK_DATE))
        .willReturn(asList(alreadyChecked, PREVIOUS_DATE));

    service.fillGaps(30);

    verify(fundNavQueryService).findLatestNavPerUnit(TUK75.getCode(), CHECK_DATE);
    // Two lookups and no more: the gap's own NAV and its previous working day. The two earlier
    // dates already have checks and nothing after them moved, so neither is recomputed.
    verify(fundNavQueryService, times(2))
        .findLatestNavPerUnit(eq(TUK75.getCode()), any(LocalDate.class));
    verify(fundNavQueryService).findLatestNavPerUnit(TUK75.getCode(), PREVIOUS_DATE);
  }

  @Test
  void fillGapsRecomputesTheDaysAlreadyStoredAfterAGapItFilled() {
    var from = CHECK_DATE.minusDays(30);
    var alreadyChecked = LocalDate.of(2026, 4, 8);
    givenACheckableFundOn(PREVIOUS_DATE, alreadyChecked);
    given(fundPositionRepository.findDistinctNavDatesByFundBetween(TUK75, from, CHECK_DATE))
        .willReturn(asList(alreadyChecked, PREVIOUS_DATE, CHECK_DATE));
    given(eventRepository.findDistinctCheckDates(TUK75, from, CHECK_DATE))
        .willReturn(asList(alreadyChecked, CHECK_DATE));
    given(eventRepository.findDistinctCheckDates(TUK75, PREVIOUS_DATE, CHECK_DATE))
        .willReturn(List.of(CHECK_DATE));

    var results = service.fillGaps(30).results();

    assertThat(results).isNotEmpty();
    assertThat(results).allMatch(r -> r.checkDate().equals(PREVIOUS_DATE));
    verify(fundNavQueryService).findLatestNavPerUnit(TUK75.getCode(), CHECK_DATE);
  }

  // A hole that stays a hole must not drag the whole window with it: re-running every stored day
  // behind a gap nothing can fill would rewrite the series nightly and post a gap-fill summary
  // every evening for as long as the date sits in the lookback.
  @Test
  void fillGapsLeavesTheDaysAfterAnUnfilledGapAlone() {
    var from = CHECK_DATE.minusDays(30);
    var alreadyChecked = LocalDate.of(2026, 4, 8);
    given(fundPositionRepository.findDistinctNavDatesByFundBetween(TUK75, from, CHECK_DATE))
        .willReturn(asList(alreadyChecked, PREVIOUS_DATE, CHECK_DATE));
    given(eventRepository.findDistinctCheckDates(TUK75, from, CHECK_DATE))
        .willReturn(asList(alreadyChecked, CHECK_DATE));
    givenAModelPortfolioOn(PREVIOUS_DATE);
    givenTheFundHasANavBefore(PREVIOUS_DATE);

    var run = service.fillGaps(30);

    assertThat(run.results()).isEmpty();
    assertThat(run.failures()).extracting(GapFailure::checkDate).containsExactly(PREVIOUS_DATE);
    verify(fundNavQueryService, never()).findLatestNavPerUnit(TUK75.getCode(), CHECK_DATE);
  }

  @Test
  void fillGapsNamesADateThatHasPositionsButNoNavInsteadOfLettingItAgeOutInSilence() {
    givenTheOnlyNavDateWithoutACheckIs(PREVIOUS_DATE);
    givenAModelPortfolioOn(PREVIOUS_DATE);
    givenTheFundHasANavBefore(PREVIOUS_DATE);

    assertThat(service.fillGaps(30).failures())
        .containsExactly(
            new GapFailure(
                PREVIOUS_DATE,
                "fund=TUK75, no NAV for the check date",
                MISSING_NAV,
                1,
                LocalDate.of(2026, 5, 8)));
  }

  @Test
  void fillGapsNamesADateWhoseWorkingDayBeforeHasNoNav() {
    givenTheOnlyNavDateWithoutACheckIs(PREVIOUS_DATE);
    givenAModelPortfolioOn(PREVIOUS_DATE);
    given(fundNavQueryService.findLatestNavPerUnit(TUK75.getCode(), PREVIOUS_DATE))
        .willReturn(Optional.of(new BigDecimal("10.10")));
    given(
            fundNavQueryService.findLatestNavDateOnOrBefore(
                TUK75.getCode(), LocalDate.of(2026, 4, 8)))
        .willReturn(Optional.of(LocalDate.of(2026, 4, 7)));

    assertThat(service.fillGaps(30).failures())
        .containsExactly(
            new GapFailure(
                PREVIOUS_DATE,
                "fund=TUK75, no NAV for the working day before, 2026-04-08",
                MISSING_NAV,
                1,
                LocalDate.of(2026, 5, 8)));
  }

  @Test
  void aNamedNavGapClearsOnceTheNavIsPublished() {
    givenTheOnlyNavDateWithoutACheckIs(PREVIOUS_DATE);
    givenAModelPortfolioOn(PREVIOUS_DATE);
    givenTheFundHasANavBefore(PREVIOUS_DATE);
    assertThat(service.fillGaps(30).failures()).hasSize(1);

    givenACheckableFundOn(PREVIOUS_DATE, LocalDate.of(2026, 4, 8));
    var run = service.fillGaps(30);

    assertThat(run.failures()).isEmpty();
    assertThat(run.results()).isNotEmpty();
  }

  @Test
  void fillGapsSaysNothingOfAPositionDateOnAPublicHolidaySinceNoNavIsEverCalculatedForIt() {
    givenTheOnlyNavDateWithoutACheckIs(GOOD_FRIDAY);
    givenAModelPortfolioOn(GOOD_FRIDAY);
    givenTheFundHasANavBefore(GOOD_FRIDAY);

    assertThat(service.fillGaps(30).failures()).isEmpty();
  }

  @Test
  void fillGapsSaysNothingOfAFundsFirstNavDaySinceNoNavBeforeItWillEverBeCalculated() {
    givenTheOnlyNavDateWithoutACheckIs(PREVIOUS_DATE);
    givenAModelPortfolioOn(PREVIOUS_DATE);
    given(fundNavQueryService.findLatestNavPerUnit(TUK75.getCode(), PREVIOUS_DATE))
        .willReturn(Optional.of(new BigDecimal("10.10")));

    assertThat(service.fillGaps(30).failures()).isEmpty();
  }

  @Test
  void fillGapsSaysNothingOfADateWithNoNavWhoseFundHasNoModelPortfolio() {
    givenTheOnlyNavDateWithoutACheckIs(PREVIOUS_DATE);
    lenient()
        .when(
            fundNavQueryService.findLatestNavDateOnOrBefore(
                TUK75.getCode(), publicHolidays.previousWorkingDay(PREVIOUS_DATE)))
        .thenReturn(Optional.of(LocalDate.of(2026, 4, 7)));

    assertThat(service.fillGaps(30).failures()).isEmpty();
  }

  @Test
  void fillGapsSaysNothingOfADateWhoseFundHasNoModelPortfolioSinceNothingWouldEverFillIt() {
    givenTheOnlyNavDateWithoutACheckIs(PREVIOUS_DATE);
    given(fundNavQueryService.findLatestNavPerUnit(TUK75.getCode(), PREVIOUS_DATE))
        .willReturn(Optional.of(new BigDecimal("10.10")));
    given(fundNavQueryService.findLatestNavPerUnit(TUK75.getCode(), LocalDate.of(2026, 4, 8)))
        .willReturn(Optional.of(new BigDecimal("10.00")));

    assertThat(service.fillGaps(30).failures()).isEmpty();
  }

  @Test
  void fillGapsRechecksADateWhoseNavWasCorrectedAndThenEveryLaterDateInOrder() {
    var from = CHECK_DATE.minusDays(30);
    var twoDaysBefore = LocalDate.of(2026, 4, 8);
    givenACheckableFundOn(PREVIOUS_DATE, twoDaysBefore);
    givenACheckableFundOnTheDayAfterACheckableOne(CHECK_DATE);
    givenNoHoldingsOrUnitsOn(twoDaysBefore);
    givenNoUnitsOn(PREVIOUS_DATE);
    givenNoUnitsOn(CHECK_DATE);
    given(fundPositionRepository.findDistinctNavDatesByFundBetween(TUK75, from, CHECK_DATE))
        .willReturn(asList(twoDaysBefore, PREVIOUS_DATE, CHECK_DATE));
    given(eventRepository.findDistinctCheckDates(TUK75, from, CHECK_DATE))
        .willReturn(asList(twoDaysBefore, PREVIOUS_DATE, CHECK_DATE));
    given(eventRepository.findDistinctCheckDates(TUK75, PREVIOUS_DATE, CHECK_DATE))
        .willReturn(asList(PREVIOUS_DATE, CHECK_DATE));
    given(eventRepository.findDeduplicatedEventsForPeriod(TUK75, MODEL_PORTFOLIO, from, CHECK_DATE))
        .willReturn(List.of(storedEvent(PREVIOUS_DATE, new BigDecimal("0.020000"))));
    givenPublishedNav(twoDaysBefore, "10.00");
    givenPublishedNav(PREVIOUS_DATE, "10.10");

    var run = service.fillGaps(30);

    assertThat(run.results())
        .extracting(TrackingDifferenceResult::checkDate)
        .containsExactly(PREVIOUS_DATE, CHECK_DATE);
    assertThat(run.failures()).isEmpty();
    assertThat(run.staleCheckDates()).isEqualTo(Map.of(TUK75, List.of(PREVIOUS_DATE)));
  }

  @Test
  void fillGapsLeavesADateAloneWhileItsStoredFundReturnStillMatchesThePublishedNav() {
    var from = CHECK_DATE.minusDays(30);
    given(fundPositionRepository.findDistinctNavDatesByFundBetween(TUK75, from, CHECK_DATE))
        .willReturn(List.of(CHECK_DATE));
    given(eventRepository.findDistinctCheckDates(TUK75, from, CHECK_DATE))
        .willReturn(List.of(CHECK_DATE));
    given(eventRepository.findDeduplicatedEventsForPeriod(TUK75, MODEL_PORTFOLIO, from, CHECK_DATE))
        .willReturn(List.of(storedEvent(CHECK_DATE, new BigDecimal("0.010000"))));
    givenPublishedNav(CHECK_DATE, "10.10");
    givenPublishedNav(PREVIOUS_DATE, "10.00");

    assertThat(service.fillGaps(30)).isEqualTo(new GapFillRun(List.of(), List.of(), Map.of()));
  }

  @Test
  void reconcilingOneFundSinceADateRechecksItsStaleDatesFromThatDateThroughToday() {
    var since = LocalDate.of(2026, 3, 1);
    givenACheckableFundOn(PREVIOUS_DATE, LocalDate.of(2026, 4, 8));
    givenNoHoldingsOrUnitsOn(LocalDate.of(2026, 4, 8));
    givenNoUnitsOn(PREVIOUS_DATE);
    given(fundPositionRepository.findDistinctNavDatesByFundBetween(TUK75, since, CHECK_DATE))
        .willReturn(List.of(PREVIOUS_DATE));
    given(eventRepository.findDistinctCheckDates(TUK75, since, CHECK_DATE))
        .willReturn(List.of(PREVIOUS_DATE));
    given(eventRepository.findDistinctCheckDates(TUK75, PREVIOUS_DATE, CHECK_DATE))
        .willReturn(List.of(PREVIOUS_DATE));
    given(
            eventRepository.findDeduplicatedEventsForPeriod(
                TUK75, MODEL_PORTFOLIO, since, CHECK_DATE))
        .willReturn(List.of(storedEvent(PREVIOUS_DATE, new BigDecimal("0.020000"))));
    givenPublishedNav(LocalDate.of(2026, 4, 8), "10.00");
    givenPublishedNav(PREVIOUS_DATE, "10.10");

    var run = service.reconcileSince(TUK75, since);

    assertThat(run.results())
        .extracting(TrackingDifferenceResult::fund, TrackingDifferenceResult::checkDate)
        .containsExactly(tuple(TUK75, PREVIOUS_DATE));
    assertThat(run.staleCheckDates()).isEqualTo(Map.of(TUK75, List.of(PREVIOUS_DATE)));
    verify(fundPositionRepository, never())
        .findDistinctNavDatesByFundBetween(eq(TUK00), any(LocalDate.class), any(LocalDate.class));
  }

  @Test
  void fillGapsChecksNothingWhenEveryNavDateAlreadyHasACheck() {
    var from = CHECK_DATE.minusDays(30);
    given(fundPositionRepository.findDistinctNavDatesByFundBetween(TUK75, from, CHECK_DATE))
        .willReturn(asList(PREVIOUS_DATE, CHECK_DATE));
    given(eventRepository.findDistinctCheckDates(TUK75, from, CHECK_DATE))
        .willReturn(asList(PREVIOUS_DATE, CHECK_DATE));

    var run = service.fillGaps(30);

    assertThat(run).isEqualTo(new GapFillRun(List.of(), List.of(), Map.of()));
    verify(fundNavQueryService, never()).findLatestNavPerUnit(anyString(), any(LocalDate.class));
  }

  // Nothing else will ever mention this date: the hourly price indexer fetches forward from the
  // newest stored date, so a hole in the middle is never refetched, and the freshness alert only
  // watches the head of each series. Going quiet after a working week would leave a hole that a
  // person can still fix with no signal at all, and it would then age out of the window unchecked
  // - so the report keeps it, and says how long it has stood and when it will stop being tried.
  @Test
  void fillGapsKeepsReportingAStandingGapAndSaysHowLongItHasStood() {
    var staleDate = LocalDate.of(2026, 3, 30);
    givenAnUnpriceableHoldingOn(staleDate, LocalDate.of(2026, 3, 27));
    givenTheOnlyNavDateWithoutACheckIs(staleDate);

    assertThat(service.fillGaps(30).failures())
        .extracting(
            GapFailure::checkDate,
            GapFailure::daysUnfilled,
            GapFailure::lastAttempt,
            GapFailure::isStanding)
        .containsExactly(tuple(staleDate, 11L, LocalDate.of(2026, 4, 29), true));
  }

  // A date that only missed tonight is ordinary: it may well fill itself tomorrow, so it must not
  // arrive dressed as something needing a hand-inserted price.
  @Test
  void fillGapsReportsAGapItCouldNotFillWhileTheDateIsStillRecent() {
    givenAnUnpriceableHoldingOn(PREVIOUS_DATE, LocalDate.of(2026, 4, 8));
    givenTheOnlyNavDateWithoutACheckIs(PREVIOUS_DATE);

    assertThat(service.fillGaps(30).failures())
        .extracting(GapFailure::checkDate, GapFailure::daysUnfilled, GapFailure::isStanding)
        .containsExactly(tuple(PREVIOUS_DATE, 1L, false));
  }

  @Test
  void fillGapsReportsTheLastWorkingDayItWillBeTried_whenTheWindowEndsOnAWeekend() {
    var staleDate = LocalDate.of(2026, 3, 12);
    givenAnUnpriceableHoldingOn(staleDate, LocalDate.of(2026, 3, 11));
    givenTheOnlyNavDateWithoutACheckIs(staleDate);

    assertThat(service.fillGaps(30).failures())
        .extracting(GapFailure::checkDate, GapFailure::lastAttempt)
        .containsExactly(tuple(staleDate, LocalDate.of(2026, 4, 10)));
  }

  @Test
  void fillGapsRecordsAnUnexpectedFailureInsteadOfAbandoningTheRun() {
    givenTheOnlyNavDateWithoutACheckIs(PREVIOUS_DATE);
    given(fundNavQueryService.findLatestNavPerUnit(TUK75.getCode(), PREVIOUS_DATE))
        .willThrow(new IllegalStateException("boom"));

    assertThat(service.fillGaps(30))
        .isEqualTo(
            new GapFillRun(
                List.of(),
                List.of(
                    new GapFailure(
                        PREVIOUS_DATE,
                        "fund=TUK75, the check errored (boom)",
                        CHECK_FAILED,
                        1,
                        LocalDate.of(2026, 5, 8))),
                Map.of()));
  }

  private void givenTheFundHasANavBefore(LocalDate checkDate) {
    var workingDayBefore = publicHolidays.previousWorkingDay(checkDate);
    given(fundNavQueryService.findLatestNavDateOnOrBefore(TUK75.getCode(), workingDayBefore))
        .willReturn(Optional.of(publicHolidays.previousWorkingDay(workingDayBefore)));
  }

  private void givenPublishedNav(LocalDate navDate, String navPerUnit) {
    given(fundNavQueryService.findPublishedNavPerUnit(TUK75.getCode(), navDate))
        .willReturn(Optional.of(new BigDecimal(navPerUnit)));
  }

  private void givenACheckableFundOn(LocalDate navDate, LocalDate previousDate) {
    given(fundNavQueryService.findLatestNavPerUnit(TUK75.getCode(), previousDate))
        .willReturn(Optional.of(new BigDecimal("10.00")));
    given(positionPriceResolver.resolve(eq("IE00B4L5Y983"), eq(previousDate), any(Instant.class)))
        .willReturn(Optional.of(resolvedPrice("100.00")));
    givenACheckableFundOnTheDayAfterACheckableOne(navDate);
  }

  private void givenACheckableFundOnTheDayAfterACheckableOne(LocalDate navDate) {
    given(fundNavQueryService.findLatestNavPerUnit(TUK75.getCode(), navDate))
        .willReturn(Optional.of(new BigDecimal("10.10")));
    given(modelPortfolioAllocationRepository.findLatestByFundAsOf(TUK75, navDate))
        .willReturn(List.of(allocation("IE00B4L5Y983", "1.00")));
    given(positionPriceResolver.resolve(eq("IE00B4L5Y983"), eq(navDate), any(Instant.class)))
        .willReturn(Optional.of(resolvedPrice("102.00")));
    given(fundPositionRepository.findByNavDateAndFundAndAccountType(navDate, TUK75, SECURITY))
        .willReturn(
            List.of(
                FundPosition.builder()
                    .fund(TUK75)
                    .navDate(navDate)
                    .accountType(SECURITY)
                    .accountId("IE00B4L5Y983")
                    .marketValue(new BigDecimal("950000"))
                    .build()));
    given(
            fundPositionRepository.sumMarketValueByFundAndAccountTypes(
                TUK75, navDate, List.of(SECURITY, CASH, RECEIVABLES, LIABILITY)))
        .willReturn(new BigDecimal("1000000"));
    given(fundPositionRepository.sumMarketValueByFundAndAccountTypes(TUK75, navDate, List.of(CASH)))
        .willReturn(new BigDecimal("50000"));
    given(eventRepository.findMostRecentEvents(eq(TUK75), any(), eq(navDate), eq(10)))
        .willReturn(List.of());
  }

  private void givenNoHoldingsOrUnitsOn(LocalDate navDate) {
    given(fundPositionRepository.findByNavDateAndFundAndAccountType(navDate, TUK75, SECURITY))
        .willReturn(List.of());
    given(
            fundPositionRepository.sumMarketValueByFundAndAccountTypes(
                TUK75, navDate, List.of(SECURITY, CASH, RECEIVABLES, LIABILITY)))
        .willReturn(ZERO);
    givenNoUnitsOn(navDate);
  }

  private void givenNoUnitsOn(LocalDate navDate) {
    given(fundPositionRepository.findByNavDateAndFundAndAccountType(navDate, TUK75, UNITS))
        .willReturn(List.of());
  }

  private static TrackingDifferenceEvent storedEvent(LocalDate checkDate, BigDecimal fundReturn) {
    return TrackingDifferenceEvent.builder()
        .fund(TUK75)
        .checkDate(checkDate)
        .checkType(MODEL_PORTFOLIO)
        .trackingDifference(ZERO)
        .fundReturn(fundReturn)
        .benchmarkReturn(fundReturn)
        .build();
  }

  private void givenTheOnlyNavDateWithoutACheckIs(LocalDate navDate) {
    var from = CHECK_DATE.minusDays(30);
    given(fundPositionRepository.findDistinctNavDatesByFundBetween(TUK75, from, CHECK_DATE))
        .willReturn(List.of(navDate));
    given(eventRepository.findDistinctCheckDates(TUK75, from, CHECK_DATE)).willReturn(List.of());
  }

  private void givenAModelPortfolioOn(LocalDate navDate) {
    given(modelPortfolioAllocationRepository.findLatestByFundAsOf(TUK75, navDate))
        .willReturn(List.of(allocation("IE00B4L5Y983", "1.00")));
  }

  private void givenAnUnpriceableHoldingOn(LocalDate navDate, LocalDate previousDate) {
    given(fundNavQueryService.findLatestNavPerUnit(TUK75.getCode(), navDate))
        .willReturn(Optional.of(new BigDecimal("10.10")));
    given(fundNavQueryService.findLatestNavPerUnit(TUK75.getCode(), previousDate))
        .willReturn(Optional.of(new BigDecimal("10.00")));
    given(modelPortfolioAllocationRepository.findLatestByFundAsOf(TUK75, navDate))
        .willReturn(
            List.of(allocation("IE00B4L5Y983", "0.70"), allocation("IE00MISSING1", "0.30")));
    given(fundPositionRepository.findByNavDateAndFundAndAccountType(navDate, TUK75, SECURITY))
        .willReturn(List.of());
    given(
            fundPositionRepository.sumMarketValueByFundAndAccountTypes(
                TUK75, navDate, List.of(SECURITY, CASH, RECEIVABLES, LIABILITY)))
        .willReturn(new BigDecimal("1000000"));
    given(fundPositionRepository.sumMarketValueByFundAndAccountTypes(TUK75, navDate, List.of(CASH)))
        .willReturn(new BigDecimal("50000"));
    given(positionPriceResolver.resolve(eq("IE00B4L5Y983"), eq(navDate), any(Instant.class)))
        .willReturn(Optional.of(resolvedPrice("102.00")));
    given(positionPriceResolver.resolve(eq("IE00B4L5Y983"), eq(previousDate), any(Instant.class)))
        .willReturn(Optional.of(resolvedPrice("100.00")));
    given(positionPriceResolver.resolve(eq("IE00MISSING1"), any(LocalDate.class), any()))
        .willReturn(Optional.empty());
  }

  private ModelPortfolioAllocation allocation(String isin, String weight) {
    return ModelPortfolioAllocation.builder()
        .fund(TUK75)
        .isin(isin)
        .weight(new BigDecimal(weight))
        .effectiveDate(LocalDate.of(2026, 1, 1))
        .build();
  }

  @AfterEach
  void detachServiceLogs() {
    serviceLogger().detachAppender(serviceLogs);
  }

  private static InstrumentReferenceService trackedInstruments() {
    return instrumentReferenceService(
        List.of(
            tracked("IE00BFG1TM61", "IE00BFG1TM61.EUFUND", "EQUITY_DM"),
            tracked("IE00BFNM3G45", "SGAS.XETRA", "EQUITY_DM"),
            tracked("IE00BKPTWY98", "IE00BKPTWY98.EUFUND", "EQUITY_EM"),
            tracked("IE00BMDBMY19", "ESGM.XETRA", "EQUITY_EM"),
            tracked("LU0826455353", "LU0826455353.EUFUND", "BOND_EURO"),
            tracked("LU0839970364", "LU0839970364.EUFUND", "BOND_GLOBAL"),
            tracked("IE00B4L5Y983", "EUNL.XETRA", null),
            tracked("IE00B4L5YC18", "EUNM.XETRA", null),
            tracked("IE00B3DKXQ41", "EUN4.XETRA", null),
            tracked("IE00BDBRDM35", "EUNA.XETRA", null)),
        List.of(
            new BenchmarkCategoryProxy(1L, "EQUITY_DM", "IE00B4L5Y983", null, "MSCI_WORLD"),
            new BenchmarkCategoryProxy(2L, "EQUITY_EM", "IE00B4L5YC18", null, "MSCI_EM"),
            new BenchmarkCategoryProxy(3L, "BOND_EURO", "IE00B3DKXQ41", "IE00B3DKXQ41", null),
            new BenchmarkCategoryProxy(4L, "BOND_GLOBAL", "IE00BDBRDM35", "IE00BDBRDM35", null)));
  }

  private static InstrumentReference tracked(
      String isin, String eodhdTicker, String benchmarkCategory) {
    return anInstrument()
        .isin(isin)
        .displayName(isin)
        .eodhdTicker(eodhdTicker)
        .benchmarkCategory(benchmarkCategory)
        .active(true)
        .build();
  }

  private static Logger serviceLogger() {
    return (Logger) LoggerFactory.getLogger(TrackingDifferenceService.class);
  }

  private void chargeEveryFeeToTheFund() {
    for (TulevaFund fund : TulevaFund.values()) {
      for (FeeType feeType : FeeType.values()) {
        lenient()
            .when(feeChargedToFundPolicy.resolverFor(fund, feeType))
            .thenReturn(policy(fund, feeType, true));
      }
    }
  }

  private FeeChargedToFundPolicy.Resolver policy(
      TulevaFund fund, FeeType feeType, boolean chargedToFund) {
    return new FeeChargedToFundPolicy.Resolver(
        fund,
        feeType,
        List.of(new FeeChargedToFundPolicy.Policy(chargedToFund, fund.getInceptionDate(), null)));
  }

  private FeeChargedToFundPolicy.Resolver depotPolicyWithAGapAfter(
      LocalDate lastChargedDay, LocalDate resumesOn) {
    return new FeeChargedToFundPolicy.Resolver(
        TUK75,
        FeeType.DEPOT,
        List.of(
            new FeeChargedToFundPolicy.Policy(true, TUK75.getInceptionDate(), lastChargedDay),
            new FeeChargedToFundPolicy.Policy(true, resumesOn, null)));
  }

  @Test
  void calculatesModelPortfolioTrackingDifference() {
    setupFundData(TUK75);

    var results = service.runChecksAsOf(CHECK_DATE);

    var modelResult = results.stream().filter(r -> r.checkType() == MODEL_PORTFOLIO).findFirst();
    assertThat(modelResult).isPresent();
    assertThat(modelResult.get().fund()).isEqualTo(TUK75);
    assertThat(modelResult.get().fundReturn()).isEqualByComparingTo(new BigDecimal("0.01"));
    assertThat(modelResult.get().benchmarkReturn()).isEqualByComparingTo(new BigDecimal("0.02"));
    verify(eventRepository).save(any(TrackingDifferenceEvent.class));
  }

  @Test
  void modelPortfolioWeightDeviationUsesSecuritiesOnlyBasisSoCashIsNotDoubleCounted() {
    // 950k single security (100% of the securities sleeve), 50k cash, model weight 1.0.
    // The security tracks the model perfectly, so the weight-deviation contribution must be 0
    // even though cash dilutes the holding to 95% of total NAV. The cash effect is attributed
    // once, via cashDrag — not embedded again in the per-instrument deviation.
    setupFundData(TUK75);
    given(fundPositionRepository.findByNavDateAndFundAndAccountType(PREVIOUS_DATE, TUK75, SECURITY))
        .willReturn(List.of(securityPosition(PREVIOUS_DATE, "IE00B4L5Y983", "950000")));

    var results = service.runChecksAsOf(CHECK_DATE);

    var model =
        results.stream().filter(r -> r.checkType() == MODEL_PORTFOLIO).findFirst().orElseThrow();
    var attr = model.securityAttributions().getFirst();
    assertThat(attr.actualWeight()).isEqualByComparingTo(BigDecimal.ONE);
    assertThat(attr.weightDifference()).isEqualByComparingTo(ZERO);
    assertThat(attr.contribution()).isEqualByComparingTo(ZERO);
    // cashDrag = -cashWeight * modelReturn = -0.05 * 0.02
    assertThat(model.cashDrag()).isEqualByComparingTo(new BigDecimal("-0.001"));
  }

  @Test
  void multiSecurityActualWeightsSumToOneAndDeviationsToZeroOnSecuritiesOnlyBasis() {
    // Two securities (60/40) that match the model on the securities sleeve, plus cash. On the
    // securities-only basis the actual weights must sum to 1 and the weight deviations to ~0,
    // so the per-instrument contributions are ~0 and cash is attributed once, via cashDrag —
    // proving the no-double-count property holds with multiple holdings.
    skipOtherFunds(TUK75);

    given(fundNavQueryService.findLatestNavPerUnit(TUK75.getCode(), CHECK_DATE))
        .willReturn(Optional.of(new BigDecimal("10.10")));
    given(fundNavQueryService.findLatestNavPerUnit(TUK75.getCode(), PREVIOUS_DATE))
        .willReturn(Optional.of(new BigDecimal("10.00")));

    var isinA = "IE00AAA";
    var isinB = "IE00BBB";
    given(modelPortfolioAllocationRepository.findLatestByFundAsOf(TUK75, CHECK_DATE))
        .willReturn(
            List.of(
                ModelPortfolioAllocation.builder()
                    .fund(TUK75)
                    .isin(isinA)
                    .weight(new BigDecimal("0.60"))
                    .effectiveDate(LocalDate.of(2026, 1, 1))
                    .build(),
                ModelPortfolioAllocation.builder()
                    .fund(TUK75)
                    .isin(isinB)
                    .weight(new BigDecimal("0.40"))
                    .effectiveDate(LocalDate.of(2026, 1, 1))
                    .build()));

    given(positionPriceResolver.resolve(eq(isinA), eq(CHECK_DATE), any(Instant.class)))
        .willReturn(Optional.of(resolvedPrice("102.00")));
    given(positionPriceResolver.resolve(eq(isinA), eq(PREVIOUS_DATE), any(Instant.class)))
        .willReturn(Optional.of(resolvedPrice("100.00")));
    given(positionPriceResolver.resolve(eq(isinB), eq(CHECK_DATE), any(Instant.class)))
        .willReturn(Optional.of(resolvedPrice("51.00")));
    given(positionPriceResolver.resolve(eq(isinB), eq(PREVIOUS_DATE), any(Instant.class)))
        .willReturn(Optional.of(resolvedPrice("50.00")));

    // 600k + 400k securities = 1,000,000 sleeve; 50k cash → 1,050,000 total NAV
    givenTheFundHeldAllDay(
        List.of(
            FundPosition.builder()
                .fund(TUK75)
                .navDate(CHECK_DATE)
                .accountType(SECURITY)
                .accountId(isinA)
                .marketValue(new BigDecimal("600000"))
                .build(),
            FundPosition.builder()
                .fund(TUK75)
                .navDate(CHECK_DATE)
                .accountType(SECURITY)
                .accountId(isinB)
                .marketValue(new BigDecimal("400000"))
                .build()));
    given(
            fundPositionRepository.sumMarketValueByFundAndAccountTypes(
                TUK75, CHECK_DATE, List.of(SECURITY, CASH, RECEIVABLES, LIABILITY)))
        .willReturn(new BigDecimal("1050000"));
    given(
            fundPositionRepository.sumMarketValueByFundAndAccountTypes(
                TUK75, CHECK_DATE, List.of(CASH)))
        .willReturn(new BigDecimal("50000"));
    given(eventRepository.findMostRecentEvents(eq(TUK75), any(), eq(CHECK_DATE), eq(2)))
        .willReturn(List.of());

    var results = service.runChecksAsOf(CHECK_DATE);

    var model =
        results.stream().filter(r -> r.checkType() == MODEL_PORTFOLIO).findFirst().orElseThrow();
    var attrs = model.securityAttributions();
    assertThat(attrs).hasSize(2);

    var weightSum = attrs.stream().map(a -> a.actualWeight()).reduce(ZERO, BigDecimal::add);
    var diffSum = attrs.stream().map(a -> a.weightDifference()).reduce(ZERO, BigDecimal::add);
    var contribSum = attrs.stream().map(a -> a.contribution()).reduce(ZERO, BigDecimal::add);
    assertThat(weightSum).isEqualByComparingTo(BigDecimal.ONE);
    assertThat(diffSum.abs()).isLessThan(new BigDecimal("0.000001"));
    assertThat(contribSum.abs()).isLessThan(new BigDecimal("0.000001"));
  }

  @Test
  void attributesEachSecurityAtTheWeightTheFundHeldWhenTheDayBegan() {
    skipOtherFunds(TUK75);
    var isinA = "IE00AAA";
    var isinB = "IE00BBB";
    given(fundNavQueryService.findLatestNavPerUnit(TUK75.getCode(), CHECK_DATE))
        .willReturn(Optional.of(new BigDecimal("10.00")));
    given(fundNavQueryService.findLatestNavPerUnit(TUK75.getCode(), PREVIOUS_DATE))
        .willReturn(Optional.of(new BigDecimal("10.00")));
    given(modelPortfolioAllocationRepository.findLatestByFundAsOf(TUK75, CHECK_DATE))
        .willReturn(
            List.of(
                ModelPortfolioAllocation.builder()
                    .fund(TUK75)
                    .isin(isinA)
                    .weight(new BigDecimal("0.50"))
                    .effectiveDate(LocalDate.of(2026, 1, 1))
                    .build(),
                ModelPortfolioAllocation.builder()
                    .fund(TUK75)
                    .isin(isinB)
                    .weight(new BigDecimal("0.50"))
                    .effectiveDate(LocalDate.of(2026, 1, 1))
                    .build()));
    given(positionPriceResolver.resolve(eq(isinA), eq(CHECK_DATE), any(Instant.class)))
        .willReturn(Optional.of(resolvedPrice("102.00")));
    given(positionPriceResolver.resolve(eq(isinA), eq(PREVIOUS_DATE), any(Instant.class)))
        .willReturn(Optional.of(resolvedPrice("100.00")));
    given(positionPriceResolver.resolve(eq(isinB), eq(CHECK_DATE), any(Instant.class)))
        .willReturn(Optional.of(resolvedPrice("98.00")));
    given(positionPriceResolver.resolve(eq(isinB), eq(PREVIOUS_DATE), any(Instant.class)))
        .willReturn(Optional.of(resolvedPrice("100.00")));
    given(fundPositionRepository.findByNavDateAndFundAndAccountType(PREVIOUS_DATE, TUK75, SECURITY))
        .willReturn(
            List.of(
                securityPosition(PREVIOUS_DATE, isinA, "500000"),
                securityPosition(PREVIOUS_DATE, isinB, "500000")));
    given(fundPositionRepository.findByNavDateAndFundAndAccountType(CHECK_DATE, TUK75, SECURITY))
        .willReturn(
            List.of(
                securityPosition(CHECK_DATE, isinA, "510000"),
                securityPosition(CHECK_DATE, isinB, "490000")));
    given(
            fundPositionRepository.sumMarketValueByFundAndAccountTypes(
                TUK75, PREVIOUS_DATE, List.of(SECURITY, CASH, RECEIVABLES, LIABILITY)))
        .willReturn(new BigDecimal("1000000"));
    given(
            fundPositionRepository.sumMarketValueByFundAndAccountTypes(
                TUK75, CHECK_DATE, List.of(SECURITY, CASH, RECEIVABLES, LIABILITY)))
        .willReturn(new BigDecimal("1000000"));
    given(
            fundPositionRepository.sumMarketValueByFundAndAccountTypes(
                TUK75, CHECK_DATE, List.of(CASH)))
        .willReturn(ZERO);
    given(eventRepository.findMostRecentEvents(eq(TUK75), any(), eq(CHECK_DATE), eq(2)))
        .willReturn(List.of());

    var model =
        service.runChecksAsOf(CHECK_DATE).stream()
            .filter(r -> r.checkType() == MODEL_PORTFOLIO)
            .findFirst()
            .orElseThrow();

    assertThat(model.securityAttributions())
        .usingRecursiveFieldByFieldElementComparator(
            RecursiveComparisonConfiguration.builder()
                .withComparatorForType(BigDecimal::compareTo, BigDecimal.class)
                .build())
        .containsExactlyInAnyOrder(
            new SecurityAttribution(
                isinA,
                new BigDecimal("0.50"),
                new BigDecimal("0.50"),
                ZERO,
                new BigDecimal("0.02"),
                null,
                ZERO,
                List.of()),
            new SecurityAttribution(
                isinB,
                new BigDecimal("0.50"),
                new BigDecimal("0.50"),
                ZERO,
                new BigDecimal("-0.02"),
                null,
                ZERO,
                List.of()));
    assertThat(model.residual()).isEqualByComparingTo(ZERO);
  }

  @Test
  void navFlowSurfacesTheCashLeftBehindWhenARedemptionPayoutIsNotBooked() {
    // The 2026-09-01 PEVA/RAVA shape: units are cancelled for the RAVA payout but the payout
    // liability is never booked, so net assets stay put while units drop and NAV/unit jumps.
    var isin = "IE00A";
    given(fundNavQueryService.findLatestNavDateOnOrBefore(TUK75.getCode(), CHECK_DATE))
        .willReturn(Optional.of(CHECK_DATE));
    given(fundNavQueryService.findLatestNavPerUnit(TUK75.getCode(), CHECK_DATE))
        .willReturn(Optional.of(new BigDecimal("1.25")));
    given(fundNavQueryService.findLatestNavPerUnit(TUK75.getCode(), PREVIOUS_DATE))
        .willReturn(Optional.of(new BigDecimal("1.00")));
    given(modelPortfolioAllocationRepository.findLatestByFundAsOf(TUK75, CHECK_DATE))
        .willReturn(
            List.of(
                ModelPortfolioAllocation.builder()
                    .fund(TUK75)
                    .isin(isin)
                    .weight(BigDecimal.ONE)
                    .effectiveDate(LocalDate.of(2026, 1, 1))
                    .build()));
    given(positionPriceResolver.resolve(eq(isin), eq(CHECK_DATE), any(Instant.class)))
        .willReturn(Optional.of(resolvedPrice("100.00")));
    given(positionPriceResolver.resolve(eq(isin), eq(PREVIOUS_DATE), any(Instant.class)))
        .willReturn(Optional.of(resolvedPrice("100.00")));
    given(fundPositionRepository.findByNavDateAndFundAndAccountType(CHECK_DATE, TUK75, SECURITY))
        .willReturn(List.of(securityPosition(CHECK_DATE, isin, "1000000")));
    given(fundPositionRepository.findByNavDateAndFundAndAccountType(PREVIOUS_DATE, TUK75, SECURITY))
        .willReturn(List.of(securityPosition(PREVIOUS_DATE, isin, "1000000")));
    given(
            fundPositionRepository.sumMarketValueByFundAndAccountTypes(
                TUK75, CHECK_DATE, List.of(SECURITY, CASH, RECEIVABLES, LIABILITY)))
        .willReturn(new BigDecimal("1000000"));
    given(
            fundPositionRepository.sumMarketValueByFundAndAccountTypes(
                TUK75, PREVIOUS_DATE, List.of(SECURITY, CASH, RECEIVABLES, LIABILITY)))
        .willReturn(new BigDecimal("1000000"));
    given(
            fundPositionRepository.sumMarketValueByFundAndAccountTypes(
                TUK75, CHECK_DATE, List.of(CASH)))
        .willReturn(ZERO);
    given(fundPositionRepository.findByNavDateAndFundAndAccountType(CHECK_DATE, TUK75, UNITS))
        .willReturn(List.of(unitsPosition(CHECK_DATE, "800000")));
    given(fundPositionRepository.findByNavDateAndFundAndAccountType(PREVIOUS_DATE, TUK75, UNITS))
        .willReturn(List.of(unitsPosition(PREVIOUS_DATE, "1000000")));

    var results = service.runChecksAsOf(CHECK_DATE);

    var model =
        results.stream().filter(r -> r.checkType() == MODEL_PORTFOLIO).findFirst().orElseThrow();
    var flow = model.navFlow();
    assertThat(flow).isNotNull();
    assertThat(flow.marketPnl()).isEqualByComparingTo(ZERO);
    assertThat(flow.unitsChange()).isEqualByComparingTo(new BigDecimal("-200000"));
    assertThat(flow.unitFlow()).isEqualByComparingTo(new BigDecimal("-250000"));
    assertThat(flow.unexplained()).isEqualByComparingTo(new BigDecimal("250000"));
    assertThat(model.navResidual()).isEqualByComparingTo(new BigDecimal("0.25"));
  }

  private void givenTheFundHeldAllDay(List<FundPosition> positions) {
    given(fundPositionRepository.findByNavDateAndFundAndAccountType(CHECK_DATE, TUK75, SECURITY))
        .willReturn(positions);
    given(fundPositionRepository.findByNavDateAndFundAndAccountType(PREVIOUS_DATE, TUK75, SECURITY))
        .willReturn(positions);
  }

  private FundPosition securityPosition(LocalDate navDate, String isin, String marketValue) {
    return FundPosition.builder()
        .fund(TUK75)
        .navDate(navDate)
        .accountType(SECURITY)
        .accountId(isin)
        .marketValue(new BigDecimal(marketValue))
        .build();
  }

  private FundPosition unitsPosition(LocalDate navDate, String quantity) {
    return FundPosition.builder()
        .fund(TUK75)
        .navDate(navDate)
        .accountType(UNITS)
        .quantity(new BigDecimal(quantity))
        .build();
  }

  @Test
  void modelSwitchTradeDayBreachesTdButNavResidualWithinLimits() {
    // Reproduces the TUK75 2026-06-22 incident: the model already counts a freshly bought
    // instrument (+0.81%) while the fund still held its begin-of-day portfolio (+0.23%) intraday
    // and traded MOC. The fund-vs-model TD breaches, but the realised NAV matches the begin-of-day
    // holdings, so navResidual ~0 and the NAV gate must not block.
    setupTradeDayScenario();

    var results = service.runChecksAsOf(CHECK_DATE);

    var model =
        results.stream().filter(r -> r.checkType() == MODEL_PORTFOLIO).findFirst().orElseThrow();
    assertThat(model.trackingDifference()).isEqualByComparingTo(new BigDecimal("-0.0058"));
    assertThat(model.breach()).isTrue();
    assertThat(model.navResidual()).isEqualByComparingTo(BigDecimal.ZERO);
    assertThat(model.navResidualBreach()).isFalse();
    // Begin-of-day holdings are anchored on the previous FUND NAV date (previousWorkingDay), never
    // a
    // later custodian/instrument date.
    verify(fundPositionRepository)
        .findByNavDateAndFundAndAccountType(PREVIOUS_DATE, TUK75, SECURITY);
  }

  @Test
  void navResidualSkippedWhenBeginningOfDayHoldingsUnavailable() {
    setupTradeDayScenario();
    // No begin-of-day snapshot for the previous fund NAV date.
    given(fundPositionRepository.findByNavDateAndFundAndAccountType(PREVIOUS_DATE, TUK75, SECURITY))
        .willReturn(List.of());
    given(
            fundPositionRepository.sumMarketValueByFundAndAccountTypes(
                TUK75, PREVIOUS_DATE, List.of(SECURITY, CASH, RECEIVABLES, LIABILITY)))
        .willReturn(ZERO);

    var results = service.runChecksAsOf(CHECK_DATE);

    var model =
        results.stream().filter(r -> r.checkType() == MODEL_PORTFOLIO).findFirst().orElseThrow();
    assertThat(model.breach()).isTrue(); // fund-vs-model TD still computed
    assertThat(model.navResidualBreach()).isFalse(); // fail soft: gate not blocked
  }

  @Test
  void beginningOfDayHoldingsAnchorOnPreviousWorkingDayAcrossWeekend() {
    // checkDate is a Monday; the previous fund NAV date is the Friday before. Begin-of-day
    // holdings,
    // NAV and prices must anchor on that Friday — never the intervening weekend (which a custodian
    // "latest snapshot" lookup could wrongly pick up).
    var monday = LocalDate.of(2026, 4, 13);
    var friday = LocalDate.of(2026, 4, 10);
    var saturday = LocalDate.of(2026, 4, 11);
    var sunday = LocalDate.of(2026, 4, 12);
    var isin = "IE00HELD";

    given(fundNavQueryService.findLatestNavDateOnOrBefore(TUK75.getCode(), monday))
        .willReturn(Optional.of(monday));
    for (var f : TulevaFund.values()) {
      if (f != TUK75) {
        given(fundNavQueryService.findLatestNavDateOnOrBefore(f.getCode(), monday))
            .willReturn(Optional.empty());
      }
    }
    given(fundNavQueryService.findLatestNavPerUnit(TUK75.getCode(), monday))
        .willReturn(Optional.of(new BigDecimal("10.02")));
    given(fundNavQueryService.findLatestNavPerUnit(TUK75.getCode(), friday))
        .willReturn(Optional.of(new BigDecimal("10.00")));

    given(modelPortfolioAllocationRepository.findLatestByFundAsOf(TUK75, monday))
        .willReturn(
            List.of(
                ModelPortfolioAllocation.builder()
                    .fund(TUK75)
                    .isin(isin)
                    .weight(new BigDecimal("1.00"))
                    .effectiveDate(LocalDate.of(2026, 1, 1))
                    .build()));
    given(positionPriceResolver.resolve(eq(isin), eq(monday), any(Instant.class)))
        .willReturn(Optional.of(resolvedPrice("100.20")));
    given(positionPriceResolver.resolve(eq(isin), eq(friday), any(Instant.class)))
        .willReturn(Optional.of(resolvedPrice("100.00")));

    given(fundPositionRepository.findByNavDateAndFundAndAccountType(monday, TUK75, SECURITY))
        .willReturn(List.of(positionFor(isin, monday)));
    given(fundPositionRepository.findByNavDateAndFundAndAccountType(friday, TUK75, SECURITY))
        .willReturn(List.of(positionFor(isin, friday)));
    given(
            fundPositionRepository.sumMarketValueByFundAndAccountTypes(
                TUK75, monday, List.of(SECURITY, CASH, RECEIVABLES, LIABILITY)))
        .willReturn(new BigDecimal("1000000"));
    given(fundPositionRepository.sumMarketValueByFundAndAccountTypes(TUK75, monday, List.of(CASH)))
        .willReturn(ZERO);
    given(
            fundPositionRepository.sumMarketValueByFundAndAccountTypes(
                TUK75, friday, List.of(SECURITY, CASH, RECEIVABLES, LIABILITY)))
        .willReturn(new BigDecimal("1000000"));
    lenient()
        .when(eventRepository.findMostRecentEvents(eq(TUK75), any(), eq(monday), eq(10)))
        .thenReturn(List.of());

    var results = service.runChecksAsOf(monday);

    var model =
        results.stream().filter(r -> r.checkType() == MODEL_PORTFOLIO).findFirst().orElseThrow();
    assertThat(model.bodImpliedFundReturn()).isEqualByComparingTo(new BigDecimal("0.002"));
    assertThat(model.navResidualBreach()).isFalse();
    // Anchored on Friday, never the weekend.
    verify(fundPositionRepository).findByNavDateAndFundAndAccountType(friday, TUK75, SECURITY);
    verify(fundPositionRepository, never())
        .findByNavDateAndFundAndAccountType(saturday, TUK75, SECURITY);
    verify(fundPositionRepository, never())
        .findByNavDateAndFundAndAccountType(sunday, TUK75, SECURITY);
  }

  @Test
  void feeDragUsesActualAccrualsCoveringManagementAndDepot() {
    setupFundData(TUK75);
    given(feeAccrualRepository.findByFundAndDateRange(TUK75, CHECK_DATE, CHECK_DATE))
        .willReturn(
            List.of(
                accrual(FeeType.MANAGEMENT, CHECK_DATE, new BigDecimal("9.00")),
                accrual(FeeType.DEPOT, CHECK_DATE, new BigDecimal("3.00"))));

    var results = service.runChecksAsOf(CHECK_DATE);

    var model =
        results.stream().filter(r -> r.checkType() == MODEL_PORTFOLIO).findFirst().orElseThrow();
    assertThat(model.feeDrag()).isEqualByComparingTo(new BigDecimal("-0.000012"));
  }

  @Test
  void feeDragSpansEveryCalendarDaySincePreviousNavDate() {
    var monday = LocalDate.of(2026, 4, 13);
    var saturday = LocalDate.of(2026, 4, 11);
    setupFundDataForMonday(monday);
    given(feeAccrualRepository.findByFundAndDateRange(TUK75, saturday, monday))
        .willReturn(
            List.of(
                accrual(FeeType.MANAGEMENT, saturday, new BigDecimal("9.00")),
                accrual(FeeType.MANAGEMENT, saturday.plusDays(1), new BigDecimal("9.00")),
                accrual(FeeType.MANAGEMENT, monday, new BigDecimal("9.00"))));

    var results = service.runChecksAsOf(monday);

    var model =
        results.stream().filter(r -> r.checkType() == MODEL_PORTFOLIO).findFirst().orElseThrow();
    assertThat(model.feeDrag()).isEqualByComparingTo(new BigDecimal("-0.000027"));
    verify(feeAccrualRepository).findByFundAndDateRange(TUK75, saturday, monday);
  }

  @Test
  void feeDragExcludesAFeeTheFundIsNotCharged() {
    setupFundData(TUK75);
    given(feeChargedToFundPolicy.resolverFor(TUK75, FeeType.DEPOT))
        .willReturn(policy(TUK75, FeeType.DEPOT, false));
    given(feeAccrualRepository.findByFundAndDateRange(TUK75, CHECK_DATE, CHECK_DATE))
        .willReturn(
            List.of(
                accrual(FeeType.MANAGEMENT, CHECK_DATE, new BigDecimal("9.00")),
                accrual(FeeType.DEPOT, CHECK_DATE, new BigDecimal("3.00"))));

    var results = service.runChecksAsOf(CHECK_DATE);

    var model =
        results.stream().filter(r -> r.checkType() == MODEL_PORTFOLIO).findFirst().orElseThrow();
    assertThat(model.feeDrag()).isEqualByComparingTo(new BigDecimal("-0.000009"));
  }

  @Test
  void feeDragFollowsThePolicyInForceOnEachAccrualDate() {
    var monday = LocalDate.of(2026, 4, 13);
    var saturday = LocalDate.of(2026, 4, 11);
    var sunday = LocalDate.of(2026, 4, 12);
    setupFundDataForMonday(monday);
    given(feeChargedToFundPolicy.resolverFor(TUK75, FeeType.DEPOT))
        .willReturn(
            new FeeChargedToFundPolicy.Resolver(
                TUK75,
                FeeType.DEPOT,
                List.of(
                    new FeeChargedToFundPolicy.Policy(true, TUK75.getInceptionDate(), saturday),
                    new FeeChargedToFundPolicy.Policy(false, sunday, null))));
    given(feeAccrualRepository.findByFundAndDateRange(TUK75, saturday, monday))
        .willReturn(
            List.of(
                accrual(FeeType.DEPOT, saturday, new BigDecimal("3.00")),
                accrual(FeeType.DEPOT, sunday, new BigDecimal("3.00")),
                accrual(FeeType.DEPOT, monday, new BigDecimal("3.00"))));

    var results = service.runChecksAsOf(monday);

    var model =
        results.stream().filter(r -> r.checkType() == MODEL_PORTFOLIO).findFirst().orElseThrow();
    assertThat(model.feeDrag()).isEqualByComparingTo(new BigDecimal("-0.000003"));
  }

  @Test
  void feeDragIsMeasuredAgainstThePreviousNavDatesTotal() {
    setupFundData(TUK75);
    given(
            fundPositionRepository.sumMarketValueByFundAndAccountTypes(
                TUK75, PREVIOUS_DATE, List.of(SECURITY, CASH, RECEIVABLES, LIABILITY)))
        .willReturn(new BigDecimal("900000"));
    given(feeAccrualRepository.findByFundAndDateRange(TUK75, CHECK_DATE, CHECK_DATE))
        .willReturn(List.of(accrual(FeeType.MANAGEMENT, CHECK_DATE, new BigDecimal("9.00"))));

    var results = service.runChecksAsOf(CHECK_DATE);

    var model =
        results.stream().filter(r -> r.checkType() == MODEL_PORTFOLIO).findFirst().orElseThrow();
    assertThat(model.feeDrag()).isEqualByComparingTo(new BigDecimal("-0.000010"));
  }

  @Test
  void feeDragIsZeroWhenTheWindowHasNoAccrualsAtAll() {
    setupFundData(TUK75);
    given(feeAccrualRepository.findByFundAndDateRange(TUK75, CHECK_DATE, CHECK_DATE))
        .willReturn(List.of());

    var results = service.runChecksAsOf(CHECK_DATE);

    var model =
        results.stream().filter(r -> r.checkType() == MODEL_PORTFOLIO).findFirst().orElseThrow();
    assertThat(model.feeDrag()).isEqualByComparingTo(BigDecimal.ZERO);
  }

  @Test
  void aFeeTypeCoveringEveryDayDoesNotMaskAnotherFeeTypesMissingAccrualDay() {
    var monday = LocalDate.of(2026, 4, 13);
    var saturday = LocalDate.of(2026, 4, 11);
    var sunday = LocalDate.of(2026, 4, 12);
    setupFundDataForMonday(monday);
    given(feeAccrualRepository.findByFundAndDateRange(TUK75, saturday, monday))
        .willReturn(
            List.of(
                accrual(FeeType.DEPOT, saturday, new BigDecimal("1.00")),
                accrual(FeeType.DEPOT, sunday, new BigDecimal("1.00")),
                accrual(FeeType.DEPOT, monday, new BigDecimal("1.00")),
                accrual(FeeType.MANAGEMENT, saturday, new BigDecimal("9.00")),
                accrual(FeeType.MANAGEMENT, monday, new BigDecimal("9.00"))));

    service.runChecksAsOf(monday);

    assertThat(serviceLogs.list)
        .filteredOn(event -> event.getLevel() == Level.WARN)
        .anyMatch(event -> asList(event.getArgumentArray()).contains(FeeType.MANAGEMENT))
        .noneMatch(event -> asList(event.getArgumentArray()).contains(FeeType.DEPOT));
  }

  @Test
  void aFeeTypeChargedOnOnlyPartOfTheWindowByPolicyIsNotAnIncompleteAccrual() {
    var monday = LocalDate.of(2026, 4, 13);
    var saturday = LocalDate.of(2026, 4, 11);
    var sunday = LocalDate.of(2026, 4, 12);
    setupFundDataForMonday(monday);
    given(feeChargedToFundPolicy.resolverFor(TUK75, FeeType.DEPOT))
        .willReturn(
            new FeeChargedToFundPolicy.Resolver(
                TUK75,
                FeeType.DEPOT,
                List.of(
                    new FeeChargedToFundPolicy.Policy(true, TUK75.getInceptionDate(), saturday),
                    new FeeChargedToFundPolicy.Policy(false, sunday, null))));
    given(feeAccrualRepository.findByFundAndDateRange(TUK75, saturday, monday))
        .willReturn(
            List.of(
                accrual(FeeType.DEPOT, saturday, new BigDecimal("3.00")),
                accrual(FeeType.DEPOT, sunday, new BigDecimal("3.00")),
                accrual(FeeType.DEPOT, monday, new BigDecimal("3.00")),
                accrual(FeeType.MANAGEMENT, saturday, new BigDecimal("9.00")),
                accrual(FeeType.MANAGEMENT, sunday, new BigDecimal("9.00")),
                accrual(FeeType.MANAGEMENT, monday, new BigDecimal("9.00"))));

    service.runChecksAsOf(monday);

    assertThat(serviceLogs.list)
        .filteredOn(event -> event.getLevel() == Level.WARN)
        .noneMatch(event -> asList(event.getArgumentArray()).contains(FeeType.DEPOT))
        .noneMatch(event -> asList(event.getArgumentArray()).contains(FeeType.MANAGEMENT));
  }

  @Test
  void aFeePolicyGapOnAnAccrualDateFailsTheFeeDragCalculation() {
    var monday = LocalDate.of(2026, 4, 13);
    var saturday = LocalDate.of(2026, 4, 11);
    var sunday = LocalDate.of(2026, 4, 12);
    setupFundDataForMonday(monday);
    given(feeChargedToFundPolicy.resolverFor(TUK75, FeeType.DEPOT))
        .willReturn(depotPolicyWithAGapAfter(saturday, monday));
    given(feeAccrualRepository.findByFundAndDateRange(TUK75, saturday, monday))
        .willReturn(
            List.of(
                accrual(FeeType.DEPOT, saturday, new BigDecimal("3.00")),
                accrual(FeeType.DEPOT, sunday, new BigDecimal("3.00")),
                accrual(FeeType.DEPOT, monday, new BigDecimal("3.00"))));

    assertThatThrownBy(() -> service.runChecksAsOf(monday))
        .isInstanceOf(IllegalStateException.class);
  }

  @Test
  void aFeePolicyGapOnADayWithNoAccrualIsReportedByTheCoverageWarningNotThrown() {
    var monday = LocalDate.of(2026, 4, 13);
    var saturday = LocalDate.of(2026, 4, 11);
    var sunday = LocalDate.of(2026, 4, 12);
    setupFundDataForMonday(monday);
    given(feeChargedToFundPolicy.resolverFor(TUK75, FeeType.DEPOT))
        .willReturn(depotPolicyWithAGapAfter(saturday, monday));
    given(feeAccrualRepository.findByFundAndDateRange(TUK75, saturday, monday))
        .willReturn(
            List.of(
                accrual(FeeType.DEPOT, saturday, new BigDecimal("3.00")),
                accrual(FeeType.DEPOT, monday, new BigDecimal("3.00"))));

    var results = service.runChecksAsOf(monday);

    assertThat(results).isNotEmpty();
    assertThat(serviceLogs.list)
        .filteredOn(event -> event.getLevel() == Level.WARN)
        .anyMatch(
            event -> asList(event.getArgumentArray()).containsAll(List.of(FeeType.DEPOT, sunday)));
  }

  @Test
  void aFeeTypeWithNoAccrualAtAllIsReportedAsUncoveredNotSilentlySkipped() {
    var monday = LocalDate.of(2026, 4, 13);
    var friday = LocalDate.of(2026, 4, 10);
    var saturday = LocalDate.of(2026, 4, 11);
    var sunday = LocalDate.of(2026, 4, 12);
    setupFundDataForMonday(monday);
    given(feeAccrualRepository.findByFundAndDateRange(TUK75, saturday, monday))
        .willReturn(
            List.of(
                accrual(FeeType.DEPOT, saturday, new BigDecimal("3.00")),
                accrual(FeeType.DEPOT, sunday, new BigDecimal("3.00")),
                accrual(FeeType.DEPOT, monday, new BigDecimal("3.00"))));

    service.runChecksAsOf(monday);

    assertThat(serviceLogs.list)
        .filteredOn(event -> event.getLevel() == Level.WARN)
        .extracting(event -> asList(event.getArgumentArray()))
        .contains(List.of(TUK75, FeeType.MANAGEMENT, friday, monday, 3, 0));
  }

  @Test
  void aWindowWithNoAccrualsAtAllReportsEveryFeeTypeAsUncovered() {
    setupFundData(TUK75);
    given(feeAccrualRepository.findByFundAndDateRange(TUK75, CHECK_DATE, CHECK_DATE))
        .willReturn(List.of());

    service.runChecksAsOf(CHECK_DATE);

    assertThat(serviceLogs.list)
        .filteredOn(event -> event.getLevel() == Level.WARN)
        .extracting(event -> asList(event.getArgumentArray()))
        .contains(
            List.of(TUK75, FeeType.MANAGEMENT, PREVIOUS_DATE, CHECK_DATE, 1, 0),
            List.of(TUK75, FeeType.DEPOT, PREVIOUS_DATE, CHECK_DATE, 1, 0));
  }

  private void setupFundDataForMonday(LocalDate monday) {
    var friday = publicHolidays.previousWorkingDay(monday);
    var isin = "IE00B4L5Y983";

    given(fundNavQueryService.findLatestNavDateOnOrBefore(TUK75.getCode(), monday))
        .willReturn(Optional.of(monday));
    for (var f : TulevaFund.values()) {
      if (f != TUK75) {
        lenient()
            .when(fundNavQueryService.findLatestNavDateOnOrBefore(f.getCode(), monday))
            .thenReturn(Optional.empty());
      }
    }
    given(fundNavQueryService.findLatestNavPerUnit(TUK75.getCode(), monday))
        .willReturn(Optional.of(new BigDecimal("10.10")));
    given(fundNavQueryService.findLatestNavPerUnit(TUK75.getCode(), friday))
        .willReturn(Optional.of(new BigDecimal("10.00")));

    given(modelPortfolioAllocationRepository.findLatestByFundAsOf(TUK75, monday))
        .willReturn(
            List.of(
                ModelPortfolioAllocation.builder()
                    .fund(TUK75)
                    .isin(isin)
                    .weight(new BigDecimal("1.00"))
                    .effectiveDate(LocalDate.of(2026, 1, 1))
                    .build()));
    given(positionPriceResolver.resolve(eq(isin), eq(monday), any(Instant.class)))
        .willReturn(Optional.of(resolvedPrice("102.00")));
    given(positionPriceResolver.resolve(eq(isin), eq(friday), any(Instant.class)))
        .willReturn(Optional.of(resolvedPrice("100.00")));

    given(fundPositionRepository.findByNavDateAndFundAndAccountType(monday, TUK75, SECURITY))
        .willReturn(
            List.of(
                FundPosition.builder()
                    .fund(TUK75)
                    .navDate(monday)
                    .accountType(SECURITY)
                    .accountId(isin)
                    .marketValue(new BigDecimal("950000"))
                    .build()));
    given(
            fundPositionRepository.sumMarketValueByFundAndAccountTypes(
                TUK75, monday, List.of(SECURITY, CASH, RECEIVABLES, LIABILITY)))
        .willReturn(new BigDecimal("1000000"));
    given(
            fundPositionRepository.sumMarketValueByFundAndAccountTypes(
                TUK75, friday, List.of(SECURITY, CASH, RECEIVABLES, LIABILITY)))
        .willReturn(new BigDecimal("1000000"));
    given(fundPositionRepository.sumMarketValueByFundAndAccountTypes(TUK75, monday, List.of(CASH)))
        .willReturn(new BigDecimal("50000"));
    lenient()
        .when(eventRepository.findMostRecentEvents(eq(TUK75), any(), eq(monday), eq(10)))
        .thenReturn(List.of());
  }

  private FeeAccrual accrual(FeeType feeType, LocalDate date, BigDecimal amount) {
    return FeeAccrual.builder()
        .fund(TUK75)
        .feeType(feeType)
        .accrualDate(date)
        .dailyAmountGross(amount)
        .build();
  }

  @Test
  void navResidualSkippedWhenABeginningOfDayPriceIsMissing() {
    setupTradeDayScenario();
    // Begin-of-day snapshot is present, but a held instrument has no price on checkDate -> the
    // residual must not be computed on partial data; the gate is skipped.
    given(positionPriceResolver.resolve(eq("IE000OLD"), eq(CHECK_DATE), any(Instant.class)))
        .willReturn(Optional.empty());

    var results = service.runChecksAsOf(CHECK_DATE);

    var model =
        results.stream().filter(r -> r.checkType() == MODEL_PORTFOLIO).findFirst().orElseThrow();
    assertThat(model.breach()).isTrue();
    assertThat(model.navResidualBreach()).isFalse();
    assertThat(model.bodImpliedFundReturn()).isNull();
  }

  @Test
  void navResidualSkippedWhenBeginningOfDayPositionHasNoIsin() {
    setupTradeDayScenario();
    // Malformed snapshot: a non-zero securities position with no ISIN cannot be priced, so the
    // sleeve weights would not sum to 1 — the gate must be skipped, not computed on partial data.
    given(fundPositionRepository.findByNavDateAndFundAndAccountType(PREVIOUS_DATE, TUK75, SECURITY))
        .willReturn(
            List.of(
                FundPosition.builder()
                    .fund(TUK75)
                    .navDate(PREVIOUS_DATE)
                    .accountType(SECURITY)
                    .accountId(null)
                    .marketValue(new BigDecimal("1000000"))
                    .build()));

    var results = service.runChecksAsOf(CHECK_DATE);

    var model =
        results.stream().filter(r -> r.checkType() == MODEL_PORTFOLIO).findFirst().orElseThrow();
    assertThat(model.breach()).isTrue();
    assertThat(model.navResidualBreach()).isFalse();
    assertThat(model.bodImpliedFundReturn()).isNull();
  }

  @Test
  void calculatesBenchmarkTrackingDifference() {
    setupFundData(TUK75);
    setupBenchmarkData("MSCI_ACWI");

    var results = service.runChecksAsOf(CHECK_DATE);

    var bmResult = results.stream().filter(r -> r.checkType() == BENCHMARK).findFirst();
    assertThat(bmResult).isPresent();
    assertThat(bmResult.get().fund()).isEqualTo(TUK75);
    assertThat(bmResult.get().securityAttributions()).isEmpty();
    verify(eventRepository).save(argThat(e -> e.getCheckType() == BENCHMARK));
  }

  @Test
  void aZeroBenchmarkValueYesterdayProducesNoBenchmarkCheckRatherThanADivideByZero() {
    setupFundData(TUK75);
    given(fundValueProvider.getLatestValue("MSCI_ACWI", CHECK_DATE))
        .willReturn(Optional.of(fundValue("1010.00")));
    given(fundValueProvider.getLatestValue("MSCI_ACWI", PREVIOUS_DATE))
        .willReturn(Optional.of(fundValue("0.00", PREVIOUS_DATE)));

    var results = service.runChecksAsOf(CHECK_DATE);

    // Same rule as a zero anchor price on a holding: nothing can be divided by it, so there is no
    // benchmark return to report and the check must be absent rather than wrong.
    assertThat(results).noneMatch(r -> r.checkType() == BENCHMARK);
  }

  @Test
  void benchmarkNonBreachSetsZeroCompoundedReturns() {
    setupFundData(TUK75);

    // Fund return = (10.10 - 10.00) / 10.00 = 0.01
    // Benchmark return ≈ 0.01, so TD ≈ 0 → non-breach
    given(fundValueProvider.getLatestValue("MSCI_ACWI", CHECK_DATE))
        .willReturn(Optional.of(fundValue("1010.00")));
    given(fundValueProvider.getLatestValue("MSCI_ACWI", PREVIOUS_DATE))
        .willReturn(Optional.of(fundValue("1000.00", PREVIOUS_DATE)));

    var results = service.runChecksAsOf(CHECK_DATE);

    var bmResult = results.stream().filter(r -> r.checkType() == BENCHMARK).findFirst();
    assertThat(bmResult).isPresent();
    assertThat(bmResult.get().breach()).isFalse();
    assertThat(bmResult.get().consecutiveBreachDays()).isEqualTo(0);
    assertThat(bmResult.get().compoundedFundReturn()).isEqualByComparingTo(BigDecimal.ZERO);
  }

  @Test
  void benchmarkCheckForTuk00UsesComponentConfig() {
    skipOtherFunds(TulevaFund.TUK00);

    given(fundNavQueryService.findLatestNavPerUnit(TulevaFund.TUK00.getCode(), CHECK_DATE))
        .willReturn(Optional.of(new BigDecimal("10.10")));
    given(fundNavQueryService.findLatestNavPerUnit(TulevaFund.TUK00.getCode(), PREVIOUS_DATE))
        .willReturn(Optional.of(new BigDecimal("10.00")));

    var allocation =
        ModelPortfolioAllocation.builder()
            .fund(TulevaFund.TUK00)
            .isin("LU0826455353")
            .weight(new BigDecimal("1.00"))
            .effectiveDate(LocalDate.of(2026, 1, 1))
            .build();
    given(modelPortfolioAllocationRepository.findLatestByFundAsOf(TulevaFund.TUK00, CHECK_DATE))
        .willReturn(List.of(allocation));
    given(modelPortfolioAllocationRepository.findPreviousByFundAsOf(TulevaFund.TUK00, CHECK_DATE))
        .willReturn(List.of());

    given(positionPriceResolver.resolve(eq("LU0826455353"), eq(CHECK_DATE), any(Instant.class)))
        .willReturn(Optional.of(resolvedPrice("102.00")));
    given(positionPriceResolver.resolve(eq("LU0826455353"), eq(PREVIOUS_DATE), any(Instant.class)))
        .willReturn(Optional.of(resolvedPrice("100.00")));

    var position =
        FundPosition.builder()
            .fund(TulevaFund.TUK00)
            .navDate(CHECK_DATE)
            .accountType(SECURITY)
            .accountId("LU0826455353")
            .marketValue(new BigDecimal("1000000"))
            .build();
    given(
            fundPositionRepository.findByNavDateAndFundAndAccountType(
                CHECK_DATE, TulevaFund.TUK00, SECURITY))
        .willReturn(List.of(position));
    given(
            fundPositionRepository.sumMarketValueByFundAndAccountTypes(
                TulevaFund.TUK00, CHECK_DATE, List.of(SECURITY, CASH, RECEIVABLES, LIABILITY)))
        .willReturn(new BigDecimal("1000000"));
    given(
            fundPositionRepository.sumMarketValueByFundAndAccountTypes(
                TulevaFund.TUK00, CHECK_DATE, List.of(CASH)))
        .willReturn(BigDecimal.ZERO);

    lenient()
        .when(
            eventRepository.findMostRecentEvents(
                eq(TulevaFund.TUK00), any(), eq(CHECK_DATE), eq(10)))
        .thenReturn(List.of());

    // Component benchmark: two ISINs resolved via priorityPriceProvider
    given(priorityPriceProvider.resolve("LU0826455353", CHECK_DATE))
        .willReturn(Optional.of(feedPrice("51.00", CHECK_DATE)));
    given(priorityPriceProvider.resolve("LU0826455353", PREVIOUS_DATE))
        .willReturn(Optional.of(feedPrice("50.00", PREVIOUS_DATE)));
    given(priorityPriceProvider.resolve("LU0839970364", CHECK_DATE))
        .willReturn(Optional.of(feedPrice("41.00", CHECK_DATE)));
    given(priorityPriceProvider.resolve("LU0839970364", PREVIOUS_DATE))
        .willReturn(Optional.of(feedPrice("40.00", PREVIOUS_DATE)));

    var results = service.runChecksAsOf(CHECK_DATE);

    var bmResult = results.stream().filter(r -> r.checkType() == BENCHMARK).findFirst();
    assertThat(bmResult).isPresent();
    assertThat(bmResult.get().fund()).isEqualTo(TulevaFund.TUK00);
  }

  @Test
  void benchmarkBreachCompoundsReturnsAcrossConsecutiveDays() {
    setupFundData(TUK75);
    setupBenchmarkData("MSCI_ACWI");

    var priorBreach =
        TrackingDifferenceEvent.builder()
            .fund(TUK75)
            .checkDate(PREVIOUS_DATE)
            .checkType(BENCHMARK)
            .trackingDifference(new BigDecimal("0.0100"))
            .fundReturn(new BigDecimal("0.0200"))
            .benchmarkReturn(new BigDecimal("0.0100"))
            .breach(true)
            .consecutiveBreachDays(1)
            .result(Map.of())
            .createdAt(java.time.Instant.now())
            .build();
    lenient()
        .when(
            eventRepository.findMostRecentEvents(eq(TUK75), eq(BENCHMARK), eq(CHECK_DATE), eq(10)))
        .thenReturn(List.of(priorBreach));

    var results = service.runChecksAsOf(CHECK_DATE);

    var bmResult = results.stream().filter(r -> r.checkType() == BENCHMARK).findFirst();
    assertThat(bmResult).isPresent();
    if (bmResult.get().breach()) {
      assertThat(bmResult.get().consecutiveBreachDays()).isEqualTo(2);
      assertThat(bmResult.get().compoundedFundReturn()).isNotNull();
      assertThat(bmResult.get().compoundedBenchmarkReturn()).isNotNull();
    }
  }

  @Test
  void calculatesBenchmarkModelForEquityFund() {
    skipOtherFunds(TUK75);

    given(fundNavQueryService.findLatestNavPerUnit(TUK75.getCode(), CHECK_DATE))
        .willReturn(Optional.of(new BigDecimal("10.10")));
    given(fundNavQueryService.findLatestNavPerUnit(TUK75.getCode(), PREVIOUS_DATE))
        .willReturn(Optional.of(new BigDecimal("10.00")));

    var etfIsin = "IE00BFNM3G45";
    var allocation =
        ModelPortfolioAllocation.builder()
            .fund(TUK75)
            .isin(etfIsin)
            .weight(new BigDecimal("1.00"))
            .effectiveDate(LocalDate.of(2026, 1, 1))
            .build();
    given(modelPortfolioAllocationRepository.findLatestByFundAsOf(TUK75, CHECK_DATE))
        .willReturn(List.of(allocation));

    var todayPriceDate = CHECK_DATE;
    var previousPriceDate = PREVIOUS_DATE;
    given(positionPriceResolver.resolve(eq(etfIsin), eq(CHECK_DATE), any(Instant.class)))
        .willReturn(
            Optional.of(
                ResolvedPrice.builder()
                    .usedPrice(new BigDecimal("51.00"))
                    .validationStatus(ValidationStatus.OK)
                    .priceDate(todayPriceDate)
                    .build()));
    given(positionPriceResolver.resolve(eq(etfIsin), eq(PREVIOUS_DATE), any(Instant.class)))
        .willReturn(
            Optional.of(
                ResolvedPrice.builder()
                    .usedPrice(new BigDecimal("50.00"))
                    .validationStatus(ValidationStatus.OK)
                    .priceDate(previousPriceDate)
                    .build()));

    var position =
        FundPosition.builder()
            .fund(TUK75)
            .navDate(CHECK_DATE)
            .accountType(SECURITY)
            .accountId(etfIsin)
            .marketValue(new BigDecimal("950000"))
            .build();
    given(fundPositionRepository.findByNavDateAndFundAndAccountType(CHECK_DATE, TUK75, SECURITY))
        .willReturn(List.of(position));
    given(
            fundPositionRepository.sumMarketValueByFundAndAccountTypes(
                TUK75, CHECK_DATE, List.of(SECURITY, CASH, RECEIVABLES, LIABILITY)))
        .willReturn(new BigDecimal("1000000"));
    given(
            fundPositionRepository.sumMarketValueByFundAndAccountTypes(
                TUK75, CHECK_DATE, List.of(CASH)))
        .willReturn(new BigDecimal("50000"));
    given(eventRepository.findMostRecentEvents(eq(TUK75), any(), eq(CHECK_DATE), eq(10)))
        .willReturn(List.of());

    // IWDA.DE benchmark looked up on instrument's actual price dates
    given(priorityPriceProvider.resolve("IE00B4L5Y983", todayPriceDate))
        .willReturn(Optional.of(feedPrice("81.60", todayPriceDate)));
    given(priorityPriceProvider.resolve("IE00B4L5Y983", previousPriceDate))
        .willReturn(Optional.of(feedPrice("80.00", previousPriceDate)));

    var results = service.runChecksAsOf(CHECK_DATE);

    var bmModel = results.stream().filter(r -> r.checkType() == BENCHMARK_MODEL).findFirst();
    assertThat(bmModel).isPresent();
    assertThat(bmModel.get().fund()).isEqualTo(TUK75);
    // ETF return = 51/50 - 1 = 0.02, IWDA return = 81.6/80 - 1 = 0.02, TD ≈ 0
    assertThat(bmModel.get().trackingDifference().abs()).isLessThan(new BigDecimal("0.001"));

    var attributions = bmModel.get().securityAttributions();
    assertThat(attributions).hasSize(1);
    var attr = attributions.getFirst();
    assertThat(attr.isin()).isEqualTo(etfIsin);
    assertThat(attr.modelWeight()).isNull();
    // securities-only basis: the single holding is 100% of the securities sleeve
    assertThat(attr.actualWeight()).isEqualByComparingTo(BigDecimal.ONE);
    assertThat(attr.securityReturn()).isEqualByComparingTo(new BigDecimal("0.02"));
    assertThat(attr.benchmarkReturn()).isEqualByComparingTo(new BigDecimal("0.02"));
    assertThat(attr.contribution().abs()).isLessThan(new BigDecimal("0.001"));
    verify(eventRepository).save(argThat(e -> e.getCheckType() == BENCHMARK_MODEL));
  }

  @Test
  void calculatesBenchmarkModelForBondFund() {
    skipOtherFunds(TUK00);

    given(fundNavQueryService.findLatestNavPerUnit(TUK00.getCode(), CHECK_DATE))
        .willReturn(Optional.of(new BigDecimal("10.10")));
    given(fundNavQueryService.findLatestNavPerUnit(TUK00.getCode(), PREVIOUS_DATE))
        .willReturn(Optional.of(new BigDecimal("10.00")));

    var bondIsin = "LU0826455353";
    var allocation =
        ModelPortfolioAllocation.builder()
            .fund(TUK00)
            .isin(bondIsin)
            .weight(new BigDecimal("1.00"))
            .effectiveDate(LocalDate.of(2026, 1, 1))
            .build();
    given(modelPortfolioAllocationRepository.findLatestByFundAsOf(TUK00, CHECK_DATE))
        .willReturn(List.of(allocation));

    given(positionPriceResolver.resolve(eq(bondIsin), eq(CHECK_DATE), any(Instant.class)))
        .willReturn(
            Optional.of(
                ResolvedPrice.builder()
                    .usedPrice(new BigDecimal("116.00"))
                    .validationStatus(ValidationStatus.OK)
                    .priceDate(CHECK_DATE)
                    .build()));
    given(positionPriceResolver.resolve(eq(bondIsin), eq(PREVIOUS_DATE), any(Instant.class)))
        .willReturn(
            Optional.of(
                ResolvedPrice.builder()
                    .usedPrice(new BigDecimal("115.00"))
                    .validationStatus(ValidationStatus.OK)
                    .priceDate(PREVIOUS_DATE)
                    .build()));

    var position =
        FundPosition.builder()
            .fund(TUK00)
            .navDate(CHECK_DATE)
            .accountType(SECURITY)
            .accountId(bondIsin)
            .marketValue(new BigDecimal("950000"))
            .build();
    given(fundPositionRepository.findByNavDateAndFundAndAccountType(CHECK_DATE, TUK00, SECURITY))
        .willReturn(List.of(position));
    given(
            fundPositionRepository.sumMarketValueByFundAndAccountTypes(
                TUK00, CHECK_DATE, List.of(SECURITY, CASH, RECEIVABLES, LIABILITY)))
        .willReturn(new BigDecimal("1000000"));
    given(
            fundPositionRepository.sumMarketValueByFundAndAccountTypes(
                TUK00, CHECK_DATE, List.of(CASH)))
        .willReturn(new BigDecimal("50000"));
    given(eventRepository.findMostRecentEvents(eq(TUK00), any(), eq(CHECK_DATE), eq(10)))
        .willReturn(List.of());

    // IEAG.DE benchmark for Euro Aggregate bonds
    lenient()
        .when(priorityPriceProvider.resolve("IE00B3DKXQ41", CHECK_DATE))
        .thenReturn(Optional.of(feedPrice("105.30", CHECK_DATE)));
    lenient()
        .when(priorityPriceProvider.resolve("IE00B3DKXQ41", PREVIOUS_DATE))
        .thenReturn(Optional.of(feedPrice("105.00", PREVIOUS_DATE)));

    var results = service.runChecksAsOf(CHECK_DATE);

    var bmModel = results.stream().filter(r -> r.checkType() == BENCHMARK_MODEL).findFirst();
    assertThat(bmModel).isPresent();
    assertThat(bmModel.get().fund()).isEqualTo(TUK00);
  }

  @Test
  void calculatesBenchmarkModelForEmMutualFund() {
    skipOtherFunds(TUK75);

    given(fundNavQueryService.findLatestNavPerUnit(TUK75.getCode(), CHECK_DATE))
        .willReturn(Optional.of(new BigDecimal("10.10")));
    given(fundNavQueryService.findLatestNavPerUnit(TUK75.getCode(), PREVIOUS_DATE))
        .willReturn(Optional.of(new BigDecimal("10.00")));

    // EM mutual fund ISIN → should resolve to MSCI_EM
    var emIsin = "IE00BKPTWY98";
    var allocation =
        ModelPortfolioAllocation.builder()
            .fund(TUK75)
            .isin(emIsin)
            .weight(new BigDecimal("1.00"))
            .effectiveDate(LocalDate.of(2026, 1, 1))
            .build();
    given(modelPortfolioAllocationRepository.findLatestByFundAsOf(TUK75, CHECK_DATE))
        .willReturn(List.of(allocation));

    given(positionPriceResolver.resolve(eq(emIsin), eq(CHECK_DATE), any(Instant.class)))
        .willReturn(
            Optional.of(
                ResolvedPrice.builder()
                    .usedPrice(new BigDecimal("20.40"))
                    .validationStatus(ValidationStatus.OK)
                    .priceDate(CHECK_DATE)
                    .build()));
    given(positionPriceResolver.resolve(eq(emIsin), eq(PREVIOUS_DATE), any(Instant.class)))
        .willReturn(
            Optional.of(
                ResolvedPrice.builder()
                    .usedPrice(new BigDecimal("20.00"))
                    .validationStatus(ValidationStatus.OK)
                    .priceDate(PREVIOUS_DATE)
                    .build()));

    var position =
        FundPosition.builder()
            .fund(TUK75)
            .navDate(CHECK_DATE)
            .accountType(SECURITY)
            .accountId(emIsin)
            .marketValue(new BigDecimal("950000"))
            .build();
    given(fundPositionRepository.findByNavDateAndFundAndAccountType(CHECK_DATE, TUK75, SECURITY))
        .willReturn(List.of(position));
    given(
            fundPositionRepository.sumMarketValueByFundAndAccountTypes(
                TUK75, CHECK_DATE, List.of(SECURITY, CASH, RECEIVABLES, LIABILITY)))
        .willReturn(new BigDecimal("1000000"));
    given(
            fundPositionRepository.sumMarketValueByFundAndAccountTypes(
                TUK75, CHECK_DATE, List.of(CASH)))
        .willReturn(new BigDecimal("50000"));
    given(eventRepository.findMostRecentEvents(eq(TUK75), any(), eq(CHECK_DATE), eq(10)))
        .willReturn(List.of());

    // MSCI_EM benchmark for EM mutual fund
    given(fundValueProvider.getLatestValue("MSCI_EM", CHECK_DATE))
        .willReturn(Optional.of(fundValue("500.00")));
    given(fundValueProvider.getLatestValue("MSCI_EM", PREVIOUS_DATE))
        .willReturn(Optional.of(fundValue("490.00")));

    var results = service.runChecksAsOf(CHECK_DATE);

    var bmModel = results.stream().filter(r -> r.checkType() == BENCHMARK_MODEL).findFirst();
    assertThat(bmModel).isPresent();
    assertThat(bmModel.get().fund()).isEqualTo(TUK75);
  }

  @Test
  void aGapAboveTheTrackingBreachThresholdButBelowBenchmarkModelsOwnBreachesOnlyModelPortfolio() {
    skipOtherFunds(TUK75);
    given(parameterRepository.findLatestValue(eq(TRACKING_BREACH_THRESHOLD), any(LocalDate.class)))
        .willReturn(TRACKING_BREACH_THRESHOLD_VALUE);
    given(
            parameterRepository.findLatestValueIfPresent(
                eq(BENCHMARK_MODEL_BREACH_THRESHOLD), any(LocalDate.class)))
        .willReturn(Optional.of(LOOSER_BENCHMARK_MODEL_BREACH_THRESHOLD_VALUE));
    var navUpTwentyFourBasisPoints = "10.024";
    var holdingUpTwelveBasisPoints = "20.024";
    givenTuk75HeldEntirelyInEmergingMarkets(
        navUpTwentyFourBasisPoints, "10.00", holdingUpTwelveBasisPoints, "20.00", "500.00");

    var results = service.runChecksAsOf(CHECK_DATE);

    assertThat(results)
        .extracting(
            TrackingDifferenceResult::checkType,
            TrackingDifferenceResult::trackingDifference,
            TrackingDifferenceResult::breach)
        .containsExactlyInAnyOrder(
            tuple(MODEL_PORTFOLIO, TWELVE_BASIS_POINT_GAP, true),
            tuple(BENCHMARK_MODEL, TWELVE_BASIS_POINT_GAP, false));
  }

  private void givenTuk75HeldEntirelyInEmergingMarkets(
      String nav, String previousNav, String price, String previousPrice, String flatBenchmark) {
    given(fundNavQueryService.findLatestNavPerUnit(TUK75.getCode(), CHECK_DATE))
        .willReturn(Optional.of(new BigDecimal(nav)));
    given(fundNavQueryService.findLatestNavPerUnit(TUK75.getCode(), PREVIOUS_DATE))
        .willReturn(Optional.of(new BigDecimal(previousNav)));

    var emIsin = "IE00BKPTWY98";
    given(modelPortfolioAllocationRepository.findLatestByFundAsOf(TUK75, CHECK_DATE))
        .willReturn(
            List.of(
                ModelPortfolioAllocation.builder()
                    .fund(TUK75)
                    .isin(emIsin)
                    .weight(new BigDecimal("1.00"))
                    .effectiveDate(LocalDate.of(2026, 1, 1))
                    .build()));

    given(positionPriceResolver.resolve(eq(emIsin), eq(CHECK_DATE), any(Instant.class)))
        .willReturn(
            Optional.of(
                ResolvedPrice.builder()
                    .usedPrice(new BigDecimal(price))
                    .validationStatus(ValidationStatus.OK)
                    .priceDate(CHECK_DATE)
                    .build()));
    given(positionPriceResolver.resolve(eq(emIsin), eq(PREVIOUS_DATE), any(Instant.class)))
        .willReturn(
            Optional.of(
                ResolvedPrice.builder()
                    .usedPrice(new BigDecimal(previousPrice))
                    .validationStatus(ValidationStatus.OK)
                    .priceDate(PREVIOUS_DATE)
                    .build()));

    given(fundPositionRepository.findByNavDateAndFundAndAccountType(CHECK_DATE, TUK75, SECURITY))
        .willReturn(
            List.of(
                FundPosition.builder()
                    .fund(TUK75)
                    .navDate(CHECK_DATE)
                    .accountType(SECURITY)
                    .accountId(emIsin)
                    .marketValue(new BigDecimal("950000"))
                    .build()));
    given(
            fundPositionRepository.sumMarketValueByFundAndAccountTypes(
                TUK75, CHECK_DATE, List.of(SECURITY, CASH, RECEIVABLES, LIABILITY)))
        .willReturn(new BigDecimal("1000000"));
    given(
            fundPositionRepository.sumMarketValueByFundAndAccountTypes(
                TUK75, CHECK_DATE, List.of(CASH)))
        .willReturn(new BigDecimal("50000"));
    given(eventRepository.findMostRecentEvents(eq(TUK75), any(), eq(CHECK_DATE), eq(10)))
        .willReturn(List.of());

    given(fundValueProvider.getLatestValue("MSCI_EM", CHECK_DATE))
        .willReturn(Optional.of(fundValue(flatBenchmark)));
    given(fundValueProvider.getLatestValue("MSCI_EM", PREVIOUS_DATE))
        .willReturn(Optional.of(fundValue(flatBenchmark)));
  }

  @Test
  void aModelCheckWithoutBenchmarkDataEndsTheRunIncompleteAndKeepsTheOtherChecks() {
    skipOtherFunds(TUK75);

    given(fundNavQueryService.findLatestNavPerUnit(TUK75.getCode(), CHECK_DATE))
        .willReturn(Optional.of(new BigDecimal("10.10")));
    given(fundNavQueryService.findLatestNavPerUnit(TUK75.getCode(), PREVIOUS_DATE))
        .willReturn(Optional.of(new BigDecimal("10.00")));

    var etfIsin = "IE00BFNM3G45";
    var allocation =
        ModelPortfolioAllocation.builder()
            .fund(TUK75)
            .isin(etfIsin)
            .weight(new BigDecimal("1.00"))
            .effectiveDate(LocalDate.of(2026, 1, 1))
            .build();
    given(modelPortfolioAllocationRepository.findLatestByFundAsOf(TUK75, CHECK_DATE))
        .willReturn(List.of(allocation));

    given(positionPriceResolver.resolve(eq(etfIsin), eq(CHECK_DATE), any(Instant.class)))
        .willReturn(
            Optional.of(
                ResolvedPrice.builder()
                    .usedPrice(new BigDecimal("51.00"))
                    .validationStatus(ValidationStatus.OK)
                    .priceDate(CHECK_DATE)
                    .build()));
    given(positionPriceResolver.resolve(eq(etfIsin), eq(PREVIOUS_DATE), any(Instant.class)))
        .willReturn(
            Optional.of(
                ResolvedPrice.builder()
                    .usedPrice(new BigDecimal("50.00"))
                    .validationStatus(ValidationStatus.OK)
                    .priceDate(PREVIOUS_DATE)
                    .build()));

    var position =
        FundPosition.builder()
            .fund(TUK75)
            .navDate(CHECK_DATE)
            .accountType(SECURITY)
            .accountId(etfIsin)
            .marketValue(new BigDecimal("950000"))
            .build();
    given(fundPositionRepository.findByNavDateAndFundAndAccountType(CHECK_DATE, TUK75, SECURITY))
        .willReturn(List.of(position));
    given(
            fundPositionRepository.sumMarketValueByFundAndAccountTypes(
                TUK75, CHECK_DATE, List.of(SECURITY, CASH, RECEIVABLES, LIABILITY)))
        .willReturn(new BigDecimal("1000000"));
    given(
            fundPositionRepository.sumMarketValueByFundAndAccountTypes(
                TUK75, CHECK_DATE, List.of(CASH)))
        .willReturn(new BigDecimal("50000"));
    given(eventRepository.findMostRecentEvents(eq(TUK75), any(), eq(CHECK_DATE), eq(10)))
        .willReturn(List.of());

    assertThatThrownBy(() -> service.runChecksAsOf(CHECK_DATE))
        .isInstanceOfSatisfying(
            TrackingDifferenceService.IncompletePriceDataException.class,
            incomplete ->
                assertThat(incomplete.completedResults())
                    .extracting(TrackingDifferenceResult::checkType)
                    .contains(MODEL_PORTFOLIO)
                    .doesNotContain(BENCHMARK_MODEL));
  }

  @Test
  void runChecksForFundsOnlyChecksSpecifiedFunds() {
    given(fundNavQueryService.findLatestNavDateOnOrBefore(TUK75.getCode(), CHECK_DATE))
        .willReturn(Optional.of(CHECK_DATE));
    given(fundNavQueryService.findLatestNavPerUnit(TUK75.getCode(), CHECK_DATE))
        .willReturn(Optional.of(new BigDecimal("10.10")));
    given(fundNavQueryService.findLatestNavPerUnit(TUK75.getCode(), PREVIOUS_DATE))
        .willReturn(Optional.of(new BigDecimal("10.00")));

    setupFundDataForFund(TUK75);

    var results = service.runChecksForFunds(List.of(TUK75));

    assertThat(results).isNotEmpty();
    assertThat(results).allMatch(r -> r.fund() == TUK75);
  }

  @Test
  void calculatesBenchmarkModelForEmEtf() {
    skipOtherFunds(TUK75);

    given(fundNavQueryService.findLatestNavPerUnit(TUK75.getCode(), CHECK_DATE))
        .willReturn(Optional.of(new BigDecimal("10.10")));
    given(fundNavQueryService.findLatestNavPerUnit(TUK75.getCode(), PREVIOUS_DATE))
        .willReturn(Optional.of(new BigDecimal("10.00")));

    // EM ETF ISIN → should resolve to EUNM.DE (IE00B4L5YC18.XETR)
    var emEtfIsin = "IE00BMDBMY19";
    var allocation =
        ModelPortfolioAllocation.builder()
            .fund(TUK75)
            .isin(emEtfIsin)
            .weight(new BigDecimal("1.00"))
            .effectiveDate(LocalDate.of(2026, 1, 1))
            .build();
    given(modelPortfolioAllocationRepository.findLatestByFundAsOf(TUK75, CHECK_DATE))
        .willReturn(List.of(allocation));

    given(positionPriceResolver.resolve(eq(emEtfIsin), eq(CHECK_DATE), any(Instant.class)))
        .willReturn(
            Optional.of(
                ResolvedPrice.builder()
                    .usedPrice(new BigDecimal("30.60"))
                    .validationStatus(ValidationStatus.OK)
                    .priceDate(CHECK_DATE)
                    .build()));
    given(positionPriceResolver.resolve(eq(emEtfIsin), eq(PREVIOUS_DATE), any(Instant.class)))
        .willReturn(
            Optional.of(
                ResolvedPrice.builder()
                    .usedPrice(new BigDecimal("30.00"))
                    .validationStatus(ValidationStatus.OK)
                    .priceDate(PREVIOUS_DATE)
                    .build()));

    var position =
        FundPosition.builder()
            .fund(TUK75)
            .navDate(CHECK_DATE)
            .accountType(SECURITY)
            .accountId(emEtfIsin)
            .marketValue(new BigDecimal("950000"))
            .build();
    given(fundPositionRepository.findByNavDateAndFundAndAccountType(CHECK_DATE, TUK75, SECURITY))
        .willReturn(List.of(position));
    given(
            fundPositionRepository.sumMarketValueByFundAndAccountTypes(
                TUK75, CHECK_DATE, List.of(SECURITY, CASH, RECEIVABLES, LIABILITY)))
        .willReturn(new BigDecimal("1000000"));
    given(
            fundPositionRepository.sumMarketValueByFundAndAccountTypes(
                TUK75, CHECK_DATE, List.of(CASH)))
        .willReturn(new BigDecimal("50000"));
    given(eventRepository.findMostRecentEvents(eq(TUK75), any(), eq(CHECK_DATE), eq(10)))
        .willReturn(List.of());

    // EUNM.DE benchmark for EM ETF
    given(priorityPriceProvider.resolve("IE00B4L5YC18", CHECK_DATE))
        .willReturn(Optional.of(feedPrice("40.80", CHECK_DATE)));
    given(priorityPriceProvider.resolve("IE00B4L5YC18", PREVIOUS_DATE))
        .willReturn(Optional.of(feedPrice("40.00", PREVIOUS_DATE)));

    var results = service.runChecksAsOf(CHECK_DATE);

    var bmModel = results.stream().filter(r -> r.checkType() == BENCHMARK_MODEL).findFirst();
    assertThat(bmModel).isPresent();
  }

  @Test
  void benchmarkModelSkipsUnknownIsinInEquityFund() {
    skipOtherFunds(TUK75);

    given(fundNavQueryService.findLatestNavPerUnit(TUK75.getCode(), CHECK_DATE))
        .willReturn(Optional.of(new BigDecimal("10.10")));
    given(fundNavQueryService.findLatestNavPerUnit(TUK75.getCode(), PREVIOUS_DATE))
        .willReturn(Optional.of(new BigDecimal("10.00")));

    // Unknown ISIN not in instrument_reference → resolveBenchmarkKey returns null → skipped
    var unknownIsin = "IE00UNKNOWN00";
    var allocation =
        ModelPortfolioAllocation.builder()
            .fund(TUK75)
            .isin(unknownIsin)
            .weight(new BigDecimal("1.00"))
            .effectiveDate(LocalDate.of(2026, 1, 1))
            .build();
    given(modelPortfolioAllocationRepository.findLatestByFundAsOf(TUK75, CHECK_DATE))
        .willReturn(List.of(allocation));

    given(positionPriceResolver.resolve(eq(unknownIsin), eq(CHECK_DATE), any(Instant.class)))
        .willReturn(
            Optional.of(
                ResolvedPrice.builder()
                    .usedPrice(new BigDecimal("10.00"))
                    .validationStatus(ValidationStatus.OK)
                    .priceDate(CHECK_DATE)
                    .build()));
    given(positionPriceResolver.resolve(eq(unknownIsin), eq(PREVIOUS_DATE), any(Instant.class)))
        .willReturn(
            Optional.of(
                ResolvedPrice.builder()
                    .usedPrice(new BigDecimal("9.90"))
                    .validationStatus(ValidationStatus.OK)
                    .priceDate(PREVIOUS_DATE)
                    .build()));

    var position =
        FundPosition.builder()
            .fund(TUK75)
            .navDate(CHECK_DATE)
            .accountType(SECURITY)
            .accountId(unknownIsin)
            .marketValue(new BigDecimal("950000"))
            .build();
    given(fundPositionRepository.findByNavDateAndFundAndAccountType(CHECK_DATE, TUK75, SECURITY))
        .willReturn(List.of(position));
    given(
            fundPositionRepository.sumMarketValueByFundAndAccountTypes(
                TUK75, CHECK_DATE, List.of(SECURITY, CASH, RECEIVABLES, LIABILITY)))
        .willReturn(new BigDecimal("1000000"));
    given(
            fundPositionRepository.sumMarketValueByFundAndAccountTypes(
                TUK75, CHECK_DATE, List.of(CASH)))
        .willReturn(new BigDecimal("50000"));
    given(eventRepository.findMostRecentEvents(eq(TUK75), any(), eq(CHECK_DATE), eq(10)))
        .willReturn(List.of());

    var results = service.runChecksAsOf(CHECK_DATE);

    // All securities skipped → no BENCHMARK_MODEL result
    var bmModel = results.stream().filter(r -> r.checkType() == BENCHMARK_MODEL).findFirst();
    assertThat(bmModel).isEmpty();
  }

  @Test
  void benchmarkModelSkipsUnknownBondIsin() {
    skipOtherFunds(TUK00);

    given(fundNavQueryService.findLatestNavPerUnit(TUK00.getCode(), CHECK_DATE))
        .willReturn(Optional.of(new BigDecimal("10.10")));
    given(fundNavQueryService.findLatestNavPerUnit(TUK00.getCode(), PREVIOUS_DATE))
        .willReturn(Optional.of(new BigDecimal("10.00")));

    // Bond ISIN not in BOND_BENCHMARK_KEYS → skipped
    var unknownBondIsin = "LU0000000000";
    var allocation =
        ModelPortfolioAllocation.builder()
            .fund(TUK00)
            .isin(unknownBondIsin)
            .weight(new BigDecimal("1.00"))
            .effectiveDate(LocalDate.of(2026, 1, 1))
            .build();
    given(modelPortfolioAllocationRepository.findLatestByFundAsOf(TUK00, CHECK_DATE))
        .willReturn(List.of(allocation));

    given(positionPriceResolver.resolve(eq(unknownBondIsin), eq(CHECK_DATE), any(Instant.class)))
        .willReturn(
            Optional.of(
                ResolvedPrice.builder()
                    .usedPrice(new BigDecimal("100.00"))
                    .validationStatus(ValidationStatus.OK)
                    .priceDate(CHECK_DATE)
                    .build()));
    given(positionPriceResolver.resolve(eq(unknownBondIsin), eq(PREVIOUS_DATE), any(Instant.class)))
        .willReturn(
            Optional.of(
                ResolvedPrice.builder()
                    .usedPrice(new BigDecimal("99.00"))
                    .validationStatus(ValidationStatus.OK)
                    .priceDate(PREVIOUS_DATE)
                    .build()));

    var position =
        FundPosition.builder()
            .fund(TUK00)
            .navDate(CHECK_DATE)
            .accountType(SECURITY)
            .accountId(unknownBondIsin)
            .marketValue(new BigDecimal("950000"))
            .build();
    given(fundPositionRepository.findByNavDateAndFundAndAccountType(CHECK_DATE, TUK00, SECURITY))
        .willReturn(List.of(position));
    given(
            fundPositionRepository.sumMarketValueByFundAndAccountTypes(
                TUK00, CHECK_DATE, List.of(SECURITY, CASH, RECEIVABLES, LIABILITY)))
        .willReturn(new BigDecimal("1000000"));
    given(
            fundPositionRepository.sumMarketValueByFundAndAccountTypes(
                TUK00, CHECK_DATE, List.of(CASH)))
        .willReturn(new BigDecimal("50000"));
    given(eventRepository.findMostRecentEvents(eq(TUK00), any(), eq(CHECK_DATE), eq(10)))
        .willReturn(List.of());

    var results = service.runChecksAsOf(CHECK_DATE);

    var bmModel = results.stream().filter(r -> r.checkType() == BENCHMARK_MODEL).findFirst();
    assertThat(bmModel).isEmpty();
  }

  @Test
  void calculatesCompositeBondBenchmarkForTUK00() {
    setupFundData(TUK00);
    given(priorityPriceProvider.resolve("LU0826455353", CHECK_DATE))
        .willReturn(Optional.of(feedPrice("115.45", CHECK_DATE)));
    given(priorityPriceProvider.resolve("LU0826455353", PREVIOUS_DATE))
        .willReturn(Optional.of(feedPrice("115.00", CHECK_DATE)));
    given(priorityPriceProvider.resolve("LU0839970364", CHECK_DATE))
        .willReturn(Optional.of(feedPrice("93.73", CHECK_DATE)));
    given(priorityPriceProvider.resolve("LU0839970364", PREVIOUS_DATE))
        .willReturn(Optional.of(feedPrice("93.50", CHECK_DATE)));

    var results = service.runChecksAsOf(CHECK_DATE);

    var bmResult = results.stream().filter(r -> r.checkType() == BENCHMARK).findFirst();
    assertThat(bmResult).isPresent();
    assertThat(bmResult.get().benchmarkReturn().signum()).isPositive();
  }

  @Test
  void skipsWhenNoNavData() {
    // Lenient default already returns Optional.empty() for findLatestNavDateOnOrBefore,
    // so every fund is skipped before findLatestNavPerUnit is even called.
    var results = service.runChecksAsOf(CHECK_DATE);

    assertThat(results).isEmpty();
  }

  @Test
  void skipsWhenNoPreviousNavDate() {
    skipOtherFunds(TUK75);

    given(fundNavQueryService.findLatestNavPerUnit(TUK75.getCode(), CHECK_DATE))
        .willReturn(Optional.of(new BigDecimal("10.10")));
    given(fundNavQueryService.findLatestNavPerUnit(TUK75.getCode(), PREVIOUS_DATE))
        .willReturn(Optional.empty());

    var results = service.runChecksAsOf(CHECK_DATE);

    assertThat(results).isEmpty();
  }

  @Test
  void skipsWhenBenchmarkDataMissing() {
    setupFundData(TUK75);
    // No MSCI_ACWI data set up — benchmark check should be skipped

    var results = service.runChecksAsOf(CHECK_DATE);

    var bmResults = results.stream().filter(r -> r.checkType() == BENCHMARK).toList();
    assertThat(bmResults).isEmpty();
  }

  @Test
  void consecutiveBreachCountingStopsAtNonBreach() {
    setupFundData(TUK75);

    var breachEvent = breachEvent(LocalDate.of(2026, 4, 9), new BigDecimal("0.0020"));
    var nonBreachEvent = nonBreachEvent(LocalDate.of(2026, 4, 8));

    given(eventRepository.findMostRecentEvents(TUK75, MODEL_PORTFOLIO, CHECK_DATE, 10))
        .willReturn(List.of(breachEvent, nonBreachEvent));

    var results = service.runChecksAsOf(CHECK_DATE);

    var modelResult = results.stream().filter(r -> r.checkType() == MODEL_PORTFOLIO).findFirst();
    assertThat(modelResult).isPresent();
    // Prior count = 1 (day 2 breach, day 1 non-breach stops counting)
    // Today breaches (TD = 0.01 - 0.02 = -0.01, |0.01| > 0.001)
    // So consecutiveBreachDays = 1 + 1 = 2
    assertThat(modelResult.get().consecutiveBreachDays()).isEqualTo(2);
  }

  @Test
  void consecutiveBreachCountingIncludesNavResidualOnlyBreachDays() {
    setupFundData(TUK75);

    // Prior day breached only on the NAV-correctness residual (fund-vs-model TD within limits).
    var navResidualDay = navResidualBreachEvent(LocalDate.of(2026, 4, 9));
    var nonBreachEvent = nonBreachEvent(LocalDate.of(2026, 4, 8));

    given(eventRepository.findMostRecentEvents(TUK75, MODEL_PORTFOLIO, CHECK_DATE, 10))
        .willReturn(List.of(navResidualDay, nonBreachEvent));

    var results = service.runChecksAsOf(CHECK_DATE);

    var modelResult = results.stream().filter(r -> r.checkType() == MODEL_PORTFOLIO).findFirst();
    assertThat(modelResult).isPresent();
    // The navResidual-only day counts toward the streak (1), + today (1) = 2; without it the
    // navResidual day would have stopped the count, leaving only today (1).
    assertThat(modelResult.get().consecutiveBreachDays()).isEqualTo(2);
  }

  @Test
  void consecutiveNetTdSumsOverBreachDays() {
    setupFundData(TUK75);

    var breachEvent1 = breachEvent(LocalDate.of(2026, 4, 9), new BigDecimal("0.0020"));
    var breachEvent2 = breachEvent(LocalDate.of(2026, 4, 8), new BigDecimal("0.0015"));

    given(eventRepository.findMostRecentEvents(TUK75, MODEL_PORTFOLIO, CHECK_DATE, 10))
        .willReturn(List.of(breachEvent1, breachEvent2));

    var results = service.runChecksAsOf(CHECK_DATE);

    var modelResult = results.stream().filter(r -> r.checkType() == MODEL_PORTFOLIO).findFirst();
    assertThat(modelResult).isPresent();
    assertThat(modelResult.get().consecutiveBreachDays()).isEqualTo(3);
    // Compounded, not arithmetic: (1+0.002)*(1+0.0015)*(1+today) - (1+benchmark)^3
    var compoundedTd = modelResult.get().consecutiveNetTd();
    assertThat(compoundedTd).isNotNull();
    // Verify it's not a simple sum (arithmetic sum would be 0.002 + 0.0015 + todayTd)
    var arithmeticSum =
        new BigDecimal("0.0020")
            .add(new BigDecimal("0.0015"))
            .add(modelResult.get().trackingDifference());
    assertThat(compoundedTd).isNotEqualByComparingTo(arithmeticSum);
    assertThat(modelResult.get().compoundedFundReturn()).isNotNull();
    assertThat(modelResult.get().compoundedBenchmarkReturn()).isNotNull();
  }

  @Test
  void escalationAggregatesAttributionsFromPriorBreaches() {
    setupFundData(TUK75);

    var breach1 =
        breachEventWithAttribution(
            LocalDate.of(2026, 4, 9),
            new BigDecimal("0.0020"),
            "IE00BFG1TM61",
            new BigDecimal("0.0015"));
    var breach2 =
        breachEventWithAttribution(
            LocalDate.of(2026, 4, 8),
            new BigDecimal("0.0015"),
            "IE00BFG1TM61",
            new BigDecimal("0.0010"));

    lenient()
        .when(eventRepository.findMostRecentEvents(TUK75, MODEL_PORTFOLIO, CHECK_DATE, 10))
        .thenReturn(List.of(breach1, breach2));

    var results = service.runChecksAsOf(CHECK_DATE);

    var modelResult = results.stream().filter(r -> r.checkType() == MODEL_PORTFOLIO).findFirst();
    assertThat(modelResult).isPresent();
    assertThat(modelResult.get().consecutiveBreachDays()).isEqualTo(3);
    assertThat(modelResult.get().escalationAttributions()).isNotNull();
    assertThat(modelResult.get().escalationAttributions()).containsKey("IE00BFG1TM61");
    assertThat(modelResult.get().escalationCashDrag()).isNotNull();
    assertThat(modelResult.get().escalationFeeDrag()).isNotNull();
  }

  @Test
  void singleDayBreachHasCompoundedReturnEqualToDaily() {
    setupFundData(TUK75);

    given(eventRepository.findMostRecentEvents(TUK75, MODEL_PORTFOLIO, CHECK_DATE, 10))
        .willReturn(List.of());

    var results = service.runChecksAsOf(CHECK_DATE);

    var modelResult = results.stream().filter(r -> r.checkType() == MODEL_PORTFOLIO).findFirst();
    assertThat(modelResult).isPresent();
    if (modelResult.get().breach()) {
      assertThat(modelResult.get().consecutiveBreachDays()).isEqualTo(1);
      assertThat(modelResult.get().compoundedFundReturn())
          .isEqualByComparingTo(modelResult.get().fundReturn());
      assertThat(modelResult.get().compoundedBenchmarkReturn())
          .isEqualByComparingTo(modelResult.get().benchmarkReturn());
    }
  }

  @Test
  void escalationCountFailureDoesNotBlockTdCalculation() {
    setupFundData(TUK75);

    lenient()
        .when(eventRepository.findMostRecentEvents(eq(TUK75), any(), eq(CHECK_DATE), eq(10)))
        .thenThrow(new RuntimeException("DB connection error"));

    var results = service.runChecksAsOf(CHECK_DATE);

    var modelResult = results.stream().filter(r -> r.checkType() == MODEL_PORTFOLIO).findFirst();
    assertThat(modelResult).isPresent();
    assertThat(modelResult.get().consecutiveBreachDays()).isLessThanOrEqualTo(1);
  }

  @Test
  void parsesVariousJsonbTypesInBreachEventAttribution() {
    setupFundData(TUK75);

    var eventWithMixedTypes =
        TrackingDifferenceEvent.builder()
            .fund(TUK75)
            .checkDate(LocalDate.of(2026, 4, 9))
            .checkType(MODEL_PORTFOLIO)
            .trackingDifference(new BigDecimal("0.0020"))
            .fundReturn(new BigDecimal("0.01"))
            .benchmarkReturn(new BigDecimal("0.008"))
            .breach(true)
            .consecutiveBreachDays(1)
            .result(
                new java.util.HashMap<>(
                    Map.of(
                        "securityAttributions",
                        List.of(Map.of("isin", "IE00BFG1TM61", "contribution", 0.0015)),
                        "cashDrag",
                        -0.0001,
                        "feeDrag",
                        "-0.00005",
                        "residual",
                        "")))
            .createdAt(java.time.Instant.now())
            .build();

    lenient()
        .when(eventRepository.findMostRecentEvents(TUK75, MODEL_PORTFOLIO, CHECK_DATE, 10))
        .thenReturn(List.of(eventWithMixedTypes));

    var results = service.runChecksAsOf(CHECK_DATE);

    var modelResult = results.stream().filter(r -> r.checkType() == MODEL_PORTFOLIO).findFirst();
    assertThat(modelResult).isPresent();
    assertThat(modelResult.get().consecutiveBreachDays()).isGreaterThanOrEqualTo(2);
  }

  @Test
  void handlesNullIsinInBreachEventAttribution() {
    setupFundData(TUK75);

    var attrWithNullIsin = new java.util.HashMap<String, Object>();
    attrWithNullIsin.put("isin", null);
    attrWithNullIsin.put("contribution", new BigDecimal("0.001"));

    var eventWithNullIsin =
        TrackingDifferenceEvent.builder()
            .fund(TUK75)
            .checkDate(LocalDate.of(2026, 4, 9))
            .checkType(MODEL_PORTFOLIO)
            .trackingDifference(new BigDecimal("0.0020"))
            .fundReturn(new BigDecimal("0.01"))
            .benchmarkReturn(new BigDecimal("0.008"))
            .breach(true)
            .consecutiveBreachDays(1)
            .result(
                Map.of(
                    "securityAttributions",
                    List.of(attrWithNullIsin),
                    "cashDrag",
                    BigDecimal.ZERO,
                    "feeDrag",
                    BigDecimal.ZERO,
                    "residual",
                    BigDecimal.ZERO))
            .createdAt(java.time.Instant.now())
            .build();

    lenient()
        .when(eventRepository.findMostRecentEvents(TUK75, MODEL_PORTFOLIO, CHECK_DATE, 10))
        .thenReturn(List.of(eventWithNullIsin));

    var results = service.runChecksAsOf(CHECK_DATE);

    var modelResult = results.stream().filter(r -> r.checkType() == MODEL_PORTFOLIO).findFirst();
    assertThat(modelResult).isPresent();
    if (modelResult.get().escalationAttributions() != null) {
      assertThat(modelResult.get().escalationAttributions()).doesNotContainKey(null);
    }
  }

  @Test
  void handlesUnparseableAndUnexpectedTypesInJsonbEvent() {
    setupFundData(TUK75);

    var resultMap = new java.util.HashMap<String, Object>();
    resultMap.put("securityAttributions", List.of());
    resultMap.put("cashDrag", "not-a-number");
    resultMap.put("feeDrag", Boolean.TRUE);
    resultMap.put("residual", BigDecimal.ZERO);

    var eventWithBadTypes =
        TrackingDifferenceEvent.builder()
            .fund(TUK75)
            .checkDate(LocalDate.of(2026, 4, 2))
            .checkType(MODEL_PORTFOLIO)
            .trackingDifference(new BigDecimal("0.0020"))
            .fundReturn(new BigDecimal("0.01"))
            .benchmarkReturn(new BigDecimal("0.008"))
            .breach(true)
            .consecutiveBreachDays(1)
            .result(resultMap)
            .createdAt(java.time.Instant.now())
            .build();

    lenient()
        .when(eventRepository.findMostRecentEvents(TUK75, MODEL_PORTFOLIO, CHECK_DATE, 10))
        .thenReturn(List.of(eventWithBadTypes));

    var results = service.runChecksAsOf(CHECK_DATE);

    var modelResult = results.stream().filter(r -> r.checkType() == MODEL_PORTFOLIO).findFirst();
    assertThat(modelResult).isPresent();
  }

  @Test
  void toBdTreatsMissingJsonbFieldsSameAsExplicitZero() {
    setupFundData(TUK75);

    var missingCashDragEvent =
        TrackingDifferenceEvent.builder()
            .fund(TUK75)
            .checkDate(LocalDate.of(2026, 4, 9))
            .checkType(MODEL_PORTFOLIO)
            .trackingDifference(new BigDecimal("0.0020"))
            .fundReturn(new BigDecimal("0.01"))
            .benchmarkReturn(new BigDecimal("0.008"))
            .breach(true)
            .consecutiveBreachDays(1)
            .result(Map.of("feeDrag", new BigDecimal("-0.0007")))
            .createdAt(java.time.Instant.now())
            .build();

    given(eventRepository.findMostRecentEvents(TUK75, MODEL_PORTFOLIO, CHECK_DATE, 10))
        .willReturn(List.of(missingCashDragEvent));
    var missingResult =
        service.runChecksAsOf(CHECK_DATE).stream()
            .filter(r -> r.checkType() == MODEL_PORTFOLIO)
            .findFirst()
            .orElseThrow();

    var explicitZeroEvent =
        TrackingDifferenceEvent.builder()
            .fund(TUK75)
            .checkDate(LocalDate.of(2026, 4, 9))
            .checkType(MODEL_PORTFOLIO)
            .trackingDifference(new BigDecimal("0.0020"))
            .fundReturn(new BigDecimal("0.01"))
            .benchmarkReturn(new BigDecimal("0.008"))
            .breach(true)
            .consecutiveBreachDays(1)
            .result(
                Map.of(
                    "cashDrag", ZERO,
                    "feeDrag", new BigDecimal("-0.0007"),
                    "residual", ZERO))
            .createdAt(java.time.Instant.now())
            .build();
    given(eventRepository.findMostRecentEvents(TUK75, MODEL_PORTFOLIO, CHECK_DATE, 10))
        .willReturn(List.of(explicitZeroEvent));
    var explicitResult =
        service.runChecksAsOf(CHECK_DATE).stream()
            .filter(r -> r.checkType() == MODEL_PORTFOLIO)
            .findFirst()
            .orElseThrow();

    assertThat(missingResult.escalationFeeDrag())
        .isEqualByComparingTo(explicitResult.escalationFeeDrag());
    assertThat(missingResult.escalationCashDrag())
        .isEqualByComparingTo(explicitResult.escalationCashDrag());
    assertThat(missingResult.escalationResidual())
        .isEqualByComparingTo(explicitResult.escalationResidual());
  }

  @Test
  void toBdParsesAllJsonbRepresentationsOfAttributionContribution() {
    setupFundData(TUK75);

    var event =
        TrackingDifferenceEvent.builder()
            .fund(TUK75)
            .checkDate(LocalDate.of(2026, 4, 9))
            .checkType(MODEL_PORTFOLIO)
            .trackingDifference(new BigDecimal("0.0020"))
            .fundReturn(new BigDecimal("0.01"))
            .benchmarkReturn(new BigDecimal("0.008"))
            .breach(true)
            .consecutiveBreachDays(1)
            .result(
                Map.of(
                    "securityAttributions",
                    List.of(
                        Map.of("isin", "TDBD00001", "contribution", new BigDecimal("0.0011")),
                        Map.of("isin", "TDNUM0002", "contribution", 3),
                        Map.of("isin", "TDSTR0003", "contribution", "0.0025"),
                        Map.of("isin", "TDBAD0004", "contribution", "not-a-number"),
                        Map.of("isin", "TDBLK0005", "contribution", "   "),
                        Map.of("isin", "TDBOOL006", "contribution", Boolean.TRUE))))
            .createdAt(java.time.Instant.now())
            .build();

    given(eventRepository.findMostRecentEvents(TUK75, MODEL_PORTFOLIO, CHECK_DATE, 10))
        .willReturn(List.of(event));

    var results = service.runChecksAsOf(CHECK_DATE);
    var modelResult = results.stream().filter(r -> r.checkType() == MODEL_PORTFOLIO).findFirst();
    assertThat(modelResult).isPresent();
    var attributions = modelResult.get().escalationAttributions();

    assertThat(attributions.get("TDBD00001")).isEqualByComparingTo("0.0011");
    assertThat(attributions.get("TDNUM0002")).isEqualByComparingTo("3");
    assertThat(attributions.get("TDSTR0003")).isEqualByComparingTo("0.0025");
    assertThat(attributions.get("TDBAD0004")).isEqualByComparingTo(ZERO);
    assertThat(attributions.get("TDBLK0005")).isEqualByComparingTo(ZERO);
    assertThat(attributions.get("TDBOOL006")).isEqualByComparingTo(ZERO);
  }

  @Test
  void benchmarkCheckBreachesExactlyAtThreshold() {
    setupFundData(TUK75);

    given(fundValueProvider.getLatestValue("MSCI_ACWI", CHECK_DATE))
        .willReturn(Optional.of(fundValue("1005.00")));
    given(fundValueProvider.getLatestValue("MSCI_ACWI", PREVIOUS_DATE))
        .willReturn(Optional.of(fundValue("1000.00", PREVIOUS_DATE)));

    var results = service.runChecksAsOf(CHECK_DATE);

    var bmResult = results.stream().filter(r -> r.checkType() == BENCHMARK).findFirst();
    assertThat(bmResult).isPresent();
    // Fund return 0.01 (10.10/10.00), benchmark return 0.005 (1005.00/1000.00), so
    // TD lands exactly on the 0.005 breach threshold configured in setUp() -> still a breach.
    assertThat(bmResult.get().trackingDifference()).isEqualByComparingTo("0.005000");
    assertThat(bmResult.get().breach()).isTrue();
  }

  @Test
  void consecutiveBreachDaysResetsToZeroWhenTodayWithinToleranceDespitePriorStreak() {
    skipOtherFunds(TUK75);

    given(fundNavQueryService.findLatestNavPerUnit(TUK75.getCode(), CHECK_DATE))
        .willReturn(Optional.of(new BigDecimal("10.10")));
    given(fundNavQueryService.findLatestNavPerUnit(TUK75.getCode(), PREVIOUS_DATE))
        .willReturn(Optional.of(new BigDecimal("10.00")));

    var allocation =
        ModelPortfolioAllocation.builder()
            .fund(TUK75)
            .isin("IE00B4L5Y983")
            .weight(new BigDecimal("1.00"))
            .effectiveDate(LocalDate.of(2026, 1, 1))
            .build();
    given(modelPortfolioAllocationRepository.findLatestByFundAsOf(TUK75, CHECK_DATE))
        .willReturn(List.of(allocation));

    given(positionPriceResolver.resolve(eq("IE00B4L5Y983"), eq(CHECK_DATE), any(Instant.class)))
        .willReturn(Optional.of(resolvedPrice("101.00")));
    given(positionPriceResolver.resolve(eq("IE00B4L5Y983"), eq(PREVIOUS_DATE), any(Instant.class)))
        .willReturn(Optional.of(resolvedPrice("100.00")));

    var position =
        FundPosition.builder()
            .fund(TUK75)
            .navDate(CHECK_DATE)
            .accountType(SECURITY)
            .accountId("IE00B4L5Y983")
            .marketValue(new BigDecimal("950000"))
            .build();
    given(fundPositionRepository.findByNavDateAndFundAndAccountType(CHECK_DATE, TUK75, SECURITY))
        .willReturn(List.of(position));
    given(
            fundPositionRepository.sumMarketValueByFundAndAccountTypes(
                TUK75, CHECK_DATE, List.of(SECURITY, CASH, RECEIVABLES, LIABILITY)))
        .willReturn(new BigDecimal("1000000"));
    given(
            fundPositionRepository.sumMarketValueByFundAndAccountTypes(
                TUK75, CHECK_DATE, List.of(CASH)))
        .willReturn(new BigDecimal("50000"));

    var priorBreach = breachEvent(LocalDate.of(2026, 4, 9), new BigDecimal("0.0030"));
    given(eventRepository.findMostRecentEvents(TUK75, MODEL_PORTFOLIO, CHECK_DATE, 10))
        .willReturn(List.of(priorBreach));

    var results = service.runChecksAsOf(CHECK_DATE);

    var modelResult = results.stream().filter(r -> r.checkType() == MODEL_PORTFOLIO).findFirst();
    assertThat(modelResult).isPresent();
    assertThat(modelResult.get().breach()).isFalse();
    assertThat(modelResult.get().consecutiveBreachDays()).isEqualTo(0);
    assertThat(modelResult.get().consecutiveNetTd()).isEqualByComparingTo(ZERO);
  }

  @Test
  void escalationNavResidualBreachTrueWhenPriorStreakHadNavResidualOnlyBreachDay() {
    setupFundData(TUK75);

    var navResidualDay = navResidualBreachEvent(LocalDate.of(2026, 4, 9));
    given(eventRepository.findMostRecentEvents(TUK75, MODEL_PORTFOLIO, CHECK_DATE, 10))
        .willReturn(List.of(navResidualDay));

    var results = service.runChecksAsOf(CHECK_DATE);

    var modelResult = results.stream().filter(r -> r.checkType() == MODEL_PORTFOLIO).findFirst();
    assertThat(modelResult).isPresent();
    assertThat(modelResult.get().escalationNavResidualBreach()).isTrue();
  }

  @Test
  void escalationNavResidualBreachFalseWhenNoPriorNavResidualBreachAndTodayGateSkipped() {
    setupFundData(TUK75);

    var priorBreach = breachEvent(LocalDate.of(2026, 4, 9), new BigDecimal("0.0030"));
    given(eventRepository.findMostRecentEvents(TUK75, MODEL_PORTFOLIO, CHECK_DATE, 10))
        .willReturn(List.of(priorBreach));

    var results = service.runChecksAsOf(CHECK_DATE);

    var modelResult = results.stream().filter(r -> r.checkType() == MODEL_PORTFOLIO).findFirst();
    assertThat(modelResult).isPresent();
    assertThat(modelResult.get().navResidualBreach()).isFalse();
    assertThat(modelResult.get().escalationNavResidualBreach()).isFalse();
  }

  @Test
  void checkFundReturnsEmptyWhenYesterdayNavMissing() {
    skipOtherFunds(TUK75);
    given(fundNavQueryService.findLatestNavPerUnit(TUK75.getCode(), CHECK_DATE))
        .willReturn(Optional.of(new BigDecimal("10.10")));
    given(fundNavQueryService.findLatestNavPerUnit(TUK75.getCode(), PREVIOUS_DATE))
        .willReturn(Optional.empty());

    var results = service.runChecksAsOf(CHECK_DATE);

    assertThat(results).isEmpty();
  }

  @Test
  void compoundsCorrectlyWhenPriorReturnIsZero() {
    setupFundData(TUK75);

    var zeroReturnBreach =
        TrackingDifferenceEvent.builder()
            .fund(TUK75)
            .checkDate(LocalDate.of(2026, 4, 9))
            .checkType(MODEL_PORTFOLIO)
            .trackingDifference(new BigDecimal("0.0060"))
            .fundReturn(BigDecimal.ZERO)
            .benchmarkReturn(new BigDecimal("-0.006"))
            .breach(true)
            .consecutiveBreachDays(1)
            .result(
                Map.of(
                    "securityAttributions", List.of(),
                    "cashDrag", BigDecimal.ZERO,
                    "feeDrag", BigDecimal.ZERO,
                    "residual", BigDecimal.ZERO))
            .createdAt(java.time.Instant.now())
            .build();

    lenient()
        .when(eventRepository.findMostRecentEvents(TUK75, MODEL_PORTFOLIO, CHECK_DATE, 10))
        .thenReturn(List.of(zeroReturnBreach));

    var results = service.runChecksAsOf(CHECK_DATE);

    var modelResult = results.stream().filter(r -> r.checkType() == MODEL_PORTFOLIO).findFirst();
    assertThat(modelResult).isPresent();
    if (modelResult.get().breach()) {
      assertThat(modelResult.get().consecutiveBreachDays()).isEqualTo(2);
      // (1+0) * (1+todayReturn) - 1 = todayReturn
      assertThat(modelResult.get().compoundedFundReturn())
          .isEqualByComparingTo(modelResult.get().fundReturn());
    }
  }

  @Test
  void checkFundReturnsEmptyWhenAllocationsEmpty() {
    skipOtherFunds(TUK75);
    given(fundNavQueryService.findLatestNavPerUnit(TUK75.getCode(), CHECK_DATE))
        .willReturn(Optional.of(new BigDecimal("10.10")));
    given(fundNavQueryService.findLatestNavPerUnit(TUK75.getCode(), PREVIOUS_DATE))
        .willReturn(Optional.of(new BigDecimal("10.00")));
    given(modelPortfolioAllocationRepository.findLatestByFundAsOf(TUK75, CHECK_DATE))
        .willReturn(List.of());

    var results = service.runChecksAsOf(CHECK_DATE);

    assertThat(results).isEmpty();
  }

  @Test
  void invalidLookbackParameterFallsBackToDefault() {
    setupFundData(TUK75);

    lenient()
        .when(
            parameterRepository.findLatestValue(
                eq(InvestmentParameter.ESCALATION_LOOKBACK_DAYS), any(LocalDate.class)))
        .thenReturn(new BigDecimal("0"));

    lenient()
        .when(eventRepository.findMostRecentEvents(eq(TUK75), any(), eq(CHECK_DATE), eq(10)))
        .thenReturn(List.of());

    var results = service.runChecksAsOf(CHECK_DATE);

    var modelResult = results.stream().filter(r -> r.checkType() == MODEL_PORTFOLIO).findFirst();
    assertThat(modelResult).isPresent();
  }

  @Test
  void handlesZeroTotalNav() {
    skipOtherFunds(TUK75);

    given(fundNavQueryService.findLatestNavPerUnit(TUK75.getCode(), CHECK_DATE))
        .willReturn(Optional.of(new BigDecimal("10.10")));
    given(fundNavQueryService.findLatestNavPerUnit(TUK75.getCode(), PREVIOUS_DATE))
        .willReturn(Optional.of(new BigDecimal("10.00")));

    var allocation =
        ModelPortfolioAllocation.builder()
            .fund(TUK75)
            .isin("IE00B4L5Y983")
            .weight(new BigDecimal("1.00"))
            .effectiveDate(LocalDate.of(2026, 1, 1))
            .build();
    given(modelPortfolioAllocationRepository.findLatestByFundAsOf(TUK75, CHECK_DATE))
        .willReturn(List.of(allocation));

    given(fundPositionRepository.findByNavDateAndFundAndAccountType(CHECK_DATE, TUK75, SECURITY))
        .willReturn(List.of());
    given(
            fundPositionRepository.sumMarketValueByFundAndAccountTypes(
                TUK75, CHECK_DATE, List.of(SECURITY, CASH, RECEIVABLES, LIABILITY)))
        .willReturn(ZERO);
    given(
            fundPositionRepository.sumMarketValueByFundAndAccountTypes(
                TUK75, CHECK_DATE, List.of(CASH)))
        .willReturn(ZERO);

    given(positionPriceResolver.resolve(eq("IE00B4L5Y983"), eq(CHECK_DATE), any(Instant.class)))
        .willReturn(Optional.of(resolvedPrice("102.00")));
    given(positionPriceResolver.resolve(eq("IE00B4L5Y983"), eq(PREVIOUS_DATE), any(Instant.class)))
        .willReturn(Optional.of(resolvedPrice("100.00")));

    given(eventRepository.findMostRecentEvents(eq(TUK75), any(), eq(CHECK_DATE), eq(10)))
        .willReturn(List.of());

    var results = service.runChecksAsOf(CHECK_DATE);

    var modelResult = results.stream().filter(r -> r.checkType() == MODEL_PORTFOLIO).findFirst();
    assertThat(modelResult).isPresent();
    assertThat(modelResult.get().cashDrag()).isEqualByComparingTo(ZERO);
  }

  @Test
  void savesEventWithConsecutiveBreachDays() {
    setupFundData(TUK75);

    service.runChecksAsOf(CHECK_DATE);

    verify(eventRepository).save(any(TrackingDifferenceEvent.class));
  }

  @Test
  void usesCutoffAdjustedPriceForSecurityReturn() {
    skipOtherFunds(TUK75);

    given(fundNavQueryService.findLatestNavPerUnit(TUK75.getCode(), CHECK_DATE))
        .willReturn(Optional.of(new BigDecimal("10.10")));
    given(fundNavQueryService.findLatestNavPerUnit(TUK75.getCode(), PREVIOUS_DATE))
        .willReturn(Optional.of(new BigDecimal("10.00")));

    var allocation =
        ModelPortfolioAllocation.builder()
            .fund(TUK75)
            .isin("IE00B4L5Y983")
            .weight(new BigDecimal("1.00"))
            .effectiveDate(LocalDate.of(2026, 1, 1))
            .build();
    given(modelPortfolioAllocationRepository.findLatestByFundAsOf(TUK75, CHECK_DATE))
        .willReturn(List.of(allocation));

    given(positionPriceResolver.resolve(eq("IE00B4L5Y983"), eq(CHECK_DATE), any(Instant.class)))
        .willReturn(Optional.of(resolvedPrice("101.00")));
    given(positionPriceResolver.resolve(eq("IE00B4L5Y983"), eq(PREVIOUS_DATE), any(Instant.class)))
        .willReturn(Optional.of(resolvedPrice("100.00")));

    var todayPosition =
        FundPosition.builder()
            .fund(TUK75)
            .navDate(CHECK_DATE)
            .accountType(SECURITY)
            .accountId("IE00B4L5Y983")
            .marketValue(new BigDecimal("950000"))
            .build();
    given(fundPositionRepository.findByNavDateAndFundAndAccountType(CHECK_DATE, TUK75, SECURITY))
        .willReturn(List.of(todayPosition));

    given(
            fundPositionRepository.sumMarketValueByFundAndAccountTypes(
                TUK75, CHECK_DATE, List.of(SECURITY, CASH, RECEIVABLES, LIABILITY)))
        .willReturn(new BigDecimal("1000000"));
    given(
            fundPositionRepository.sumMarketValueByFundAndAccountTypes(
                TUK75, CHECK_DATE, List.of(CASH)))
        .willReturn(new BigDecimal("50000"));

    given(eventRepository.findMostRecentEvents(eq(TUK75), any(), eq(CHECK_DATE), eq(10)))
        .willReturn(List.of());

    var results = service.runChecksAsOf(CHECK_DATE);

    var modelResult = results.stream().filter(r -> r.checkType() == MODEL_PORTFOLIO).findFirst();
    assertThat(modelResult).isPresent();
    // Cutoff-adjusted prices: (101 - 100) / 100 = 0.01
    assertThat(modelResult.get().benchmarkReturn()).isEqualByComparingTo(new BigDecimal("0.01"));
  }

  @Test
  void throwsWhenSecurityPriceDataIncomplete() {
    skipOtherFunds(TUK75);

    given(fundNavQueryService.findLatestNavPerUnit(TUK75.getCode(), CHECK_DATE))
        .willReturn(Optional.of(new BigDecimal("10.10")));
    given(fundNavQueryService.findLatestNavPerUnit(TUK75.getCode(), PREVIOUS_DATE))
        .willReturn(Optional.of(new BigDecimal("10.00")));

    var allocation1 =
        ModelPortfolioAllocation.builder()
            .fund(TUK75)
            .isin("IE00B4L5Y983")
            .weight(new BigDecimal("0.70"))
            .effectiveDate(LocalDate.of(2026, 1, 1))
            .build();
    var allocation2 =
        ModelPortfolioAllocation.builder()
            .fund(TUK75)
            .isin("IE00MISSING1")
            .weight(new BigDecimal("0.30"))
            .effectiveDate(LocalDate.of(2026, 1, 1))
            .build();
    given(modelPortfolioAllocationRepository.findLatestByFundAsOf(TUK75, CHECK_DATE))
        .willReturn(List.of(allocation1, allocation2));

    given(fundPositionRepository.findByNavDateAndFundAndAccountType(CHECK_DATE, TUK75, SECURITY))
        .willReturn(List.of());
    given(
            fundPositionRepository.sumMarketValueByFundAndAccountTypes(
                TUK75, CHECK_DATE, List.of(SECURITY, CASH, RECEIVABLES, LIABILITY)))
        .willReturn(new BigDecimal("1000000"));
    given(
            fundPositionRepository.sumMarketValueByFundAndAccountTypes(
                TUK75, CHECK_DATE, List.of(CASH)))
        .willReturn(new BigDecimal("50000"));

    given(positionPriceResolver.resolve(eq("IE00B4L5Y983"), eq(CHECK_DATE), any(Instant.class)))
        .willReturn(Optional.of(resolvedPrice("102.00")));
    given(positionPriceResolver.resolve(eq("IE00B4L5Y983"), eq(PREVIOUS_DATE), any(Instant.class)))
        .willReturn(Optional.of(resolvedPrice("100.00")));
    given(positionPriceResolver.resolve(eq("IE00MISSING1"), any(LocalDate.class), any()))
        .willReturn(Optional.empty());

    assertThatThrownBy(() -> service.runChecksAsOf(CHECK_DATE))
        .isInstanceOf(TrackingDifferenceService.IncompletePriceDataException.class)
        .hasMessageContaining("IE00MISSING1");
  }

  @Test
  void aPriceCarriedForwardFromAnEarlierDateIsWarnedAboutButDoesNotBlockTheCheck() {
    skipOtherFunds(TUK75);

    given(fundNavQueryService.findLatestNavPerUnit(TUK75.getCode(), CHECK_DATE))
        .willReturn(Optional.of(new BigDecimal("10.10")));
    given(fundNavQueryService.findLatestNavPerUnit(TUK75.getCode(), PREVIOUS_DATE))
        .willReturn(Optional.of(new BigDecimal("10.00")));

    given(modelPortfolioAllocationRepository.findLatestByFundAsOf(TUK75, CHECK_DATE))
        .willReturn(
            List.of(
                ModelPortfolioAllocation.builder()
                    .fund(TUK75)
                    .isin("IE00STALE")
                    .weight(new BigDecimal("1.00"))
                    .effectiveDate(LocalDate.of(2026, 1, 1))
                    .build()));
    given(fundPositionRepository.findByNavDateAndFundAndAccountType(CHECK_DATE, TUK75, SECURITY))
        .willReturn(
            List.of(
                FundPosition.builder()
                    .fund(TUK75)
                    .navDate(CHECK_DATE)
                    .accountType(SECURITY)
                    .accountId("IE00STALE")
                    .marketValue(new BigDecimal("1000000"))
                    .build()));
    given(
            fundPositionRepository.sumMarketValueByFundAndAccountTypes(
                TUK75, CHECK_DATE, List.of(SECURITY, CASH, RECEIVABLES, LIABILITY)))
        .willReturn(new BigDecimal("1000000"));
    given(
            fundPositionRepository.sumMarketValueByFundAndAccountTypes(
                TUK75, CHECK_DATE, List.of(CASH)))
        .willReturn(ZERO);

    // A fund that did not deal on the check date has no price for it, so the provider carries the
    // last one forward. That is the only available answer and it self-corrects when pricing
    // resumes, so it is worth saying out loud but must not stop the check.
    given(positionPriceResolver.resolve(eq("IE00STALE"), eq(CHECK_DATE), any(Instant.class)))
        .willReturn(
            Optional.of(
                ResolvedPrice.builder()
                    .usedPrice(new BigDecimal("102.00"))
                    .validationStatus(ValidationStatus.OK)
                    .priceDate(CHECK_DATE.minusDays(3))
                    .build()));
    given(positionPriceResolver.resolve(eq("IE00STALE"), eq(PREVIOUS_DATE), any(Instant.class)))
        .willReturn(Optional.of(resolvedPrice("100.00")));

    given(eventRepository.findMostRecentEvents(eq(TUK75), any(), eq(CHECK_DATE), eq(10)))
        .willReturn(List.of());

    var results = service.runChecksAsOf(CHECK_DATE);

    assertThat(results).anyMatch(r -> r.checkType() == MODEL_PORTFOLIO);
  }

  @Test
  void throwsWhenAModelInstrumentHasAZeroAnchorPrice() {
    skipOtherFunds(TUK75);

    given(fundNavQueryService.findLatestNavPerUnit(TUK75.getCode(), CHECK_DATE))
        .willReturn(Optional.of(new BigDecimal("10.10")));
    given(fundNavQueryService.findLatestNavPerUnit(TUK75.getCode(), PREVIOUS_DATE))
        .willReturn(Optional.of(new BigDecimal("10.00")));

    var allocation1 =
        ModelPortfolioAllocation.builder()
            .fund(TUK75)
            .isin("IE00B4L5Y983")
            .weight(new BigDecimal("0.70"))
            .effectiveDate(LocalDate.of(2026, 1, 1))
            .build();
    var allocation2 =
        ModelPortfolioAllocation.builder()
            .fund(TUK75)
            .isin("IE00ZEROANCHOR")
            .weight(new BigDecimal("0.30"))
            .effectiveDate(LocalDate.of(2026, 1, 1))
            .build();
    given(modelPortfolioAllocationRepository.findLatestByFundAsOf(TUK75, CHECK_DATE))
        .willReturn(List.of(allocation1, allocation2));

    given(fundPositionRepository.findByNavDateAndFundAndAccountType(CHECK_DATE, TUK75, SECURITY))
        .willReturn(List.of());
    given(
            fundPositionRepository.sumMarketValueByFundAndAccountTypes(
                TUK75, CHECK_DATE, List.of(SECURITY, CASH, RECEIVABLES, LIABILITY)))
        .willReturn(new BigDecimal("1000000"));
    given(
            fundPositionRepository.sumMarketValueByFundAndAccountTypes(
                TUK75, CHECK_DATE, List.of(CASH)))
        .willReturn(new BigDecimal("50000"));

    given(positionPriceResolver.resolve(eq("IE00B4L5Y983"), eq(CHECK_DATE), any(Instant.class)))
        .willReturn(Optional.of(resolvedPrice("102.00")));
    given(positionPriceResolver.resolve(eq("IE00B4L5Y983"), eq(PREVIOUS_DATE), any(Instant.class)))
        .willReturn(Optional.of(resolvedPrice("100.00")));
    given(positionPriceResolver.resolve(eq("IE00ZEROANCHOR"), eq(CHECK_DATE), any(Instant.class)))
        .willReturn(Optional.of(resolvedPrice("51.00")));
    given(
            positionPriceResolver.resolve(
                eq("IE00ZEROANCHOR"), eq(PREVIOUS_DATE), any(Instant.class)))
        .willReturn(Optional.of(resolvedPrice("0.00")));

    // A zero anchor is not a price: nothing can be divided by it, so the calculator drops the
    // instrument and its 30% model weight silently leaves the benchmark return with it.
    assertThatThrownBy(() -> service.runChecksAsOf(CHECK_DATE))
        .isInstanceOf(TrackingDifferenceService.IncompletePriceDataException.class)
        .hasMessageContaining("IE00ZEROANCHOR");
  }

  @Test
  void anIncomingTransitionLegTheFundHasNotBoughtYetNeedsNoPriceOfOurs() {
    skipOtherFunds(TUK75);

    given(fundNavQueryService.findLatestNavPerUnit(TUK75.getCode(), CHECK_DATE))
        .willReturn(Optional.of(new BigDecimal("10.10")));
    given(fundNavQueryService.findLatestNavPerUnit(TUK75.getCode(), PREVIOUS_DATE))
        .willReturn(Optional.of(new BigDecimal("10.00")));

    given(modelPortfolioAllocationRepository.findLatestByFundAsOf(TUK75, CHECK_DATE))
        .willReturn(
            List.of(
                ModelPortfolioAllocation.builder()
                    .fund(TUK75)
                    .isin("IE00NEW")
                    .weight(new BigDecimal("1.00"))
                    .effectiveDate(LocalDate.of(2026, 4, 1))
                    .build()));
    given(modelPortfolioAllocationRepository.findPreviousByFundAsOf(TUK75, CHECK_DATE))
        .willReturn(
            List.of(
                ModelPortfolioAllocation.builder()
                    .fund(TUK75)
                    .isin("IE00OLD")
                    .weight(new BigDecimal("1.00"))
                    .effectiveDate(LocalDate.of(2026, 1, 1))
                    .build()));

    // The model has adopted IE00NEW but the fund still holds only IE00OLD, so IE00NEW has no
    // price of ours yet. Gating on the raw model would abandon the whole fund's check over an
    // instrument that carries no weight in the portfolio.
    givenTheFundHeldAllDay(
        List.of(
            FundPosition.builder()
                .fund(TUK75)
                .navDate(CHECK_DATE)
                .accountType(SECURITY)
                .accountId("IE00OLD")
                .marketValue(new BigDecimal("500000"))
                .build()));
    given(
            fundPositionRepository.sumMarketValueByFundAndAccountTypes(
                TUK75, CHECK_DATE, List.of(SECURITY, CASH, RECEIVABLES, LIABILITY)))
        .willReturn(new BigDecimal("1000000"));
    given(
            fundPositionRepository.sumMarketValueByFundAndAccountTypes(
                TUK75, CHECK_DATE, List.of(CASH)))
        .willReturn(new BigDecimal("500000"));

    given(positionPriceResolver.resolve(eq("IE00NEW"), any(LocalDate.class), any()))
        .willReturn(Optional.empty());
    given(positionPriceResolver.resolve(eq("IE00OLD"), eq(CHECK_DATE), any(Instant.class)))
        .willReturn(Optional.of(resolvedPrice("51.00")));
    given(positionPriceResolver.resolve(eq("IE00OLD"), eq(PREVIOUS_DATE), any(Instant.class)))
        .willReturn(Optional.of(resolvedPrice("50.00")));

    given(eventRepository.findMostRecentEvents(eq(TUK75), any(), eq(CHECK_DATE), eq(10)))
        .willReturn(List.of());

    var results = service.runChecksAsOf(CHECK_DATE);

    var modelResult =
        results.stream().filter(r -> r.checkType() == MODEL_PORTFOLIO).findFirst().orElseThrow();
    var oldAttr =
        modelResult.securityAttributions().stream()
            .filter(a -> a.isin().equals("IE00OLD"))
            .findFirst()
            .orElseThrow();
    assertThat(oldAttr.modelWeight()).isEqualByComparingTo(BigDecimal.ONE);
    assertThat(oldAttr.actualWeight()).isEqualByComparingTo(BigDecimal.ONE);
  }

  private void setupFundData(TulevaFund fund) {
    skipOtherFunds(fund);

    given(fundNavQueryService.findLatestNavPerUnit(fund.getCode(), CHECK_DATE))
        .willReturn(Optional.of(new BigDecimal("10.10")));
    given(fundNavQueryService.findLatestNavPerUnit(fund.getCode(), PREVIOUS_DATE))
        .willReturn(Optional.of(new BigDecimal("10.00")));

    var allocation =
        ModelPortfolioAllocation.builder()
            .fund(fund)
            .isin("IE00B4L5Y983")
            .weight(new BigDecimal("1.00"))
            .effectiveDate(LocalDate.of(2026, 1, 1))
            .build();
    given(modelPortfolioAllocationRepository.findLatestByFundAsOf(fund, CHECK_DATE))
        .willReturn(List.of(allocation));

    given(positionPriceResolver.resolve(eq("IE00B4L5Y983"), eq(CHECK_DATE), any(Instant.class)))
        .willReturn(Optional.of(resolvedPrice("102.00")));
    given(positionPriceResolver.resolve(eq("IE00B4L5Y983"), eq(PREVIOUS_DATE), any(Instant.class)))
        .willReturn(Optional.of(resolvedPrice("100.00")));

    var position =
        FundPosition.builder()
            .fund(fund)
            .navDate(CHECK_DATE)
            .accountType(SECURITY)
            .accountId("IE00B4L5Y983")
            .marketValue(new BigDecimal("950000"))
            .build();
    given(fundPositionRepository.findByNavDateAndFundAndAccountType(CHECK_DATE, fund, SECURITY))
        .willReturn(List.of(position));

    given(
            fundPositionRepository.sumMarketValueByFundAndAccountTypes(
                fund, CHECK_DATE, List.of(SECURITY, CASH, RECEIVABLES, LIABILITY)))
        .willReturn(new BigDecimal("1000000"));
    lenient()
        .when(
            fundPositionRepository.sumMarketValueByFundAndAccountTypes(
                fund, PREVIOUS_DATE, List.of(SECURITY, CASH, RECEIVABLES, LIABILITY)))
        .thenReturn(new BigDecimal("1000000"));
    given(
            fundPositionRepository.sumMarketValueByFundAndAccountTypes(
                fund, CHECK_DATE, List.of(CASH)))
        .willReturn(new BigDecimal("50000"));

    lenient()
        .when(eventRepository.findMostRecentEvents(eq(fund), any(), eq(CHECK_DATE), eq(10)))
        .thenReturn(List.of());
  }

  private void setupFundDataForFund(TulevaFund fund) {
    var allocation =
        ModelPortfolioAllocation.builder()
            .fund(fund)
            .isin("IE00B4L5Y983")
            .weight(new BigDecimal("1.00"))
            .effectiveDate(LocalDate.of(2026, 1, 1))
            .build();
    given(modelPortfolioAllocationRepository.findLatestByFundAsOf(fund, CHECK_DATE))
        .willReturn(List.of(allocation));

    given(positionPriceResolver.resolve(eq("IE00B4L5Y983"), eq(CHECK_DATE), any(Instant.class)))
        .willReturn(Optional.of(resolvedPrice("102.00")));
    given(positionPriceResolver.resolve(eq("IE00B4L5Y983"), eq(PREVIOUS_DATE), any(Instant.class)))
        .willReturn(Optional.of(resolvedPrice("100.00")));

    var position =
        FundPosition.builder()
            .fund(fund)
            .navDate(CHECK_DATE)
            .accountType(SECURITY)
            .accountId("IE00B4L5Y983")
            .marketValue(new BigDecimal("950000"))
            .build();
    given(fundPositionRepository.findByNavDateAndFundAndAccountType(CHECK_DATE, fund, SECURITY))
        .willReturn(List.of(position));

    given(
            fundPositionRepository.sumMarketValueByFundAndAccountTypes(
                fund, CHECK_DATE, List.of(SECURITY, CASH, RECEIVABLES, LIABILITY)))
        .willReturn(new BigDecimal("1000000"));
    given(
            fundPositionRepository.sumMarketValueByFundAndAccountTypes(
                fund, CHECK_DATE, List.of(CASH)))
        .willReturn(new BigDecimal("50000"));

    given(eventRepository.findMostRecentEvents(eq(fund), any(), eq(CHECK_DATE), eq(10)))
        .willReturn(List.of());
  }

  private FundPosition positionFor(String isin, LocalDate navDate) {
    return FundPosition.builder()
        .fund(TUK75)
        .navDate(navDate)
        .accountType(SECURITY)
        .accountId(isin)
        .marketValue(new BigDecimal("1000000"))
        .build();
  }

  private void setupTradeDayScenario() {
    skipOtherFunds(TUK75);

    given(fundNavQueryService.findLatestNavPerUnit(TUK75.getCode(), CHECK_DATE))
        .willReturn(Optional.of(new BigDecimal("10.023")));
    given(fundNavQueryService.findLatestNavPerUnit(TUK75.getCode(), PREVIOUS_DATE))
        .willReturn(Optional.of(new BigDecimal("10.00")));

    var newIsin = "IE000NEW";
    var oldIsin = "IE000OLD";
    given(modelPortfolioAllocationRepository.findLatestByFundAsOf(TUK75, CHECK_DATE))
        .willReturn(
            List.of(
                ModelPortfolioAllocation.builder()
                    .fund(TUK75)
                    .isin(newIsin)
                    .weight(new BigDecimal("1.00"))
                    .effectiveDate(LocalDate.of(2026, 1, 1))
                    .build()));

    // Model (newly bought) instrument moved +0.81%; the fund earned 0 on it intraday (bought MOC).
    given(positionPriceResolver.resolve(eq(newIsin), eq(CHECK_DATE), any(Instant.class)))
        .willReturn(Optional.of(resolvedPrice("100.81")));
    given(positionPriceResolver.resolve(eq(newIsin), eq(PREVIOUS_DATE), any(Instant.class)))
        .willReturn(Optional.of(resolvedPrice("100.00")));
    // Begin-of-day (held, then sold at close) instrument moved +0.23%, matching the realised NAV.
    // Lenient: the begin-of-day-unavailable test skips the BOD build, so these go unused there.
    lenient()
        .when(positionPriceResolver.resolve(eq(oldIsin), eq(CHECK_DATE), any(Instant.class)))
        .thenReturn(Optional.of(resolvedPrice("100.23")));
    lenient()
        .when(positionPriceResolver.resolve(eq(oldIsin), eq(PREVIOUS_DATE), any(Instant.class)))
        .thenReturn(Optional.of(resolvedPrice("100.00")));

    // End-of-day (post-trade) positions on checkDate: the new instrument.
    given(fundPositionRepository.findByNavDateAndFundAndAccountType(CHECK_DATE, TUK75, SECURITY))
        .willReturn(
            List.of(
                FundPosition.builder()
                    .fund(TUK75)
                    .navDate(CHECK_DATE)
                    .accountType(SECURITY)
                    .accountId(newIsin)
                    .marketValue(new BigDecimal("1000000"))
                    .build()));
    given(
            fundPositionRepository.sumMarketValueByFundAndAccountTypes(
                TUK75, CHECK_DATE, List.of(SECURITY, CASH, RECEIVABLES, LIABILITY)))
        .willReturn(new BigDecimal("1000000"));
    given(
            fundPositionRepository.sumMarketValueByFundAndAccountTypes(
                TUK75, CHECK_DATE, List.of(CASH)))
        .willReturn(ZERO);

    // Begin-of-day (pre-trade) positions on the previous fund NAV date: the old instrument.
    given(fundPositionRepository.findByNavDateAndFundAndAccountType(PREVIOUS_DATE, TUK75, SECURITY))
        .willReturn(
            List.of(
                FundPosition.builder()
                    .fund(TUK75)
                    .navDate(PREVIOUS_DATE)
                    .accountType(SECURITY)
                    .accountId(oldIsin)
                    .marketValue(new BigDecimal("1000000"))
                    .build()));
    given(
            fundPositionRepository.sumMarketValueByFundAndAccountTypes(
                TUK75, PREVIOUS_DATE, List.of(SECURITY, CASH, RECEIVABLES, LIABILITY)))
        .willReturn(new BigDecimal("1000000"));

    lenient()
        .when(eventRepository.findMostRecentEvents(eq(TUK75), any(), eq(CHECK_DATE), eq(10)))
        .thenReturn(List.of());
  }

  private void setupBenchmarkData(String key) {
    given(fundValueProvider.getLatestValue(key, CHECK_DATE))
        .willReturn(Optional.of(fundValue("1050.00")));
    given(fundValueProvider.getLatestValue(key, PREVIOUS_DATE))
        .willReturn(Optional.of(fundValue("1000.00")));
  }

  private void skipOtherFunds(TulevaFund fund) {
    given(fundNavQueryService.findLatestNavDateOnOrBefore(fund.getCode(), CHECK_DATE))
        .willReturn(Optional.of(CHECK_DATE));
    for (var f : TulevaFund.values()) {
      if (f != fund) {
        given(fundNavQueryService.findLatestNavDateOnOrBefore(f.getCode(), CHECK_DATE))
            .willReturn(Optional.empty());
      }
    }
  }

  private TrackingDifferenceEvent breachEvent(LocalDate date, BigDecimal td) {
    return TrackingDifferenceEvent.builder()
        .fund(TUK75)
        .checkDate(date)
        .checkType(MODEL_PORTFOLIO)
        .trackingDifference(td)
        .fundReturn(new BigDecimal("0.01"))
        .benchmarkReturn(new BigDecimal("0.008"))
        .breach(true)
        .consecutiveBreachDays(1)
        .build();
  }

  private TrackingDifferenceEvent breachEventWithAttribution(
      LocalDate date, BigDecimal td, String isin, BigDecimal contribution) {
    return TrackingDifferenceEvent.builder()
        .fund(TUK75)
        .checkDate(date)
        .checkType(MODEL_PORTFOLIO)
        .trackingDifference(td)
        .fundReturn(new BigDecimal("0.01"))
        .benchmarkReturn(new BigDecimal("0.008"))
        .breach(true)
        .consecutiveBreachDays(1)
        .result(
            Map.of(
                "securityAttributions",
                List.of(Map.of("isin", isin, "contribution", contribution)),
                "cashDrag",
                new BigDecimal("-0.0001"),
                "feeDrag",
                new BigDecimal("-0.00005"),
                "residual",
                BigDecimal.ZERO))
        .createdAt(java.time.Instant.now())
        .build();
  }

  private TrackingDifferenceEvent nonBreachEvent(LocalDate date) {
    return TrackingDifferenceEvent.builder()
        .fund(TUK75)
        .checkDate(date)
        .checkType(MODEL_PORTFOLIO)
        .trackingDifference(new BigDecimal("0.0005"))
        .fundReturn(new BigDecimal("0.01"))
        .benchmarkReturn(new BigDecimal("0.0095"))
        .breach(false)
        .consecutiveBreachDays(0)
        .build();
  }

  private TrackingDifferenceEvent navResidualBreachEvent(LocalDate date) {
    return TrackingDifferenceEvent.builder()
        .fund(TUK75)
        .checkDate(date)
        .checkType(MODEL_PORTFOLIO)
        .trackingDifference(new BigDecimal("0.0005"))
        .fundReturn(new BigDecimal("0.01"))
        .benchmarkReturn(new BigDecimal("0.0095"))
        .breach(false)
        .consecutiveBreachDays(0)
        .result(Map.<String, Object>of("navResidualBreach", Boolean.TRUE))
        .build();
  }

  private FundValue fundValue(String value) {
    return fundValue(value, CHECK_DATE);
  }

  private FundValue fundValue(String value, LocalDate date) {
    return new FundValue("test", date, new BigDecimal(value), "TEST", Instant.now());
  }

  private SourcedPrice feedPrice(String value, LocalDate date) {
    return new SourcedPrice(EODHD, fundValue(value, date));
  }

  @Test
  void blendsModelWeightsDuringInstrumentTransition() {
    skipOtherFunds(TUK75);

    given(fundNavQueryService.findLatestNavPerUnit(TUK75.getCode(), CHECK_DATE))
        .willReturn(Optional.of(new BigDecimal("10.10")));
    given(fundNavQueryService.findLatestNavPerUnit(TUK75.getCode(), PREVIOUS_DATE))
        .willReturn(Optional.of(new BigDecimal("10.00")));

    var currentAllocation =
        ModelPortfolioAllocation.builder()
            .fund(TUK75)
            .isin("IE00NEW")
            .weight(new BigDecimal("1.00"))
            .effectiveDate(LocalDate.of(2026, 4, 1))
            .build();
    given(modelPortfolioAllocationRepository.findLatestByFundAsOf(TUK75, CHECK_DATE))
        .willReturn(List.of(currentAllocation));

    var previousAllocation =
        ModelPortfolioAllocation.builder()
            .fund(TUK75)
            .isin("IE00OLD")
            .weight(new BigDecimal("1.00"))
            .effectiveDate(LocalDate.of(2026, 1, 1))
            .build();
    given(modelPortfolioAllocationRepository.findPreviousByFundAsOf(TUK75, CHECK_DATE))
        .willReturn(List.of(previousAllocation));

    var oldPosition =
        FundPosition.builder()
            .fund(TUK75)
            .navDate(CHECK_DATE)
            .accountType(SECURITY)
            .accountId("IE00OLD")
            .marketValue(new BigDecimal("500000"))
            .build();
    var newPosition =
        FundPosition.builder()
            .fund(TUK75)
            .navDate(CHECK_DATE)
            .accountType(SECURITY)
            .accountId("IE00NEW")
            .marketValue(new BigDecimal("500000"))
            .build();
    givenTheFundHeldAllDay(List.of(oldPosition, newPosition));

    given(
            fundPositionRepository.sumMarketValueByFundAndAccountTypes(
                TUK75, CHECK_DATE, List.of(SECURITY, CASH, RECEIVABLES, LIABILITY)))
        .willReturn(new BigDecimal("1000000"));
    given(
            fundPositionRepository.sumMarketValueByFundAndAccountTypes(
                TUK75, CHECK_DATE, List.of(CASH)))
        .willReturn(ZERO);

    given(positionPriceResolver.resolve(eq("IE00NEW"), eq(CHECK_DATE), any(Instant.class)))
        .willReturn(Optional.of(resolvedPrice("102.00")));
    given(positionPriceResolver.resolve(eq("IE00NEW"), eq(PREVIOUS_DATE), any(Instant.class)))
        .willReturn(Optional.of(resolvedPrice("100.00")));
    given(positionPriceResolver.resolve(eq("IE00OLD"), eq(CHECK_DATE), any(Instant.class)))
        .willReturn(Optional.of(resolvedPrice("51.00")));
    given(positionPriceResolver.resolve(eq("IE00OLD"), eq(PREVIOUS_DATE), any(Instant.class)))
        .willReturn(Optional.of(resolvedPrice("50.00")));

    given(eventRepository.findMostRecentEvents(eq(TUK75), any(), eq(CHECK_DATE), eq(10)))
        .willReturn(List.of());

    var results = service.runChecksAsOf(CHECK_DATE);

    var modelResult = results.stream().filter(r -> r.checkType() == MODEL_PORTFOLIO).findFirst();
    assertThat(modelResult).isPresent();
    assertThat(modelResult.get().securityAttributions()).hasSize(2);

    var oldAttr =
        modelResult.get().securityAttributions().stream()
            .filter(a -> a.isin().equals("IE00OLD"))
            .findFirst()
            .orElseThrow();
    assertThat(oldAttr.modelWeight()).isEqualByComparingTo(new BigDecimal("0.5"));
    assertThat(oldAttr.actualWeight()).isEqualByComparingTo(new BigDecimal("0.5"));
    assertThat(oldAttr.contribution()).isEqualByComparingTo(ZERO);

    var newAttr =
        modelResult.get().securityAttributions().stream()
            .filter(a -> a.isin().equals("IE00NEW"))
            .findFirst()
            .orElseThrow();
    assertThat(newAttr.modelWeight()).isEqualByComparingTo(new BigDecimal("0.5"));
    assertThat(newAttr.actualWeight()).isEqualByComparingTo(new BigDecimal("0.5"));
    assertThat(newAttr.contribution()).isEqualByComparingTo(ZERO);
  }

  @Test
  void doesNotThrowForInRunoffSecuritiesWithMissingPrices() {
    skipOtherFunds(TUK75);

    given(fundNavQueryService.findLatestNavPerUnit(TUK75.getCode(), CHECK_DATE))
        .willReturn(Optional.of(new BigDecimal("10.10")));
    given(fundNavQueryService.findLatestNavPerUnit(TUK75.getCode(), PREVIOUS_DATE))
        .willReturn(Optional.of(new BigDecimal("10.00")));

    var currentAllocation =
        ModelPortfolioAllocation.builder()
            .fund(TUK75)
            .isin("IE00NEW")
            .weight(new BigDecimal("1.00"))
            .effectiveDate(LocalDate.of(2026, 4, 1))
            .build();
    given(modelPortfolioAllocationRepository.findLatestByFundAsOf(TUK75, CHECK_DATE))
        .willReturn(List.of(currentAllocation));

    var previousAllocation =
        ModelPortfolioAllocation.builder()
            .fund(TUK75)
            .isin("IE00OLD")
            .weight(new BigDecimal("1.00"))
            .effectiveDate(LocalDate.of(2026, 1, 1))
            .build();
    // No transition here: this is about what an unpriced holding does to the sleeve total.
    // A runoff holding that IS a transition leg carries model weight and stops the check.
    given(modelPortfolioAllocationRepository.findPreviousByFundAsOf(TUK75, CHECK_DATE))
        .willReturn(List.of());

    var oldPosition =
        FundPosition.builder()
            .fund(TUK75)
            .navDate(CHECK_DATE)
            .accountType(SECURITY)
            .accountId("IE00OLD")
            .marketValue(new BigDecimal("100000"))
            .build();
    given(fundPositionRepository.findByNavDateAndFundAndAccountType(CHECK_DATE, TUK75, SECURITY))
        .willReturn(List.of(oldPosition));

    given(
            fundPositionRepository.sumMarketValueByFundAndAccountTypes(
                TUK75, CHECK_DATE, List.of(SECURITY, CASH, RECEIVABLES, LIABILITY)))
        .willReturn(new BigDecimal("1000000"));
    given(
            fundPositionRepository.sumMarketValueByFundAndAccountTypes(
                TUK75, CHECK_DATE, List.of(CASH)))
        .willReturn(new BigDecimal("900000"));

    given(positionPriceResolver.resolve(eq("IE00NEW"), eq(CHECK_DATE), any(Instant.class)))
        .willReturn(Optional.of(resolvedPrice("102.00")));
    given(positionPriceResolver.resolve(eq("IE00NEW"), eq(PREVIOUS_DATE), any(Instant.class)))
        .willReturn(Optional.of(resolvedPrice("100.00")));

    given(eventRepository.findMostRecentEvents(eq(TUK75), any(), eq(CHECK_DATE), eq(10)))
        .willReturn(List.of());

    var results = service.runChecksAsOf(CHECK_DATE);

    assertThat(results).isNotEmpty();
  }

  @Test
  void skipsBlendingWhenUnexpectedPositionHeld() {
    skipOtherFunds(TUK75);

    given(fundNavQueryService.findLatestNavPerUnit(TUK75.getCode(), CHECK_DATE))
        .willReturn(Optional.of(new BigDecimal("10.10")));
    given(fundNavQueryService.findLatestNavPerUnit(TUK75.getCode(), PREVIOUS_DATE))
        .willReturn(Optional.of(new BigDecimal("10.00")));

    var currentAllocation =
        ModelPortfolioAllocation.builder()
            .fund(TUK75)
            .isin("IE00NEW")
            .weight(new BigDecimal("1.00"))
            .effectiveDate(LocalDate.of(2026, 4, 1))
            .build();
    given(modelPortfolioAllocationRepository.findLatestByFundAsOf(TUK75, CHECK_DATE))
        .willReturn(List.of(currentAllocation));

    var previousAllocation =
        ModelPortfolioAllocation.builder()
            .fund(TUK75)
            .isin("IE00OLD")
            .weight(new BigDecimal("1.00"))
            .effectiveDate(LocalDate.of(2026, 1, 1))
            .build();
    given(modelPortfolioAllocationRepository.findPreviousByFundAsOf(TUK75, CHECK_DATE))
        .willReturn(List.of(previousAllocation));

    var oldPosition =
        FundPosition.builder()
            .fund(TUK75)
            .navDate(CHECK_DATE)
            .accountType(SECURITY)
            .accountId("IE00OLD")
            .marketValue(new BigDecimal("400000"))
            .build();
    var newPosition =
        FundPosition.builder()
            .fund(TUK75)
            .navDate(CHECK_DATE)
            .accountType(SECURITY)
            .accountId("IE00NEW")
            .marketValue(new BigDecimal("400000"))
            .build();
    var roguePosition =
        FundPosition.builder()
            .fund(TUK75)
            .navDate(CHECK_DATE)
            .accountType(SECURITY)
            .accountId("IE00ROGUE")
            .marketValue(new BigDecimal("200000"))
            .build();
    givenTheFundHeldAllDay(List.of(oldPosition, newPosition, roguePosition));

    given(
            fundPositionRepository.sumMarketValueByFundAndAccountTypes(
                TUK75, CHECK_DATE, List.of(SECURITY, CASH, RECEIVABLES, LIABILITY)))
        .willReturn(new BigDecimal("1000000"));
    given(
            fundPositionRepository.sumMarketValueByFundAndAccountTypes(
                TUK75, CHECK_DATE, List.of(CASH)))
        .willReturn(ZERO);

    given(positionPriceResolver.resolve(eq("IE00NEW"), eq(CHECK_DATE), any(Instant.class)))
        .willReturn(Optional.of(resolvedPrice("102.00")));
    given(positionPriceResolver.resolve(eq("IE00NEW"), eq(PREVIOUS_DATE), any(Instant.class)))
        .willReturn(Optional.of(resolvedPrice("100.00")));
    given(positionPriceResolver.resolve(eq("IE00OLD"), eq(CHECK_DATE), any(Instant.class)))
        .willReturn(Optional.of(resolvedPrice("51.00")));
    given(positionPriceResolver.resolve(eq("IE00OLD"), eq(PREVIOUS_DATE), any(Instant.class)))
        .willReturn(Optional.of(resolvedPrice("50.00")));

    given(eventRepository.findMostRecentEvents(eq(TUK75), any(), eq(CHECK_DATE), eq(10)))
        .willReturn(List.of());

    var results = service.runChecksAsOf(CHECK_DATE);

    var modelResult = results.stream().filter(r -> r.checkType() == MODEL_PORTFOLIO).findFirst();
    assertThat(modelResult).isPresent();

    var oldAttr =
        modelResult.get().securityAttributions().stream()
            .filter(a -> a.isin().equals("IE00OLD"))
            .findFirst()
            .orElseThrow();
    assertThat(oldAttr.modelWeight()).isEqualByComparingTo(ZERO);
  }

  @Test
  void blendsOnlyTransitioningInstrumentsKeepsStableWeights() {
    skipOtherFunds(TUK75);

    given(fundNavQueryService.findLatestNavPerUnit(TUK75.getCode(), CHECK_DATE))
        .willReturn(Optional.of(new BigDecimal("10.10")));
    given(fundNavQueryService.findLatestNavPerUnit(TUK75.getCode(), PREVIOUS_DATE))
        .willReturn(Optional.of(new BigDecimal("10.00")));

    var stableAlloc =
        ModelPortfolioAllocation.builder()
            .fund(TUK75)
            .isin("IE00STABLE")
            .weight(new BigDecimal("0.60"))
            .effectiveDate(LocalDate.of(2026, 4, 1))
            .build();
    var newAlloc =
        ModelPortfolioAllocation.builder()
            .fund(TUK75)
            .isin("IE00NEW")
            .weight(new BigDecimal("0.40"))
            .effectiveDate(LocalDate.of(2026, 4, 1))
            .build();
    given(modelPortfolioAllocationRepository.findLatestByFundAsOf(TUK75, CHECK_DATE))
        .willReturn(List.of(stableAlloc, newAlloc));

    var prevStableAlloc =
        ModelPortfolioAllocation.builder()
            .fund(TUK75)
            .isin("IE00STABLE")
            .weight(new BigDecimal("0.60"))
            .effectiveDate(LocalDate.of(2026, 1, 1))
            .build();
    var oldAlloc =
        ModelPortfolioAllocation.builder()
            .fund(TUK75)
            .isin("IE00OLD")
            .weight(new BigDecimal("0.40"))
            .effectiveDate(LocalDate.of(2026, 1, 1))
            .build();
    given(modelPortfolioAllocationRepository.findPreviousByFundAsOf(TUK75, CHECK_DATE))
        .willReturn(List.of(prevStableAlloc, oldAlloc));

    givenTheFundHeldAllDay(
        List.of(
            FundPosition.builder()
                .fund(TUK75)
                .navDate(CHECK_DATE)
                .accountType(SECURITY)
                .accountId("IE00STABLE")
                .marketValue(new BigDecimal("580000"))
                .build(),
            FundPosition.builder()
                .fund(TUK75)
                .navDate(CHECK_DATE)
                .accountType(SECURITY)
                .accountId("IE00NEW")
                .marketValue(new BigDecimal("200000"))
                .build(),
            FundPosition.builder()
                .fund(TUK75)
                .navDate(CHECK_DATE)
                .accountType(SECURITY)
                .accountId("IE00OLD")
                .marketValue(new BigDecimal("200000"))
                .build()));

    given(
            fundPositionRepository.sumMarketValueByFundAndAccountTypes(
                TUK75, CHECK_DATE, List.of(SECURITY, CASH, RECEIVABLES, LIABILITY)))
        .willReturn(new BigDecimal("1000000"));
    given(
            fundPositionRepository.sumMarketValueByFundAndAccountTypes(
                TUK75, CHECK_DATE, List.of(CASH)))
        .willReturn(new BigDecimal("20000"));

    given(positionPriceResolver.resolve(eq("IE00STABLE"), eq(CHECK_DATE), any(Instant.class)))
        .willReturn(Optional.of(resolvedPrice("100.00")));
    given(positionPriceResolver.resolve(eq("IE00STABLE"), eq(PREVIOUS_DATE), any(Instant.class)))
        .willReturn(Optional.of(resolvedPrice("99.00")));
    given(positionPriceResolver.resolve(eq("IE00NEW"), eq(CHECK_DATE), any(Instant.class)))
        .willReturn(Optional.of(resolvedPrice("50.00")));
    given(positionPriceResolver.resolve(eq("IE00NEW"), eq(PREVIOUS_DATE), any(Instant.class)))
        .willReturn(Optional.of(resolvedPrice("49.00")));
    given(positionPriceResolver.resolve(eq("IE00OLD"), eq(CHECK_DATE), any(Instant.class)))
        .willReturn(Optional.of(resolvedPrice("30.00")));
    given(positionPriceResolver.resolve(eq("IE00OLD"), eq(PREVIOUS_DATE), any(Instant.class)))
        .willReturn(Optional.of(resolvedPrice("29.50")));

    given(eventRepository.findMostRecentEvents(eq(TUK75), any(), eq(CHECK_DATE), eq(10)))
        .willReturn(List.of());

    var results = service.runChecksAsOf(CHECK_DATE);

    var modelResult = results.stream().filter(r -> r.checkType() == MODEL_PORTFOLIO).findFirst();
    assertThat(modelResult).isPresent();
    assertThat(modelResult.get().securityAttributions()).hasSize(3);

    var stableAttr =
        modelResult.get().securityAttributions().stream()
            .filter(a -> a.isin().equals("IE00STABLE"))
            .findFirst()
            .orElseThrow();
    // The two transition legs take 0.204082 each, so the settled leg gives up exactly that
    // much: 1 - 0.408164 = 0.591836. Before, it kept its full 0.60 and the model weighed
    // 1.008164 - more than the whole fund.
    assertThat(stableAttr.modelWeight()).isEqualByComparingTo(new BigDecimal("0.591836"));

    var newAttr =
        modelResult.get().securityAttributions().stream()
            .filter(a -> a.isin().equals("IE00NEW"))
            .findFirst()
            .orElseThrow();
    // transition ISIN: modelWeight is blended to actualWeight, now securities-only
    // (200000 / 980000 securities sleeve = 0.204082, was 0.2 on total-NAV basis)
    assertThat(newAttr.modelWeight()).isEqualByComparingTo(new BigDecimal("0.204082"));

    var oldAttr =
        modelResult.get().securityAttributions().stream()
            .filter(a -> a.isin().equals("IE00OLD"))
            .findFirst()
            .orElseThrow();
    assertThat(oldAttr.modelWeight()).isEqualByComparingTo(new BigDecimal("0.204082"));
  }

  @Test
  void stopsBlendingWhenOldInstrumentFullySold() {
    skipOtherFunds(TUK75);

    given(fundNavQueryService.findLatestNavPerUnit(TUK75.getCode(), CHECK_DATE))
        .willReturn(Optional.of(new BigDecimal("10.10")));
    given(fundNavQueryService.findLatestNavPerUnit(TUK75.getCode(), PREVIOUS_DATE))
        .willReturn(Optional.of(new BigDecimal("10.00")));

    var currentAllocation =
        ModelPortfolioAllocation.builder()
            .fund(TUK75)
            .isin("IE00NEW")
            .weight(new BigDecimal("1.00"))
            .effectiveDate(LocalDate.of(2026, 4, 1))
            .build();
    given(modelPortfolioAllocationRepository.findLatestByFundAsOf(TUK75, CHECK_DATE))
        .willReturn(List.of(currentAllocation));

    var previousAllocation =
        ModelPortfolioAllocation.builder()
            .fund(TUK75)
            .isin("IE00OLD")
            .weight(new BigDecimal("1.00"))
            .effectiveDate(LocalDate.of(2026, 1, 1))
            .build();
    given(modelPortfolioAllocationRepository.findPreviousByFundAsOf(TUK75, CHECK_DATE))
        .willReturn(List.of(previousAllocation));

    var newPosition =
        FundPosition.builder()
            .fund(TUK75)
            .navDate(CHECK_DATE)
            .accountType(SECURITY)
            .accountId("IE00NEW")
            .marketValue(new BigDecimal("950000"))
            .build();
    givenTheFundHeldAllDay(List.of(newPosition));

    given(
            fundPositionRepository.sumMarketValueByFundAndAccountTypes(
                TUK75, CHECK_DATE, List.of(SECURITY, CASH, RECEIVABLES, LIABILITY)))
        .willReturn(new BigDecimal("1000000"));
    given(
            fundPositionRepository.sumMarketValueByFundAndAccountTypes(
                TUK75, CHECK_DATE, List.of(CASH)))
        .willReturn(new BigDecimal("50000"));

    given(positionPriceResolver.resolve(eq("IE00NEW"), eq(CHECK_DATE), any(Instant.class)))
        .willReturn(Optional.of(resolvedPrice("102.00")));
    given(positionPriceResolver.resolve(eq("IE00NEW"), eq(PREVIOUS_DATE), any(Instant.class)))
        .willReturn(Optional.of(resolvedPrice("100.00")));

    given(eventRepository.findMostRecentEvents(eq(TUK75), any(), eq(CHECK_DATE), eq(10)))
        .willReturn(List.of());

    var results = service.runChecksAsOf(CHECK_DATE);

    var modelResult = results.stream().filter(r -> r.checkType() == MODEL_PORTFOLIO).findFirst();
    assertThat(modelResult).isPresent();
    assertThat(modelResult.get().securityAttributions()).hasSize(1);

    var newAttr = modelResult.get().securityAttributions().getFirst();
    assertThat(newAttr.isin()).isEqualTo("IE00NEW");
    assertThat(newAttr.modelWeight()).isEqualByComparingTo(new BigDecimal("1.00"));
  }

  @Test
  void skipsBlendingWhenNoPreviousAllocations() {
    skipOtherFunds(TUK75);

    given(fundNavQueryService.findLatestNavPerUnit(TUK75.getCode(), CHECK_DATE))
        .willReturn(Optional.of(new BigDecimal("10.10")));
    given(fundNavQueryService.findLatestNavPerUnit(TUK75.getCode(), PREVIOUS_DATE))
        .willReturn(Optional.of(new BigDecimal("10.00")));

    var allocation =
        ModelPortfolioAllocation.builder()
            .fund(TUK75)
            .isin("IE00A")
            .weight(new BigDecimal("1.00"))
            .effectiveDate(LocalDate.of(2026, 1, 1))
            .build();
    given(modelPortfolioAllocationRepository.findLatestByFundAsOf(TUK75, CHECK_DATE))
        .willReturn(List.of(allocation));
    given(modelPortfolioAllocationRepository.findPreviousByFundAsOf(TUK75, CHECK_DATE))
        .willReturn(List.of());

    givenTheFundHeldAllDay(
        List.of(
            FundPosition.builder()
                .fund(TUK75)
                .navDate(CHECK_DATE)
                .accountType(SECURITY)
                .accountId("IE00A")
                .marketValue(new BigDecimal("950000"))
                .build()));

    given(
            fundPositionRepository.sumMarketValueByFundAndAccountTypes(
                TUK75, CHECK_DATE, List.of(SECURITY, CASH, RECEIVABLES, LIABILITY)))
        .willReturn(new BigDecimal("1000000"));
    given(
            fundPositionRepository.sumMarketValueByFundAndAccountTypes(
                TUK75, CHECK_DATE, List.of(CASH)))
        .willReturn(new BigDecimal("50000"));

    given(positionPriceResolver.resolve(eq("IE00A"), eq(CHECK_DATE), any(Instant.class)))
        .willReturn(Optional.of(resolvedPrice("102.00")));
    given(positionPriceResolver.resolve(eq("IE00A"), eq(PREVIOUS_DATE), any(Instant.class)))
        .willReturn(Optional.of(resolvedPrice("100.00")));

    given(eventRepository.findMostRecentEvents(eq(TUK75), any(), eq(CHECK_DATE), eq(10)))
        .willReturn(List.of());

    var results = service.runChecksAsOf(CHECK_DATE);

    var modelResult = results.stream().filter(r -> r.checkType() == MODEL_PORTFOLIO).findFirst();
    assertThat(modelResult).isPresent();

    var attr = modelResult.get().securityAttributions().getFirst();
    assertThat(attr.modelWeight()).isEqualByComparingTo(new BigDecimal("1.00"));
  }

  @Test
  void skipsBlendingWhenRebalanceOnlyNoInstrumentChange() {
    skipOtherFunds(TUK75);

    given(fundNavQueryService.findLatestNavPerUnit(TUK75.getCode(), CHECK_DATE))
        .willReturn(Optional.of(new BigDecimal("10.10")));
    given(fundNavQueryService.findLatestNavPerUnit(TUK75.getCode(), PREVIOUS_DATE))
        .willReturn(Optional.of(new BigDecimal("10.00")));

    var currentA =
        ModelPortfolioAllocation.builder()
            .fund(TUK75)
            .isin("IE00A")
            .weight(new BigDecimal("0.60"))
            .effectiveDate(LocalDate.of(2026, 4, 1))
            .build();
    var currentB =
        ModelPortfolioAllocation.builder()
            .fund(TUK75)
            .isin("IE00B")
            .weight(new BigDecimal("0.40"))
            .effectiveDate(LocalDate.of(2026, 4, 1))
            .build();
    given(modelPortfolioAllocationRepository.findLatestByFundAsOf(TUK75, CHECK_DATE))
        .willReturn(List.of(currentA, currentB));

    var prevA =
        ModelPortfolioAllocation.builder()
            .fund(TUK75)
            .isin("IE00A")
            .weight(new BigDecimal("0.50"))
            .effectiveDate(LocalDate.of(2026, 1, 1))
            .build();
    var prevB =
        ModelPortfolioAllocation.builder()
            .fund(TUK75)
            .isin("IE00B")
            .weight(new BigDecimal("0.50"))
            .effectiveDate(LocalDate.of(2026, 1, 1))
            .build();
    given(modelPortfolioAllocationRepository.findPreviousByFundAsOf(TUK75, CHECK_DATE))
        .willReturn(List.of(prevA, prevB));

    givenTheFundHeldAllDay(
        List.of(
            FundPosition.builder()
                .fund(TUK75)
                .navDate(CHECK_DATE)
                .accountType(SECURITY)
                .accountId("IE00A")
                .marketValue(new BigDecimal("550000"))
                .build(),
            FundPosition.builder()
                .fund(TUK75)
                .navDate(CHECK_DATE)
                .accountType(SECURITY)
                .accountId("IE00B")
                .marketValue(new BigDecimal("450000"))
                .build()));

    given(
            fundPositionRepository.sumMarketValueByFundAndAccountTypes(
                TUK75, CHECK_DATE, List.of(SECURITY, CASH, RECEIVABLES, LIABILITY)))
        .willReturn(new BigDecimal("1000000"));
    given(
            fundPositionRepository.sumMarketValueByFundAndAccountTypes(
                TUK75, CHECK_DATE, List.of(CASH)))
        .willReturn(ZERO);

    given(positionPriceResolver.resolve(eq("IE00A"), eq(CHECK_DATE), any(Instant.class)))
        .willReturn(Optional.of(resolvedPrice("102.00")));
    given(positionPriceResolver.resolve(eq("IE00A"), eq(PREVIOUS_DATE), any(Instant.class)))
        .willReturn(Optional.of(resolvedPrice("100.00")));
    given(positionPriceResolver.resolve(eq("IE00B"), eq(CHECK_DATE), any(Instant.class)))
        .willReturn(Optional.of(resolvedPrice("51.00")));
    given(positionPriceResolver.resolve(eq("IE00B"), eq(PREVIOUS_DATE), any(Instant.class)))
        .willReturn(Optional.of(resolvedPrice("50.00")));

    given(eventRepository.findMostRecentEvents(eq(TUK75), any(), eq(CHECK_DATE), eq(10)))
        .willReturn(List.of());

    var results = service.runChecksAsOf(CHECK_DATE);

    var modelResult = results.stream().filter(r -> r.checkType() == MODEL_PORTFOLIO).findFirst();
    assertThat(modelResult).isPresent();

    var attrA =
        modelResult.get().securityAttributions().stream()
            .filter(a -> a.isin().equals("IE00A"))
            .findFirst()
            .orElseThrow();
    assertThat(attrA.modelWeight()).isEqualByComparingTo(new BigDecimal("0.60"));

    var attrB =
        modelResult.get().securityAttributions().stream()
            .filter(a -> a.isin().equals("IE00B"))
            .findFirst()
            .orElseThrow();
    assertThat(attrB.modelWeight()).isEqualByComparingTo(new BigDecimal("0.40"));
  }

  private ResolvedPrice resolvedPrice(String value) {
    return ResolvedPrice.builder()
        .usedPrice(new BigDecimal(value))
        .validationStatus(ValidationStatus.OK)
        .build();
  }

  @Test
  void backfillChecksProcessesDaysBackThroughToday() {
    service.backfillChecks(2);

    verify(fundNavQueryService, times(3 * TulevaFund.values().length))
        .findLatestNavDateOnOrBefore(anyString(), any(LocalDate.class));
  }

  @Test
  void backfillChecksCarriesOnPastADateItCannotPriceAndHandsBackEveryDateItDidRerun() {
    var unpriceableDate = LocalDate.of(2026, 4, 8);
    givenAnUnpriceableHoldingOn(unpriceableDate, LocalDate.of(2026, 4, 7));
    givenACheckableFundOn(CHECK_DATE, PREVIOUS_DATE);
    given(fundNavQueryService.findLatestNavDateOnOrBefore(TUK75.getCode(), unpriceableDate))
        .willReturn(Optional.of(unpriceableDate));
    given(fundNavQueryService.findLatestNavDateOnOrBefore(TUK75.getCode(), CHECK_DATE))
        .willReturn(Optional.of(CHECK_DATE));

    var incompleteRun =
        catchThrowableOfType(
            TrackingDifferenceService.IncompletePriceDataException.class,
            () -> service.backfillChecks(2));

    assertThat(incompleteRun.completedResults())
        .extracting(TrackingDifferenceResult::fund, TrackingDifferenceResult::checkDate)
        .isNotEmpty()
        .containsOnly(tuple(TUK75, CHECK_DATE));
  }

  @Test
  void backfillChecksReturnsAggregatedResultsAcrossDays() {
    setupFundData(TUK75);

    var results = service.backfillChecks(0);

    assertThat(results).isNotEmpty();
  }

  @Test
  void runChecksReturnsResultsForAllFunds() {
    setupFundData(TUK75);

    var results = service.runChecks();

    assertThat(results).isNotEmpty();
  }

  @Test
  void navResidualGateSkippedWhenPreviousTotalNavIsExactlyZero() {
    setupFundData(TUK75);
    given(
            fundPositionRepository.sumMarketValueByFundAndAccountTypes(
                TUK75, PREVIOUS_DATE, List.of(SECURITY, CASH, RECEIVABLES, LIABILITY)))
        .willReturn(ZERO);
    given(fundPositionRepository.findByNavDateAndFundAndAccountType(PREVIOUS_DATE, TUK75, SECURITY))
        .willReturn(List.of(positionFor("IE00B4L5Y983", PREVIOUS_DATE)));

    var results = service.runChecksAsOf(CHECK_DATE);

    var model =
        results.stream().filter(r -> r.checkType() == MODEL_PORTFOLIO).findFirst().orElseThrow();
    assertThat(model.navResidualBreach()).isFalse();
    assertThat(model.bodImpliedFundReturn()).isNull();
  }

  @Test
  void navResidualGateSkippedWhenBodTotalSecuritiesIsExactlyZero() {
    setupFundData(TUK75);
    given(fundPositionRepository.findByNavDateAndFundAndAccountType(PREVIOUS_DATE, TUK75, SECURITY))
        .willReturn(
            List.of(
                FundPosition.builder()
                    .fund(TUK75)
                    .navDate(PREVIOUS_DATE)
                    .accountType(SECURITY)
                    .accountId("IE00POSA")
                    .marketValue(new BigDecimal("500000"))
                    .build(),
                FundPosition.builder()
                    .fund(TUK75)
                    .navDate(PREVIOUS_DATE)
                    .accountType(SECURITY)
                    .accountId("IE00POSB")
                    .marketValue(new BigDecimal("-500000"))
                    .build()));

    var results = service.runChecksAsOf(CHECK_DATE);

    var model =
        results.stream().filter(r -> r.checkType() == MODEL_PORTFOLIO).findFirst().orElseThrow();
    assertThat(model.navResidualBreach()).isFalse();
    assertThat(model.bodImpliedFundReturn()).isNull();
  }

  @Test
  void feeFractionFallsBackToTotalNavWhenPreviousTotalNavIsExactlyZero() {
    setupFundData(TUK75);
    given(
            fundPositionRepository.sumMarketValueByFundAndAccountTypes(
                TUK75, PREVIOUS_DATE, List.of(SECURITY, CASH, RECEIVABLES, LIABILITY)))
        .willReturn(ZERO);
    given(feeAccrualRepository.findByFundAndDateRange(TUK75, CHECK_DATE, CHECK_DATE))
        .willReturn(List.of(accrual(FeeType.MANAGEMENT, CHECK_DATE, new BigDecimal("9.00"))));

    var results = service.runChecksAsOf(CHECK_DATE);

    var model =
        results.stream().filter(r -> r.checkType() == MODEL_PORTFOLIO).findFirst().orElseThrow();
    assertThat(model.feeDrag()).isEqualByComparingTo(new BigDecimal("-0.000009"));
  }
}
