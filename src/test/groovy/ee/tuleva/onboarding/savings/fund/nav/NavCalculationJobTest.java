package ee.tuleva.onboarding.savings.fund.nav;

import static ee.tuleva.onboarding.notification.OperationsNotificationService.Channel.INVESTMENT;
import static ee.tuleva.onboarding.pipeline.PipelineStep.NAV_CALCULATION;
import static ee.tuleva.onboarding.savings.fund.nav.NavPriceMoment.pricesStoredBy;
import static ee.tuleva.onboarding.savings.fund.nav.NavPublication.NOT_SENT;
import static ee.tuleva.onboarding.savings.fund.nav.NavPublication.SENT;
import static ee.tuleva.onboarding.tulevafund.TulevaFund.*;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.startsWith;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.then;
import static org.mockito.BDDMockito.willAnswer;
import static org.mockito.Mockito.*;
import static org.springframework.expression.ParserContext.TEMPLATE_EXPRESSION;

import ee.tuleva.onboarding.comparisons.fundvalue.FundValueIndexingJob;
import ee.tuleva.onboarding.comparisons.fundvalue.StoredPrices;
import ee.tuleva.onboarding.comparisons.fundvalue.StoredPricesReader;
import ee.tuleva.onboarding.deadline.PublicHolidays;
import ee.tuleva.onboarding.notification.OperationsNotificationService;
import ee.tuleva.onboarding.pipeline.PipelineNotifier;
import ee.tuleva.onboarding.pipeline.PipelineTracker;
import ee.tuleva.onboarding.savings.NavCalculationCompleted;
import ee.tuleva.onboarding.time.ClockHolder;
import ee.tuleva.onboarding.time.MutableClock;
import ee.tuleva.onboarding.tulevafund.TulevaFund;
import java.lang.reflect.Method;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InOrder;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.expression.spel.standard.SpelExpressionParser;
import org.springframework.scheduling.annotation.Scheduled;

@ExtendWith(MockitoExtension.class)
class NavCalculationJobTest {

  private static final ZoneId TALLINN = ZoneId.of("Europe/Tallinn");

  @Mock private NavCalculationService navCalculationService;
  @Mock private NavPublisher navPublisher;
  @Mock private NavReportRepository navReportRepository;
  private final PublicHolidays publicHolidays = new PublicHolidays();
  @Mock private FundValueIndexingJob fundValueIndexingJob;
  @Mock private StoredPricesReader storedPricesReader;
  @Mock private ApplicationEventPublisher eventPublisher;
  @Mock private PipelineTracker pipelineTracker;
  @Mock private PipelineNotifier pipelineNotifier;

  @AfterEach
  void resetClock() {
    ClockHolder.setDefaultClock();
  }

  @Test
  void onNavCalculationRequested_refreshesPricesBeforeCalculating() {
    var job = jobOn("2025-01-15T14:30:00Z");

    LocalDate today = LocalDate.of(2025, 1, 15);
    NavCalculationResult result = buildTestResult(today);
    when(navCalculationService.calculate(eq(TKF100), eq(today), any(NavPriceMoment.class)))
        .thenReturn(result);

    job.onNavCalculationRequested(
        new RunNavCalculationRequested(List.of(TKF100), job.onePriceRefresh()));

    InOrder inOrder = inOrder(fundValueIndexingJob, navCalculationService);
    inOrder.verify(fundValueIndexingJob).refreshForNavCalculation();
    inOrder
        .verify(navCalculationService)
        .calculate(eq(TKF100), eq(today), any(NavPriceMoment.class));
  }

  @Test
  void anAfternoonSlotRefreshesPricesOnceAndValuesBothFundsWithPricesStoredByTheEndOfThatRefresh() {
    var clock = new MutableClock(Instant.parse("2025-01-15T13:20:00Z"));
    var job = jobRunningItsOwnPipelines(clock);
    willAnswer(invocation -> tickTenSeconds(clock))
        .given(fundValueIndexingJob)
        .refreshForNavCalculation();
    LocalDate today = LocalDate.of(2025, 1, 15);
    var pricesStoredByTheEndOfTheRefresh =
        givenPricesStoredBy(Instant.parse("2025-01-15T13:20:10Z"), LocalDate.of(2025, 1, 14));

    job.calculateAfternoonNav();

    then(fundValueIndexingJob).should(times(1)).refreshForNavCalculation();
    then(navCalculationService).should().calculate(TUV100, today, pricesStoredByTheEndOfTheRefresh);
    then(navCalculationService).should().calculate(TKF100, today, pricesStoredByTheEndOfTheRefresh);
  }

