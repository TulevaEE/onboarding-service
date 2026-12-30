package ee.tuleva.onboarding.investment.epis;

import static ee.tuleva.onboarding.investment.epis.PevaRavaPhase.ACTIVE;
import static ee.tuleva.onboarding.investment.epis.PevaRavaPhase.DONE;
import static ee.tuleva.onboarding.investment.epis.PevaRavaPhase.TUK00_ACTIVE;
import static ee.tuleva.onboarding.investment.epis.SettlementTimingWarning.Type.PEVA_DEADLINE_MISS;
import static ee.tuleva.onboarding.investment.epis.SettlementTimingWarning.Type.REBALANCE_GAP;
import static ee.tuleva.onboarding.investment.transaction.InstrumentType.ETF;
import static ee.tuleva.onboarding.investment.transaction.InstrumentType.FUND;
import static ee.tuleva.onboarding.tulevafund.TulevaFund.TUK00;
import static ee.tuleva.onboarding.tulevafund.TulevaFund.TUK75;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.mock;

import ee.tuleva.onboarding.instrument.InstrumentReferenceService;
import ee.tuleva.onboarding.instrument.SettlementTerms;
import ee.tuleva.onboarding.investment.calendar.DomicileCalendar;
import ee.tuleva.onboarding.investment.calendar.Target2Calendar;
import ee.tuleva.onboarding.investment.portfolio.ModelPortfolioAllocation;
import ee.tuleva.onboarding.investment.portfolio.ModelPortfolioAllocationRepository;
import ee.tuleva.onboarding.investment.transaction.InstrumentTradingSettings;
import ee.tuleva.onboarding.investment.transaction.InstrumentType;
import ee.tuleva.onboarding.investment.transaction.SettlementDateCalculator;
import ee.tuleva.onboarding.tulevafund.TulevaFund;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;

class SettlementTimingWarningServiceTest {

  private static final ZoneId TALLINN = ZoneId.of("Europe/Tallinn");
  private static final LocalDate TODAY = LocalDate.of(2026, 4, 20);
  private static final LocalDate LOCK_DATE = LocalDate.of(2026, 3, 31);
  private static final LocalDate EXEC_DATE = LocalDate.of(2026, 5, 1);

  private final PevaRavaPeriodService periodService = mock(PevaRavaPeriodService.class);
  private final SettlementDateCalculator settlementDateCalculator =
      mock(SettlementDateCalculator.class);
  private final ModelPortfolioAllocationRepository allocationRepository =
      mock(ModelPortfolioAllocationRepository.class);
  private final InstrumentTradingSettings tradingSettings = mock(InstrumentTradingSettings.class);
  private final Map<String, InstrumentType> instrumentTypes = new HashMap<>();

  {
    given(tradingSettings.knownTypeOf(anyString()))
        .willAnswer(
            invocation -> Optional.ofNullable(instrumentTypes.get(invocation.getArgument(0))));
  }

  private static final Instant NOW = TODAY.atStartOfDay(TALLINN).toInstant();
  private final Clock clock = Clock.fixed(NOW, TALLINN);

  private final SettlementTimingWarningService service =
      new SettlementTimingWarningService(
          periodService, settlementDateCalculator, allocationRepository, tradingSettings, clock);

  @Test
  void noWarningsWhenNoCurrentPeriod() {
    given(periodService.getCurrentPeriod(TODAY)).willReturn(Optional.empty());

    assertThat(service.activeWarnings()).isEmpty();
  }

  @Test
  void noWarningsWhenPhaseDone() {
    given(periodService.getCurrentPeriod(TODAY))
        .willReturn(Optional.of(period(DONE, dActive(), dActive())));

    assertThat(service.activeWarnings()).isEmpty();
  }