  @Test
  void aPillar2SlotRefreshesPricesOnceForBothFunds() {
    var clock = new MutableClock(Instant.parse("2025-01-15T09:00:00Z"));
    var job = jobRunningItsOwnPipelines(clock);
    LocalDate today = LocalDate.of(2025, 1, 15);
    var pricesStoredByTheRefresh =
        givenPricesStoredBy(Instant.parse("2025-01-15T09:00:00Z"), LocalDate.of(2025, 1, 14));

    job.calculatePillar2Nav();

    then(fundValueIndexingJob).should(times(1)).refreshForNavCalculation();
    then(navCalculationService).should().calculate(TUK75, today, pricesStoredByTheRefresh);
    then(navCalculationService).should().calculate(TUK00, today, pricesStoredByTheRefresh);
  }

  @Test
  void aMondaySlotCapturesPricesFromFridaysPriceDateOnward() {
    var clock = new MutableClock(Instant.parse("2025-01-13T13:20:00Z"));
    var job = jobRunningItsOwnPipelines(clock);
    var pricesFromFriday =
        givenPricesStoredBy(Instant.parse("2025-01-13T13:20:00Z"), LocalDate.of(2025, 1, 10));

    job.calculateAfternoonNav();

    then(navCalculationService)
        .should()
        .calculate(TUV100, LocalDate.of(2025, 1, 13), pricesFromFriday);
  }

  @Test
  void aSlotWhoseFundsAreAllPublishedDoesNotRefreshPrices() {
    var clock = new MutableClock(Instant.parse("2025-01-15T13:20:00Z"));
    var job = jobRunningItsOwnPipelines(clock);
    given(navReportRepository.existsPublishedByNavDateAndFundCode(any(), any())).willReturn(true);

    job.calculateAfternoonNav();

    then(fundValueIndexingJob).should(never()).refreshForNavCalculation();
  }

  @Test
  void pipelinesRecoveredWithOnePriceRefreshShareItsPrices() {
    var clock = new MutableClock(Instant.parse("2025-01-15T13:30:00Z"));
    var job = jobRunningItsOwnPipelines(clock);
    willAnswer(invocation -> tickTenSeconds(clock))
        .given(fundValueIndexingJob)
        .refreshForNavCalculation();
    LocalDate today = LocalDate.of(2025, 1, 15);
    var pricesStoredByTheEndOfTheRefresh =
        givenPricesStoredBy(Instant.parse("2025-01-15T13:30:10Z"), LocalDate.of(2025, 1, 14));
    var prices = job.onePriceRefresh();

    job.recoverPipeline(TUV100, List.of(TUV100), prices);
    job.recoverPipeline(TKF100, List.of(TKF100), prices);

    then(fundValueIndexingJob).should(times(1)).refreshForNavCalculation();
    then(navCalculationService).should().calculate(TUV100, today, pricesStoredByTheEndOfTheRefresh);
    then(navCalculationService).should().calculate(TKF100, today, pricesStoredByTheEndOfTheRefresh);
  }

  @Test
  void onNavCalculationRequested_publishesOnWorkingDay() {
    var job = jobOn("2025-01-15T14:30:00Z");

    LocalDate today = LocalDate.of(2025, 1, 15);
    NavCalculationResult result = buildTestResult(today);
    when(navCalculationService.calculate(eq(TKF100), eq(today), any(NavPriceMoment.class)))
        .thenReturn(result);
    given(navPublisher.publish(result)).willReturn(SENT);

    job.onNavCalculationRequested(
        new RunNavCalculationRequested(List.of(TKF100), job.onePriceRefresh()));

    verify(navCalculationService).calculate(eq(TKF100), eq(today), any(NavPriceMoment.class));
    verify(navPublisher).publish(result);
    verify(eventPublisher).publishEvent(new NavCalculationCompleted(List.of(TKF100)));
  }

  @Test
  void aNavThatIsNotSentToSebIsNotHandedToTheChecksUntilItIsReleased() {
    var job = jobOn("2025-01-15T09:00:00Z");
    LocalDate today = LocalDate.of(2025, 1, 15);
    var tuk75Result = buildTestResult(TUK75, today);
    var tuk00Result = buildTestResult(TUK00, today);
    given(navCalculationService.calculate(eq(TUK75), eq(today), any(NavPriceMoment.class)))
        .willReturn(tuk75Result);
    given(navCalculationService.calculate(eq(TUK00), eq(today), any(NavPriceMoment.class)))
        .willReturn(tuk00Result);
    given(navPublisher.publish(tuk75Result)).willReturn(NOT_SENT);
    given(navPublisher.publish(tuk00Result)).willReturn(SENT);

    job.onNavCalculationRequested(
        new RunNavCalculationRequested(List.of(TUK75, TUK00), job.onePriceRefresh()));

    then(eventPublisher).should().publishEvent(new NavCalculationCompleted(List.of(TUK00)));
  }