  @Test
  void noWarningsAfterExecDate() {
    Clock afterExec = Clock.fixed(EXEC_DATE.plusDays(1).atStartOfDay(TALLINN).toInstant(), TALLINN);
    SettlementTimingWarningService service =
        new SettlementTimingWarningService(
            periodService,
            settlementDateCalculator,
            allocationRepository,
            tradingSettings,
            afterExec);
    given(periodService.getCurrentPeriod(EXEC_DATE.plusDays(1)))
        .willReturn(Optional.of(period(ACTIVE, dActive(), dActive())));

    assertThat(service.activeWarnings()).isEmpty();
  }

  @Test
  void noWarningsWhenNoFundIsDActive() {
    given(periodService.getCurrentPeriod(TODAY))
        .willReturn(Optional.of(period(PevaRavaPhase.DATA_VALID, notDActive(), notDActive())));

    assertThat(service.activeWarnings()).isEmpty();
  }

  @Test
  void warnsOnDeadlineMissAndRebalanceGapUsingWorstFundInstrumentSettlement() {
    given(periodService.getCurrentPeriod(TODAY))
        .willReturn(Optional.of(period(TUK00_ACTIVE, notDActive(), dActive())));
    given(allocationRepository.findLatestByFundAsOf(TUK00, TODAY))
        .willReturn(
            List.of(
                allocation(TUK00, "LU0000000001", FUND),
                allocation(TUK00, "LU0000000002", FUND),
                allocation(TUK00, "IE0000000001", ETF),
                allocation(TUK00, null, FUND)));
    given(settlementDateCalculator.calculateSettlementDate(NOW, FUND, "LU0000000001"))
        .willReturn(LocalDate.of(2026, 4, 27));
    given(settlementDateCalculator.calculateSettlementDate(NOW, FUND, "LU0000000002"))
        .willReturn(LocalDate.of(2026, 5, 4));
    given(settlementDateCalculator.calculateSettlementDate(NOW, ETF, TUK00.getIsin()))
        .willReturn(LocalDate.of(2026, 4, 22));

    assertThat(service.activeWarnings())
        .containsExactly(
            new SettlementTimingWarning(
                PEVA_DEADLINE_MISS,
                TUK00,
                LocalDate.of(2026, 5, 4),
                EXEC_DATE,
                "Sell placed today settles after PEVA/RAVA execution: fund=TUK00,"
                    + " sellSettlementDate=2026-05-04, execDate=2026-05-01"),
            new SettlementTimingWarning(
                REBALANCE_GAP,
                TUK00,
                LocalDate.of(2026, 5, 4),
                LocalDate.of(2026, 4, 22),
                "FUND sell settles after same-day ETF buy: fund=TUK00,"
                    + " sellSettlementDate=2026-05-04, etfBuySettlementDate=2026-04-22"));
  }

  @Test
  void
      noWarningJustAfterMidnightInTallinnOnTheDayAfterTheExecutionThoughTheUtcDateIsStillThatDay() {
    var dayAfterTheExecution = EXEC_DATE.plusDays(1);
    var halfPastMidnightInTallinn = dayAfterTheExecution.atTime(0, 30).atZone(TALLINN).toInstant();
    var service =
        new SettlementTimingWarningService(
            periodService,
            settlementDateCalculator,
            allocationRepository,
            tradingSettings,
            Clock.fixed(halfPastMidnightInTallinn, ZoneOffset.UTC));
    given(periodService.getCurrentPeriod(any(LocalDate.class)))
        .willReturn(Optional.of(period(TUK00_ACTIVE, notDActive(), dActive())));
    given(allocationRepository.findLatestByFundAsOf(eq(TUK00), any(LocalDate.class)))
        .willReturn(List.of(allocation(TUK00, "LU0000000002", FUND)));
    given(
            settlementDateCalculator.calculateSettlementDate(
                halfPastMidnightInTallinn, FUND, "LU0000000002"))
        .willReturn(LocalDate.of(2026, 5, 6));
    given(
            settlementDateCalculator.calculateSettlementDate(
                halfPastMidnightInTallinn, ETF, TUK00.getIsin()))
        .willReturn(LocalDate.of(2026, 5, 6));

    assertThat(service.activeWarnings()).isEmpty();
  }