  @Test
  void aRunInWhichNoNavReachesSebHandsNothingToTheChecks() {
    var job = jobOn("2025-01-15T09:00:00Z");
    LocalDate today = LocalDate.of(2025, 1, 15);
    var result = buildTestResult(TUK75, today);
    given(navCalculationService.calculate(eq(TUK75), eq(today), any(NavPriceMoment.class)))
        .willReturn(result);
    given(navPublisher.publish(result)).willReturn(NOT_SENT);

    job.onNavCalculationRequested(
        new RunNavCalculationRequested(List.of(TUK75), job.onePriceRefresh()));

    then(eventPublisher).should(never()).publishEvent(any(NavCalculationCompleted.class));
    then(pipelineTracker).should().stepCompleted(NAV_CALCULATION);
  }

  @Test
  void onNavCalculationRequested_skipsOnNonWorkingDay() {
    var job = jobOn("2025-01-18T14:30:00Z");

    LocalDate today = LocalDate.of(2025, 1, 18);

    job.onNavCalculationRequested(
        new RunNavCalculationRequested(List.of(TKF100), job.onePriceRefresh()));

    verifyNoInteractions(navCalculationService);
    verifyNoInteractions(navPublisher);
    verify(eventPublisher, never()).publishEvent(any(NavCalculationCompleted.class));
  }

  @Test
  void onNavCalculationRequested_continuesWhenOneFundFails() {
    var job = jobOn("2025-01-15T09:00:00Z");

    LocalDate today = LocalDate.of(2025, 1, 15);

    List<TulevaFund> pillar2Funds =
        getPillar2Funds().stream().filter(TulevaFund::hasNavCalculation).toList();

    TulevaFund firstFund = pillar2Funds.getFirst();
    when(navCalculationService.calculate(eq(firstFund), eq(today), any(NavPriceMoment.class)))
        .thenThrow(new RuntimeException("Price missing"));

    for (int i = 1; i < pillar2Funds.size(); i++) {
      var result = buildTestResult(pillar2Funds.get(i), today);
      when(navCalculationService.calculate(
              eq(pillar2Funds.get(i)), eq(today), any(NavPriceMoment.class)))
          .thenReturn(result);
    }

    job.onNavCalculationRequested(
        new RunNavCalculationRequested(pillar2Funds, job.onePriceRefresh()));

    for (int i = 1; i < pillar2Funds.size(); i++) {
      verify(navCalculationService)
          .calculate(eq(pillar2Funds.get(i)), eq(today), any(NavPriceMoment.class));
    }
  }

  @Test
  void onNavCalculationRequested_calculatesAllPillar2Funds() {
    var job = jobOn("2025-01-15T09:00:00Z");

    LocalDate today = LocalDate.of(2025, 1, 15);

    getPillar2Funds().stream()
        .filter(TulevaFund::hasNavCalculation)
        .forEach(
            fund -> {
              var result = buildTestResult(fund, today);
              when(navCalculationService.calculate(eq(fund), eq(today), any(NavPriceMoment.class)))
                  .thenReturn(result);
            });

    job.onNavCalculationRequested(
        new RunNavCalculationRequested(getPillar2Funds(), job.onePriceRefresh()));

    getPillar2Funds().stream()
        .filter(TulevaFund::hasNavCalculation)
        .forEach(
            fund ->
                verify(navCalculationService)
                    .calculate(eq(fund), eq(today), any(NavPriceMoment.class)));
  }

  @Test
  void onNavCalculationRequested_calculatesAllPillar3Funds() {
    var job = jobOn("2025-01-15T13:00:00Z");

    LocalDate today = LocalDate.of(2025, 1, 15);

    getPillar3Funds().stream()
        .filter(TulevaFund::hasNavCalculation)
        .forEach(
            fund -> {
              var result = buildTestResult(fund, today);
              when(navCalculationService.calculate(eq(fund), eq(today), any(NavPriceMoment.class)))
                  .thenReturn(result);
            });

    job.onNavCalculationRequested(
        new RunNavCalculationRequested(getPillar3Funds(), job.onePriceRefresh()));

    getPillar3Funds().stream()
        .filter(TulevaFund::hasNavCalculation)
        .forEach(
            fund ->
                verify(navCalculationService)
                    .calculate(eq(fund), eq(today), any(NavPriceMoment.class)));
  }

  @Test
  void onNavCalculationRequested_skipsFund_whenNavAlreadyPublishedForPreviousWorkingDay() {
    var job = jobOn("2025-01-15T09:00:00Z");

    LocalDate today = LocalDate.of(2025, 1, 15);
    LocalDate previousWorkingDay = LocalDate.of(2025, 1, 14);
    when(navReportRepository.existsPublishedByNavDateAndFundCode(
            previousWorkingDay, TUK75.getCode()))
        .thenReturn(true);
    when(navReportRepository.existsPublishedByNavDateAndFundCode(
            previousWorkingDay, TUK00.getCode()))
        .thenReturn(true);

    List<TulevaFund> pillar2Funds =
        getPillar2Funds().stream().filter(TulevaFund::hasNavCalculation).toList();
    job.onNavCalculationRequested(
        new RunNavCalculationRequested(pillar2Funds, job.onePriceRefresh()));

    verify(navReportRepository)
        .existsPublishedByNavDateAndFundCode(previousWorkingDay, TUK75.getCode());
    verify(navReportRepository)
        .existsPublishedByNavDateAndFundCode(previousWorkingDay, TUK00.getCode());
    verify(navCalculationService, never())
        .calculate(any(TulevaFund.class), any(LocalDate.class), any(NavPriceMoment.class));
    verify(navPublisher, never()).publish(any());
    verify(fundValueIndexingJob, never()).refreshForNavCalculation();
  }

  @Test
  void onNavCalculationRequested_skipsFund_whenNavPublishedForFridayBeforeMonday() {
    var job = jobOn("2025-01-20T09:00:00Z");

    LocalDate monday = LocalDate.of(2025, 1, 20);
    LocalDate friday = LocalDate.of(2025, 1, 17);
    when(navReportRepository.existsPublishedByNavDateAndFundCode(friday, TUK75.getCode()))
        .thenReturn(true);
    when(navReportRepository.existsPublishedByNavDateAndFundCode(friday, TUK00.getCode()))
        .thenReturn(true);

    List<TulevaFund> pillar2Funds =
        getPillar2Funds().stream().filter(TulevaFund::hasNavCalculation).toList();
    job.onNavCalculationRequested(
        new RunNavCalculationRequested(pillar2Funds, job.onePriceRefresh()));

    verify(navReportRepository).existsPublishedByNavDateAndFundCode(friday, TUK75.getCode());
    verify(navReportRepository).existsPublishedByNavDateAndFundCode(friday, TUK00.getCode());
    verify(navCalculationService, never())
        .calculate(any(TulevaFund.class), any(LocalDate.class), any(NavPriceMoment.class));
  }

  @Test
  void onNavCalculationRequested_skipsAlreadyPublishedFund() {
    var job = jobOn("2025-01-15T09:00:00Z"); // 11:00 Tallinn, pillar 2 cutoff

    LocalDate today = LocalDate.of(2025, 1, 15);
    LocalDate previousWorkingDay = LocalDate.of(2025, 1, 14);
    List<TulevaFund> pillar2Funds =
        getPillar2Funds().stream().filter(TulevaFund::hasNavCalculation).toList();
    when(navReportRepository.existsPublishedByNavDateAndFundCode(
            previousWorkingDay, TUK75.getCode()))
        .thenReturn(true);
    when(navReportRepository.existsPublishedByNavDateAndFundCode(
            previousWorkingDay, TUK00.getCode()))
        .thenReturn(false);
    when(navCalculationService.calculate(eq(TUK00), eq(today), any(NavPriceMoment.class)))
        .thenReturn(buildTestResult(TUK00, today));

    job.onNavCalculationRequested(
        new RunNavCalculationRequested(pillar2Funds, job.onePriceRefresh()));

    verify(navCalculationService, never())
        .calculate(eq(TUK75), eq(today), any(NavPriceMoment.class));
    verify(navCalculationService).calculate(eq(TUK00), eq(today), any(NavPriceMoment.class));
    verify(navPublisher, never()).publish(argThat(r -> r.fund() == TUK75));
  }