  @Test
  void aSellPlacedJustAfterMidnightInTallinnReadsThatDaysPeriodAndModelThoughTheClockRunsInUtc() {
    var halfPastMidnightInTallinn = TODAY.atTime(0, 30).atZone(TALLINN).toInstant();
    var service =
        new SettlementTimingWarningService(
            periodService,
            settlementDateCalculator,
            allocationRepository,
            tradingSettings,
            Clock.fixed(halfPastMidnightInTallinn, ZoneOffset.UTC));
    given(periodService.getCurrentPeriod(TODAY))
        .willReturn(Optional.of(period(TUK00_ACTIVE, notDActive(), dActive())));
    given(allocationRepository.findLatestByFundAsOf(TUK00, TODAY))
        .willReturn(List.of(allocation(TUK00, "LU0000000002", FUND)));
    given(
            settlementDateCalculator.calculateSettlementDate(
                halfPastMidnightInTallinn, FUND, "LU0000000002"))
        .willReturn(LocalDate.of(2026, 5, 4));
    given(
            settlementDateCalculator.calculateSettlementDate(
                halfPastMidnightInTallinn, ETF, TUK00.getIsin()))
        .willReturn(LocalDate.of(2026, 5, 4));

    assertThat(service.activeWarnings())
        .containsExactly(
            new SettlementTimingWarning(
                PEVA_DEADLINE_MISS,
                TUK00,
                LocalDate.of(2026, 5, 4),
                EXEC_DATE,
                "Sell placed today settles after PEVA/RAVA execution: fund=TUK00,"
                    + " sellSettlementDate=2026-05-04, execDate=2026-05-01"));
  }

  @Test
  void anAllFundModelRaisesNoRebalanceGapSinceNoEtfBuyWaitsOnItsSale() {
    given(periodService.getCurrentPeriod(TODAY))
        .willReturn(Optional.of(period(TUK00_ACTIVE, notDActive(), dActive())));
    given(allocationRepository.findLatestByFundAsOf(TUK00, TODAY))
        .willReturn(List.of(allocation(TUK00, "LU0000000001", FUND)));
    given(settlementDateCalculator.calculateSettlementDate(NOW, FUND, "LU0000000001"))
        .willReturn(LocalDate.of(2026, 4, 27));

    assertThat(service.activeWarnings()).isEmpty();
  }

  @Test
  void aModelWithAnEtfRaisesRebalanceGapWhenItsFundSaleSettlesAfterTheSameDayEtfBuy() {
    given(periodService.getCurrentPeriod(TODAY))
        .willReturn(Optional.of(period(TUK00_ACTIVE, notDActive(), dActive())));
    given(allocationRepository.findLatestByFundAsOf(TUK00, TODAY))
        .willReturn(
            List.of(
                allocation(TUK00, "LU0000000001", FUND), allocation(TUK00, "IE0000000001", ETF)));
    given(settlementDateCalculator.calculateSettlementDate(NOW, FUND, "LU0000000001"))
        .willReturn(LocalDate.of(2026, 4, 27));
    given(settlementDateCalculator.calculateSettlementDate(NOW, ETF, TUK00.getIsin()))
        .willReturn(LocalDate.of(2026, 4, 22));

    assertThat(service.activeWarnings())
        .containsExactly(
            new SettlementTimingWarning(
                REBALANCE_GAP,
                TUK00,
                LocalDate.of(2026, 4, 27),
                LocalDate.of(2026, 4, 22),
                "FUND sell settles after same-day ETF buy: fund=TUK00,"
                    + " sellSettlementDate=2026-04-27, etfBuySettlementDate=2026-04-22"));
  }