  @Test
  void onNavCalculationRequested_skipsEverythingWhenAllAlreadyPublished() {
    var job = jobOn("2025-01-15T14:30:00Z");

    LocalDate today = LocalDate.of(2025, 1, 15);
    LocalDate previousWorkingDay = LocalDate.of(2025, 1, 14);
    when(navReportRepository.existsPublishedByNavDateAndFundCode(
            previousWorkingDay, TKF100.getCode()))
        .thenReturn(true);

    job.onNavCalculationRequested(
        new RunNavCalculationRequested(List.of(TKF100), job.onePriceRefresh()));

    verify(navCalculationService, never())
        .calculate(eq(TKF100), eq(today), any(NavPriceMoment.class));
    verify(navPublisher, never()).publish(any());
    verify(fundValueIndexingJob, never()).refreshForNavCalculation();
    verify(eventPublisher, never()).publishEvent(any(NavCalculationCompleted.class));
  }

  @Test
  void onNavCalculationRequested_skipsFund_whenPublishedConcurrentlyDuringRefresh() {
    var job = jobOn("2025-01-15T09:00:00Z");

    LocalDate previousWorkingDay = LocalDate.of(2025, 1, 14);
    when(navReportRepository.existsPublishedByNavDateAndFundCode(
            previousWorkingDay, TUK00.getCode()))
        .thenReturn(false, true); // unpublished at pipeline start, published during price refresh

    job.onNavCalculationRequested(
        new RunNavCalculationRequested(List.of(TUK00), job.onePriceRefresh()));

    verify(fundValueIndexingJob).refreshForNavCalculation();
    verify(navCalculationService, never())
        .calculate(any(TulevaFund.class), any(LocalDate.class), any(NavPriceMoment.class));
    verify(navPublisher, never()).publish(any());
    verify(eventPublisher, never()).publishEvent(any(NavCalculationCompleted.class));
  }

  @Test
  void onNavCalculationRequested_publishesEventWithOnlySuccessfullyCalculatedFunds() {
    var job = jobOn("2025-01-15T09:00:00Z");

    LocalDate today = LocalDate.of(2025, 1, 15);

    when(navCalculationService.calculate(eq(TUK75), eq(today), any(NavPriceMoment.class)))
        .thenThrow(new RuntimeException("Price missing"));
    var tuk00Result = buildTestResult(TUK00, today);
    when(navCalculationService.calculate(eq(TUK00), eq(today), any(NavPriceMoment.class)))
        .thenReturn(tuk00Result);
    given(navPublisher.publish(tuk00Result)).willReturn(SENT);

    job.onNavCalculationRequested(
        new RunNavCalculationRequested(List.of(TUK75, TUK00), job.onePriceRefresh()));

    verify(eventPublisher).publishEvent(new NavCalculationCompleted(List.of(TUK00)));
  }

  @Test
  void aRunInWhichOneFundFailsReportsThatFundAsFailedAndStillPublishesTheOthers() {
    var notificationService = mock(OperationsNotificationService.class);
    var job = jobReportingTo(notificationService, "2025-01-15T09:00:00Z");
    LocalDate today = LocalDate.of(2025, 1, 15);
    NavCalculationResult tuk00Result = buildTestResult(TUK00, today);
    given(navCalculationService.calculate(eq(TUK75), eq(today), any(NavPriceMoment.class)))
        .willThrow(new RuntimeException("Price missing"));
    given(navCalculationService.calculate(eq(TUK00), eq(today), any(NavPriceMoment.class)))
        .willReturn(tuk00Result);
    given(navPublisher.publish(tuk00Result)).willReturn(SENT);

    job.recoverPipeline(TUK75, List.of(TUK75, TUK00), job.onePriceRefresh());

    then(navPublisher).should().publish(tuk00Result);
    then(eventPublisher).should().publishEvent(new NavCalculationCompleted(List.of(TUK00)));
    then(notificationService)
        .should()
        .sendMessage(
            contains("❌ NAV Calculation FAILED (0s)\n     NAV calculation failed: funds=TUK75"),
            eq(INVESTMENT));
    then(notificationService).should(never()).sendMessage(startsWith("✅"), eq(INVESTMENT));
  }

  @Test
  void aSelfHealRunThatLeavesItsFundHeldPostsNoPipelineLine() {
    var notificationService = mock(OperationsNotificationService.class);
    var job = jobReportingTo(notificationService, "2025-01-15T09:30:00Z");
    LocalDate today = LocalDate.of(2025, 1, 15);
    var result = buildTestResult(TUK75, today);
    given(navCalculationService.calculate(eq(TUK75), eq(today), any(NavPriceMoment.class)))
        .willReturn(result);
    given(navPublisher.publish(result)).willReturn(NOT_SENT);

    job.recoverPipeline(TUK75, List.of(TUK75), job.onePriceRefresh());

    then(notificationService).shouldHaveNoInteractions();
  }

  @Test
  void aScheduledRunThatLeavesItsFundHeldStillPostsItsPipelineLine() {
    var notificationService = mock(OperationsNotificationService.class);
    var job = jobReportingTo(notificationService, "2025-01-15T09:00:00Z");
    LocalDate today = LocalDate.of(2025, 1, 15);
    var tuv100Result = buildTestResult(TUV100, today);
    var tkf100Result = buildTestResult(TKF100, today);
    given(navCalculationService.calculate(eq(TUV100), eq(today), any(NavPriceMoment.class)))
        .willReturn(tuv100Result);
    given(navCalculationService.calculate(eq(TKF100), eq(today), any(NavPriceMoment.class)))
        .willReturn(tkf100Result);
    given(navPublisher.publish(tuv100Result)).willReturn(SENT);
    given(navPublisher.publish(tkf100Result)).willReturn(NOT_SENT);

    job.calculateAfternoonNav();

    then(notificationService)
        .should()
        .sendMessage(startsWith("✅ NAV TKF100 pipeline ("), eq(INVESTMENT));
  }

  @Test
  void aSelfHealRunThatSendsOneOfItsFundsStillPostsItsPipelineLine() {
    var notificationService = mock(OperationsNotificationService.class);
    var job = jobReportingTo(notificationService, "2025-01-15T09:30:00Z");
    LocalDate today = LocalDate.of(2025, 1, 15);
    var tuk75Result = buildTestResult(TUK75, today);
    var tuk00Result = buildTestResult(TUK00, today);
    given(navCalculationService.calculate(eq(TUK75), eq(today), any(NavPriceMoment.class)))
        .willReturn(tuk75Result);
    given(navCalculationService.calculate(eq(TUK00), eq(today), any(NavPriceMoment.class)))
        .willReturn(tuk00Result);
    given(navPublisher.publish(tuk75Result)).willReturn(NOT_SENT);
    given(navPublisher.publish(tuk00Result)).willReturn(SENT);

    job.recoverPipeline(TUK75, List.of(TUK75, TUK00), job.onePriceRefresh());

    then(notificationService)
        .should()
        .sendMessage(startsWith("✅ NAV TUK75 pipeline [self-heal] ("), eq(INVESTMENT));
  }

  @Test
  void aSelfHealRunWhoseOtherFundWasAlreadyPublishedStillPostsItsPipelineLine() {
    var notificationService = mock(OperationsNotificationService.class);
    var job = jobReportingTo(notificationService, "2025-01-15T09:30:00Z");
    LocalDate today = LocalDate.of(2025, 1, 15);
    LocalDate previousWorkingDay = LocalDate.of(2025, 1, 14);
    given(navReportRepository.existsPublishedByNavDateAndFundCode(previousWorkingDay, "TUK75"))
        .willReturn(false);
    given(navReportRepository.existsPublishedByNavDateAndFundCode(previousWorkingDay, "TUK00"))
        .willReturn(true);
    var tuk75Result = buildTestResult(TUK75, today);
    given(navCalculationService.calculate(eq(TUK75), eq(today), any(NavPriceMoment.class)))
        .willReturn(tuk75Result);
    given(navPublisher.publish(tuk75Result)).willReturn(NOT_SENT);

    job.recoverPipeline(TUK75, List.of(TUK75, TUK00), job.onePriceRefresh());

    then(notificationService)
        .should()
        .sendMessage(startsWith("✅ NAV TUK75 pipeline [self-heal] ("), eq(INVESTMENT));
  }

  @Test
  void aRunThatFailsBeforeReachingAnyFundIsReportedAsFailed() {
    var notificationService = mock(OperationsNotificationService.class);
    var job = jobReportingTo(notificationService, "2025-01-15T09:00:00Z");
    given(navReportRepository.existsPublishedByNavDateAndFundCode(any(), any()))
        .willThrow(new IllegalStateException("connection lost"));

    assertThatThrownBy(() -> job.recoverPipeline(TUK75, List.of(TUK75), job.onePriceRefresh()))
        .isInstanceOf(IllegalStateException.class);

    then(notificationService)
        .should()
        .sendMessage(contains("❌ NAV Calculation FAILED (0s)"), eq(INVESTMENT));
    then(notificationService).should(never()).sendMessage(startsWith("✅"), eq(INVESTMENT));
  }