  @Test
  void aModelWithAnEtfRaisesNoRebalanceGapOnceItsFundSaleSettlesByTheSameDayEtfBuy() {
    given(periodService.getCurrentPeriod(TODAY))
        .willReturn(Optional.of(period(TUK00_ACTIVE, notDActive(), dActive())));
    given(allocationRepository.findLatestByFundAsOf(TUK00, TODAY))
        .willReturn(
            List.of(
                allocation(TUK00, "LU0000000001", FUND), allocation(TUK00, "IE0000000001", ETF)));
    given(settlementDateCalculator.calculateSettlementDate(NOW, FUND, "LU0000000001"))
        .willReturn(LocalDate.of(2026, 4, 22));
    given(settlementDateCalculator.calculateSettlementDate(NOW, ETF, TUK00.getIsin()))
        .willReturn(LocalDate.of(2026, 4, 22));

    assertThat(service.activeWarnings()).isEmpty();
  }

  @Test
  void activeWarningsForFund_returnsWarningsScopedToThatFund() {
    given(periodService.getCurrentPeriod(TODAY))
        .willReturn(Optional.of(period(TUK00_ACTIVE, notDActive(), dActive())));
    given(allocationRepository.findLatestByFundAsOf(TUK00, TODAY))
        .willReturn(
            List.of(
                allocation(TUK00, "LU0000000002", FUND), allocation(TUK00, "IE0000000001", ETF)));
    given(settlementDateCalculator.calculateSettlementDate(NOW, FUND, "LU0000000002"))
        .willReturn(LocalDate.of(2026, 5, 4));
    given(settlementDateCalculator.calculateSettlementDate(NOW, ETF, TUK00.getIsin()))
        .willReturn(LocalDate.of(2026, 4, 22));

    assertThat(service.activeWarnings(TUK00))
        .extracting(SettlementTimingWarning::type)
        .containsExactly(PEVA_DEADLINE_MISS, REBALANCE_GAP);
    assertThat(service.activeWarnings(TUK75)).isEmpty();
  }

  @Test
  void activeWarningsForFund_returnsEmptyForNonPevaRavaFund() {
    assertThat(service.activeWarnings(TulevaFund.TUV100)).isEmpty();
  }

  @Test
  void noWarningsForDActiveFundWithoutFundTypeInstruments() {
    given(periodService.getCurrentPeriod(TODAY))
        .willReturn(Optional.of(period(ACTIVE, dActive(), notDActive())));
    given(allocationRepository.findLatestByFundAsOf(TUK75, TODAY))
        .willReturn(List.of(allocation(TUK75, "IE0000000001", ETF)));

    assertThat(service.activeWarnings()).isEmpty();
  }

  @Test
  void aSellPlacedAfterItsFundsDealingCutoffIsDealtTheNextBusinessDayAndSoMissesTheExecution() {
    var mondayAfterTheCutoff =
        ZonedDateTime.of(LocalDate.of(2026, 10, 5), LocalTime.of(10, 30), TALLINN).toInstant();
    var thursdayExecution = LocalDate.of(2026, 10, 8);
    var instrumentReferenceService = mock(InstrumentReferenceService.class);
    given(instrumentReferenceService.settlementTerms("LU0000000009"))
        .willReturn(Optional.of(new SettlementTerms(LocalTime.of(9, 30), TALLINN, 3)));
    var target2Calendar = new Target2Calendar();
    var service =
        new SettlementTimingWarningService(
            periodService,
            new SettlementDateCalculator(
                target2Calendar,
                new DomicileCalendar(target2Calendar),
                allocationRepository,
                instrumentReferenceService),
            allocationRepository,
            tradingSettings,
            Clock.fixed(mondayAfterTheCutoff, TALLINN));
    given(periodService.getCurrentPeriod(LocalDate.of(2026, 10, 5)))
        .willReturn(
            Optional.of(
                new PevaRavaPeriod(
                    TUK00_ACTIVE,
                    new PevaRavaCycle(LocalDate.of(2026, 9, 30), thursdayExecution),
                    new FundCycleTimeline(
                        LocalDate.of(2026, 10, 7), thursdayExecution.minusDays(1), false, false),
                    new FundCycleTimeline(
                        LocalDate.of(2026, 10, 1), thursdayExecution.minusDays(1), true, false))));
    given(allocationRepository.findLatestByFundAsOf(TUK00, LocalDate.of(2026, 10, 5)))
        .willReturn(List.of(allocation(TUK00, "LU0000000009", FUND)));

    assertThat(service.activeWarnings())
        .containsExactly(
            new SettlementTimingWarning(
                PEVA_DEADLINE_MISS,
                TUK00,
                LocalDate.of(2026, 10, 9),
                thursdayExecution,
                "Sell placed today settles after PEVA/RAVA execution: fund=TUK00,"
                    + " sellSettlementDate=2026-10-09, execDate=2026-10-08"));
  }