  private NavCalculationJob jobReportingTo(
      OperationsNotificationService notificationService, String instant) {
    var clock = Clock.fixed(Instant.parse(instant), TALLINN);
    ClockHolder.setClock(clock);
    var job =
        new NavCalculationJob(
            navCalculationService,
            navPublisher,
            navReportRepository,
            publicHolidays,
            new NavPriceRefresher(fundValueIndexingJob, storedPricesReader, clock),
            clock,
            eventPublisher,
            new PipelineTracker(),
            new PipelineNotifier(notificationService));
    willAnswer(
            invocation -> {
              if (invocation.getArgument(0) instanceof RunNavCalculationRequested request) {
                job.onNavCalculationRequested(request);
              }
              return null;
            })
        .given(eventPublisher)
        .publishEvent(any(Object.class));
    return job;
  }

  @Test
  void onNavCalculationRequested_continuesWhenRefreshThrows() {
    var job = jobOn("2025-01-15T14:30:00Z");

    LocalDate today = LocalDate.of(2025, 1, 15);
    doThrow(new RuntimeException("HTTP connection failed"))
        .when(fundValueIndexingJob)
        .refreshForNavCalculation();
    NavCalculationResult result = buildTestResult(today);
    when(navCalculationService.calculate(eq(TKF100), eq(today), any(NavPriceMoment.class)))
        .thenReturn(result);

    job.onNavCalculationRequested(
        new RunNavCalculationRequested(List.of(TKF100), job.onePriceRefresh()));

    verify(navCalculationService).calculate(eq(TKF100), eq(today), any(NavPriceMoment.class));
    verify(navPublisher).publish(result);
  }

  @Test
  void calculatePillar2NavRunsPipelinePerFund() {
    var job = jobOn("2025-01-15T09:00:00Z");

    job.calculatePillar2Nav();

    for (TulevaFund fund : getPillar2Funds()) {
      verify(eventPublisher).publishEvent(requestFor(List.of(fund)));
    }
    verify(pipelineNotifier, times(getPillar2Funds().size())).sendCompleted(any());
  }

  @Test
  void calculateAfternoonNav_runsTuv100BeforeTkf100EachInItsOwnPipeline() {
    var job = jobOn("2025-01-15T13:20:00Z");

    job.calculateAfternoonNav();

    InOrder inOrder = inOrder(eventPublisher);
    inOrder.verify(eventPublisher).publishEvent(requestFor(List.of(TUV100)));
    inOrder.verify(eventPublisher).publishEvent(requestFor(List.of(TKF100)));
    inOrder.verifyNoMoreInteractions();
    verify(pipelineNotifier, times(2)).sendCompleted(any());
  }

  @Test
  void calculateAfternoonNav_stillCalculatesTkf100_whenTuv100PipelineThrows() {
    List<Object> publishedEvents = new ArrayList<>();
    var job = jobOn("2025-01-15T13:20:00Z", failingFor(List.of(TUV100), publishedEvents));

    job.calculateAfternoonNav();

    assertThat(fundsRequestedIn(publishedEvents)).containsExactly(List.of(TKF100));
    verify(pipelineNotifier, times(2)).sendCompleted(any());
    verify(pipelineTracker, times(2)).clear();
  }

  @Test
  void calculatePillar2Nav_stillCalculatesTuk00_whenTuk75PipelineThrows() {
    List<Object> publishedEvents = new ArrayList<>();
    var job = jobOn("2025-01-15T09:00:00Z", failingFor(List.of(TUK75), publishedEvents));

    job.calculatePillar2Nav();

    assertThat(fundsRequestedIn(publishedEvents)).containsExactly(List.of(TUK00));
    verify(pipelineNotifier, times(2)).sendCompleted(any());
    verify(pipelineTracker, times(2)).clear();
  }

  @Test
  void scheduledNavJobs_neverShareACron() {
    assertThat(scheduledNavJobs().stream().map(NavCalculationJobTest::resolvedCron).toList())
        .doesNotHaveDuplicates();
  }

  @Test
  void scheduledNavJobs_calculateEveryNavFundOnceAtItsOwnCutoff() {
    var cronByCalculatedFund =
        scheduledNavJobs().stream()
            .flatMap(
                scheduledJob ->
                    fundsCalculatedBy(scheduledJob).stream()
                        .map(fund -> Map.entry(fund, resolvedCron(scheduledJob))))
            .toList();

    assertThat(cronByCalculatedFund)
        .containsExactlyInAnyOrderElementsOf(
            Arrays.stream(TulevaFund.values())
                .filter(TulevaFund::hasNavCalculation)
                .map(fund -> Map.entry(fund, fund.navCronExpression()))
                .toList());
  }

  private static List<Method> scheduledNavJobs() {
    return Arrays.stream(NavCalculationJob.class.getMethods())
        .filter(method -> method.isAnnotationPresent(Scheduled.class))
        .toList();
  }