  @Test
  void ordersWarnOfADeadlineMissWhenTheirSlowestFundSaleSettlesAfterTheExecution() {
    given(periodService.getCurrentPeriod(TODAY))
        .willReturn(Optional.of(period(TUK00_ACTIVE, notDActive(), dActive())));
    given(settlementDateCalculator.calculateSettlementDate(NOW, FUND, "LU0000000001"))
        .willReturn(LocalDate.of(2026, 4, 27));
    given(settlementDateCalculator.calculateSettlementDate(NOW, FUND, "LU0000000002"))
        .willReturn(LocalDate.of(2026, 5, 4));

    assertThat(
            service.warningsForOrders(
                TUK00, List.of("LU0000000001", "LU0000000002"), List.of(), List.of()))
        .containsExactly(
            new SettlementTimingWarning(
                PEVA_DEADLINE_MISS,
                TUK00,
                LocalDate.of(2026, 5, 4),
                EXEC_DATE,
                "Sell placed today settles after PEVA/RAVA execution: fund=TUK00,"
                    + " sellSettlementDate=2026-05-04, execDate=2026-05-01"));
  }

  @Test
  void ordersWhoseFundSalesSettleByTheExecution_raiseNoDeadlineMiss() {
    given(periodService.getCurrentPeriod(TODAY))
        .willReturn(Optional.of(period(TUK00_ACTIVE, notDActive(), dActive())));
    given(settlementDateCalculator.calculateSettlementDate(NOW, FUND, "LU0000000001"))
        .willReturn(EXEC_DATE);

    assertThat(service.warningsForOrders(TUK00, List.of("LU0000000001"), List.of(), List.of()))
        .isEmpty();
  }

  @Test
  void anEtfOnlySaleSettlingAfterTheExecution_missesTheDeadline_withoutARebalanceGap() {
    given(periodService.getCurrentPeriod(TODAY))
        .willReturn(Optional.of(period(TUK00_ACTIVE, notDActive(), dActive())));
    given(settlementDateCalculator.calculateSettlementDate(NOW, ETF, "IE0000000009"))
        .willReturn(LocalDate.of(2026, 5, 4));

    assertThat(
            service.warningsForOrders(
                TUK00, List.of(), List.of("IE0000000009"), List.of("IE0000000001")))
        .extracting(SettlementTimingWarning::type, SettlementTimingWarning::sellSettlementDate)
        .containsExactly(tuple(PEVA_DEADLINE_MISS, LocalDate.of(2026, 5, 4)));
  }

  @Test
  void anEtfSaleSettlingByTheExecution_raisesNoDeadlineMiss() {
    given(periodService.getCurrentPeriod(TODAY))
        .willReturn(Optional.of(period(TUK00_ACTIVE, notDActive(), dActive())));
    given(settlementDateCalculator.calculateSettlementDate(NOW, ETF, "IE0000000009"))
        .willReturn(EXEC_DATE);

    assertThat(service.warningsForOrders(TUK00, List.of(), List.of("IE0000000009"), List.of()))
        .isEmpty();
  }

  @Test
  void theSalesSettlingAfterADate_leaveOutTheOnesSettlingOnIt() {
    given(settlementDateCalculator.calculateSettlementDate(NOW, FUND, "LU0000000001"))
        .willReturn(EXEC_DATE.plusDays(3));
    given(settlementDateCalculator.calculateSettlementDate(NOW, FUND, "LU0000000002"))
        .willReturn(EXEC_DATE);
    given(settlementDateCalculator.calculateSettlementDate(NOW, ETF, "IE0000000008"))
        .willReturn(EXEC_DATE.plusDays(1));
    given(settlementDateCalculator.calculateSettlementDate(NOW, ETF, "IE0000000009"))
        .willReturn(EXEC_DATE.minusDays(1));

    assertThat(
            service.salesSettlingAfter(
                EXEC_DATE,
                List.of("LU0000000001", "LU0000000002"),
                List.of("IE0000000008", "IE0000000009")))
        .containsExactlyInAnyOrder("LU0000000001", "IE0000000008");
  }

  @Test
  void ordersOfAFundWithoutAnActiveCycle_warnOnlyOfAGapBehindTheEarliestEtfPurchase() {
    given(settlementDateCalculator.calculateSettlementDate(NOW, FUND, "LU0000000001"))
        .willReturn(LocalDate.of(2026, 4, 24));
    given(settlementDateCalculator.calculateSettlementDate(NOW, ETF, "IE0000000001"))
        .willReturn(LocalDate.of(2026, 4, 22));
    given(settlementDateCalculator.calculateSettlementDate(NOW, ETF, "IE0000000002"))
        .willReturn(LocalDate.of(2026, 4, 23));

    assertThat(
            service.warningsForOrders(
                TulevaFund.TKF100,
                List.of("LU0000000001"),
                List.of(),
                List.of("IE0000000001", "IE0000000002")))
        .containsExactly(
            new SettlementTimingWarning(
                REBALANCE_GAP,
                TulevaFund.TKF100,
                LocalDate.of(2026, 4, 24),
                LocalDate.of(2026, 4, 22),
                "FUND sell settles after same-day ETF buy: fund=TKF100,"
                    + " sellSettlementDate=2026-04-24, etfBuySettlementDate=2026-04-22"));
  }

  @Test
  void ordersWithoutAFundSale_raiseNoSettlementWarning() {
    assertThat(service.warningsForOrders(TUK00, List.of(), List.of(), List.of("IE0000000001")))
        .isEmpty();
  }

  @Test
  void ordersWhoseFundSaleSettlesWithTheEtfPurchase_leaveNoGap() {
    given(settlementDateCalculator.calculateSettlementDate(NOW, FUND, "LU0000000001"))
        .willReturn(LocalDate.of(2026, 4, 22));
    given(settlementDateCalculator.calculateSettlementDate(NOW, ETF, "IE0000000001"))
        .willReturn(LocalDate.of(2026, 4, 22));

    assertThat(
            service.warningsForOrders(
                TulevaFund.TKF100, List.of("LU0000000001"), List.of(), List.of("IE0000000001")))
        .isEmpty();
  }

  private static PevaRavaPeriod period(
      PevaRavaPhase phase, FundCycleTimeline tuk75, FundCycleTimeline tuk00) {
    return new PevaRavaPeriod(phase, new PevaRavaCycle(LOCK_DATE, EXEC_DATE), tuk75, tuk00);
  }

  private static FundCycleTimeline dActive() {
    return new FundCycleTimeline(TODAY.minusDays(1), EXEC_DATE.minusDays(5), true, false);
  }

  private static FundCycleTimeline notDActive() {
    return new FundCycleTimeline(TODAY.plusDays(2), EXEC_DATE.minusDays(5), false, false);
  }

  private ModelPortfolioAllocation allocation(
      TulevaFund fund, @Nullable String isin, InstrumentType instrumentType) {
    if (isin != null) {
      instrumentTypes.put(isin, instrumentType);
    }
    return ModelPortfolioAllocation.builder()
        .fund(fund)
        .isin(isin)
        .weight(BigDecimal.ONE)
        .effectiveDate(LocalDate.of(2026, 1, 1))
        .build();
  }
}