  private static String resolvedCron(Method scheduledJob) {
    return new SpelExpressionParser()
        .parseExpression(scheduledJob.getAnnotation(Scheduled.class).cron(), TEMPLATE_EXPRESSION)
        .getValue(String.class);
  }

  private List<TulevaFund> fundsCalculatedBy(Method scheduledJob) {
    List<Object> publishedEvents = new ArrayList<>();
    var job = jobOn("2025-01-15T13:20:00Z", publishedEvents::add);
    try {
      scheduledJob.invoke(job);
    } catch (ReflectiveOperationException e) {
      throw new IllegalStateException(
          "Scheduled NAV job could not be invoked: method=" + scheduledJob.getName(), e);
    }
    return publishedEvents.stream()
        .map(RunNavCalculationRequested.class::cast)
        .flatMap(requested -> requested.funds().stream())
        .toList();
  }

  private static Object requestFor(List<TulevaFund> funds) {
    return argThat(
        event ->
            event instanceof RunNavCalculationRequested request && request.funds().equals(funds));
  }

  private static List<List<TulevaFund>> fundsRequestedIn(List<Object> publishedEvents) {
    return publishedEvents.stream()
        .map(RunNavCalculationRequested.class::cast)
        .map(RunNavCalculationRequested::funds)
        .toList();
  }

  private static ApplicationEventPublisher failingFor(
      List<TulevaFund> failingFunds, List<Object> publishedEvents) {
    return event -> {
      if (event instanceof RunNavCalculationRequested request
          && request.funds().equals(failingFunds)) {
        throw new IllegalStateException("NAV pipeline failed: event=" + event);
      }
      publishedEvents.add(event);
    };
  }

  private NavCalculationJob jobRunningItsOwnPipelines(Clock clock) {
    var job =
        new NavCalculationJob(
            navCalculationService,
            navPublisher,
            navReportRepository,
            publicHolidays,
            new NavPriceRefresher(fundValueIndexingJob, storedPricesReader, clock),
            clock,
            eventPublisher,
            pipelineTracker,
            pipelineNotifier);
    willAnswer(
            invocation -> {
              if (invocation.getArgument(0) instanceof RunNavCalculationRequested request) {
                job.onNavCalculationRequested(request);
              }
              return null;
            })
        .given(eventPublisher)
        .publishEvent(any(Object.class));
    return job;
  }

  private static Object tickTenSeconds(MutableClock clock) {
    clock.tick(10);
    return null;
  }

  private NavCalculationJob jobOn(String instant) {
    return jobOn(instant, eventPublisher);
  }

  private NavCalculationJob jobOn(String instant, ApplicationEventPublisher publisher) {
    Clock clock = Clock.fixed(Instant.parse(instant), TALLINN);
    return new NavCalculationJob(
        navCalculationService,
        navPublisher,
        navReportRepository,
        publicHolidays,
        new NavPriceRefresher(fundValueIndexingJob, storedPricesReader, clock),
        clock,
        publisher,
        pipelineTracker,
        pipelineNotifier);
  }

  private NavPriceMoment givenPricesStoredBy(Instant refreshFinished, LocalDate earliestPriceDate) {
    var storedPrices = new StoredPrices(earliestPriceDate, List.of());
    given(storedPricesReader.pricesStoredBy(refreshFinished, earliestPriceDate))
        .willReturn(storedPrices);
    return pricesStoredBy(refreshFinished, storedPrices);
  }

  private NavCalculationResult buildTestResult(LocalDate date) {
    return buildTestResult(TKF100, date);
  }

  private NavCalculationResult buildTestResult(TulevaFund fund, LocalDate date) {
    return NavCalculationResult.builder()
        .fund(fund)
        .calculationDate(date)
        .securitiesValue(new BigDecimal("900000.00"))
        .cashPosition(new BigDecimal("50000.00"))
        .receivables(BigDecimal.ZERO)
        .pendingSubscriptions(BigDecimal.ZERO)
        .pendingRedemptions(BigDecimal.ZERO)
        .managementFeeAccrual(BigDecimal.ZERO)
        .depotFeeAccrual(BigDecimal.ZERO)
        .payables(BigDecimal.ZERO)
        .blackrockAdjustment(BigDecimal.ZERO)
        .aum(new BigDecimal("950000.00"))
        .unitsOutstanding(new BigDecimal("100000.00000"))
        .navPerUnit(new BigDecimal("9.50000"))
        .positionReportDate(date)
        .priceDate(date)
        .calculatedAt(Instant.now())
        .securitiesDetail(List.of())
        .build();
  }
}
