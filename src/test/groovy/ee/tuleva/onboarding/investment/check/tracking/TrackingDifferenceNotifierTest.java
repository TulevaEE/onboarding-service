package ee.tuleva.onboarding.investment.check.tracking;

import static ee.tuleva.onboarding.investment.TrackingCheckType.BENCHMARK;
import static ee.tuleva.onboarding.investment.TrackingCheckType.BENCHMARK_MODEL;
import static ee.tuleva.onboarding.investment.TrackingCheckType.MODEL_PORTFOLIO;
import static ee.tuleva.onboarding.notification.OperationsNotificationService.Channel.INVESTMENT;
import static ee.tuleva.onboarding.tulevafund.TulevaFund.TUK00;
import static ee.tuleva.onboarding.tulevafund.TulevaFund.TUK75;
import static ee.tuleva.onboarding.tulevafund.TulevaFund.TUV100;
import static java.math.BigDecimal.ZERO;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.assertArg;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.startsWith;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.then;
import static org.mockito.BDDMockito.willThrow;
import static org.mockito.Mockito.never;

import ee.tuleva.onboarding.investment.check.tracking.BenchmarkModelCheck.NoHoldingMeasured;
import ee.tuleva.onboarding.notification.OperationsNotificationService;
import ee.tuleva.onboarding.tulevafund.TulevaFund;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;

@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class TrackingDifferenceNotifierTest {

  private static final NoHoldingMeasured NO_HOLDING_MEASURED =
      new NoHoldingMeasured(TUK75, LocalDate.of(2026, 4, 3), List.of("IE00B4L5Y983 (MSCI_WORLD)"));
  private static final String NO_HOLDING_MEASURED_LINE =
      "\n  ⚠️ fund=TUK75, checkDate=2026-04-03, BENCHMARK_MODEL measured no holding for want of a"
          + " benchmark price (insert it, then backfill the date):"
          + " holdings=IE00B4L5Y983 (MSCI_WORLD)";

  @Mock OperationsNotificationService notificationService;
  @Mock TrackingDifferenceCalculator calculator;
  @Mock RedemptionCycleLookup redemptionCycleLookup;

  @InjectMocks TrackingDifferenceNotifier notifier;

  @BeforeEach
  void setUp() {
    given(calculator.escalationThresholdDays(any(LocalDate.class))).willReturn(3);
    given(calculator.escalationNetTdThreshold(any(LocalDate.class)))
        .willReturn(new BigDecimal("0.005"));
  }

  @Test
  void sendsAllClearWhenNoBreaches() {
    var result = result(false, 0, BigDecimal.ZERO);

    notifier.notify(List.of(result));

    then(notificationService).should().sendMessage(contains("within limits"), eq(INVESTMENT));
  }

  @Test
  void sendsBreachNotification() {
    var result = result(true, 1, new BigDecimal("0.0015"));

    notifier.notify(List.of(result));

    then(notificationService).should().sendMessage(contains("TD BREACH DETECTED"), eq(INVESTMENT));
  }

  @Test
  void aBreachOnADayWithNoBeginningOfDayPositionsStillShowsCashFeeAndResidual() {
    var result =
        TrackingDifferenceResult.builder()
            .fund(TUK75)
            .checkDate(LocalDate.of(2026, 4, 3))
            .checkType(MODEL_PORTFOLIO)
            .trackingDifference(new BigDecimal("-0.0065"))
            .fundReturn(new BigDecimal("0.0035"))
            .benchmarkReturn(new BigDecimal("0.0100"))
            .breach(true)
            .consecutiveBreachDays(1)
            .securityAttributions(List.of())
            .cashDrag(new BigDecimal("-0.0010"))
            .feeDrag(new BigDecimal("-0.0005"))
            .residual(new BigDecimal("-0.0050"))
            .build();

    notifier.notify(List.of(result));

    then(notificationService)
        .should()
        .sendMessage(
            assertArg(
                message ->
                    assertThat(message)
                        .contains("Cash drag: -0.10%", "Fee drag: -0.05%", "Residual: -0.50%")),
            eq(INVESTMENT));
  }

  @Test
  void withinLimitsNamesAHoldingThatLeftTheNavReportWithoutAListedSale() {
    var result =
        result(false, 0, BigDecimal.ZERO).toBuilder()
            .unmatchedExit(new UnmatchedExit("IE00B4L5Y983", new BigDecimal("5000"), null))
            .build();

    notifier.notify(List.of(result));

    then(notificationService)
        .should()
        .sendMessage(
            contains(
                "navResidual not evaluated: a holding left the NAV report"
                    + " without a listed sale of all its units: isin=IE00B4L5Y983,"
                    + " openingUnits=5000, listedSaleUnits=none"),
            eq(INVESTMENT));
  }

  @Test
  void withinLimitsIsNotMarkedGreenWhenAHoldingLeftTheNavReportWithoutAListedSale() {
    var result =
        result(false, 0, BigDecimal.ZERO).toBuilder()
            .unmatchedExit(new UnmatchedExit("IE00B4L5Y983", new BigDecimal("5000"), null))
            .build();

    notifier.notify(List.of(result));

    then(notificationService)
        .should()
        .sendMessage(startsWith("⚠️ TUK75 TD check completed: within limits"), eq(INVESTMENT));
  }

  @Test
  void aBreachElsewhereStillNamesAHoldingThatLeftTheNavReportWithoutAListedSale() {
    var benchmarkModelBreach =
        result(true, 1, new BigDecimal("0.0015")).toBuilder().checkType(BENCHMARK_MODEL).build();
    var modelPortfolioWithAnExit =
        result(false, 0, BigDecimal.ZERO).toBuilder()
            .unmatchedExit(new UnmatchedExit("IE00B4L5Y983", new BigDecimal("5000"), null))
            .build();

    notifier.notify(List.of(modelPortfolioWithAnExit, benchmarkModelBreach));

    then(notificationService)
        .should()
        .sendMessage(
            contains(
                "a holding left the NAV report without a listed sale of all its units:"
                    + " isin=IE00B4L5Y983, openingUnits=5000, listedSaleUnits=none"),
            eq(INVESTMENT));
  }

  @Test
  void withinLimitsShowsGreenIcon() {
    var result = result(false, 0, BigDecimal.ZERO);

    notifier.notify(List.of(result));

    then(notificationService).should().sendMessage(contains("✅"), eq(INVESTMENT));
  }

  @Test
  void breachShowsRedIconInHeaderAndLine() {
    var result = result(true, 1, new BigDecimal("0.0015"));

    notifier.notify(List.of(result));

    var captor = org.mockito.ArgumentCaptor.forClass(String.class);
    then(notificationService).should().sendMessage(captor.capture(), eq(INVESTMENT));
    var message = captor.getValue();
    assertThat(message).contains("🛑 TD BREACH DETECTED");
    assertThat(message).contains("🛑 [TUK75]");
  }

  @Test
  void checkCouldNotRunShowsYellowIcon() {
    notifier.notifyCheckCouldNotRun(TUK75, LocalDate.of(2026, 6, 25));

    then(notificationService).should().sendMessage(contains("⚠️"), eq(INVESTMENT));
  }

  @Test
  void includesFullAttributionDetail() {
    var attributions =
        List.of(
            new SecurityAttribution(
                "IE00A",
                new BigDecimal("0.60"),
                new BigDecimal("0.55"),
                new BigDecimal("-0.05"),
                new BigDecimal("0.02"),
                null,
                new BigDecimal("-0.001"),
                List.of()),
            new SecurityAttribution(
                "IE00B",
                new BigDecimal("0.20"),
                new BigDecimal("0.25"),
                new BigDecimal("0.05"),
                new BigDecimal("-0.01"),
                null,
                new BigDecimal("-0.0005"),
                List.of()),
            new SecurityAttribution(
                "IE00C",
                new BigDecimal("0.10"),
                new BigDecimal("0.10"),
                new BigDecimal("0.00"),
                new BigDecimal("0.005"),
                null,
                new BigDecimal("0.0000"),
                List.of()),
            new SecurityAttribution(
                "IE00D",
                new BigDecimal("0.10"),
                new BigDecimal("0.10"),
                new BigDecimal("0.00"),
                new BigDecimal("-0.003"),
                null,
                new BigDecimal("0.0000"),
                List.of()));

    var result =
        TrackingDifferenceResult.builder()
            .fund(TUK75)
            .checkDate(LocalDate.of(2026, 4, 3))
            .checkType(MODEL_PORTFOLIO)
            .trackingDifference(new BigDecimal("0.0015"))
            .fundReturn(new BigDecimal("0.0100"))
            .benchmarkReturn(new BigDecimal("0.0085"))
            .breach(true)
            .consecutiveBreachDays(1)
            .consecutiveNetTd(new BigDecimal("0.0015"))
            .securityAttributions(attributions)
            .cashDrag(new BigDecimal("-0.001"))
            .feeDrag(new BigDecimal("-0.00001"))
            .residual(new BigDecimal("0.00051"))
            .build();

    notifier.notify(List.of(result));

    var captor = org.mockito.ArgumentCaptor.forClass(String.class);
    then(notificationService).should().sendMessage(captor.capture(), eq(INVESTMENT));
    var message = captor.getValue();

    assertThat(message).contains("IE00A").contains("IE00B").contains("IE00C").contains("IE00D");
    assertThat(message).contains("weight");
    assertThat(message).contains("Fee drag");
    assertThat(message).contains("Residual");
  }

  @Test
  void sendsEscalationWhenThreeConsecutiveDaysAndNetSumExceedsThreshold() {
    var result = result(true, 3, new BigDecimal("0.005"));

    notifier.notify(List.of(result));

    then(notificationService).should().sendMessage(contains("TD ESCALATION"), eq(INVESTMENT));
  }

  @Test
  void escalatesOnConsecutiveNavResidualBreachesEvenWhenModelTdBelowThreshold() {
    // navResidual breached for 3 consecutive days; the compounded fund-vs-model TD nets out small
    // (below the 0.005 threshold) but the persistent NAV-correctness breach must still escalate.
    var result =
        TrackingDifferenceResult.builder()
            .fund(TUK75)
            .checkDate(LocalDate.of(2026, 4, 3))
            .checkType(MODEL_PORTFOLIO)
            .trackingDifference(new BigDecimal("0.0001"))
            .fundReturn(new BigDecimal("0.0100"))
            .benchmarkReturn(new BigDecimal("0.0099"))
            .breach(false)
            .consecutiveBreachDays(3)
            .consecutiveNetTd(new BigDecimal("0.0001"))
            .securityAttributions(List.of())
            .cashDrag(BigDecimal.ZERO)
            .feeDrag(BigDecimal.ZERO)
            .residual(BigDecimal.ZERO)
            .bodImpliedFundReturn(new BigDecimal("0.0070"))
            .navResidual(new BigDecimal("0.0030"))
            .navResidualBreach(true)
            .escalationNavResidualBreach(true)
            .build();

    notifier.notify(List.of(result));

    then(notificationService).should().sendMessage(contains("TD ESCALATION"), eq(INVESTMENT));
  }

  @Test
  void escalationShowsCompoundedReturnsAndMultiDayAttribution() {
    var attrs =
        java.util.Map.of(
            "IE00BFG1TM61", new BigDecimal("0.0020"),
            "IE0009FT4LX4", new BigDecimal("-0.0008"));
    var result =
        TrackingDifferenceResult.builder()
            .fund(TUK75)
            .checkDate(LocalDate.of(2026, 4, 5))
            .checkType(MODEL_PORTFOLIO)
            .trackingDifference(new BigDecimal("0.0015"))
            .fundReturn(new BigDecimal("0.0320"))
            .benchmarkReturn(new BigDecimal("0.0275"))
            .breach(true)
            .consecutiveBreachDays(4)
            .consecutiveNetTd(new BigDecimal("0.0060"))
            .compoundedFundReturn(new BigDecimal("0.0320"))
            .compoundedBenchmarkReturn(new BigDecimal("0.0275"))
            .escalationAttributions(attrs)
            .escalationCashDrag(new BigDecimal("-0.0012"))
            .escalationFeeDrag(new BigDecimal("-0.0005"))
            .escalationResidual(new BigDecimal("0.0002"))
            .securityAttributions(List.of())
            .cashDrag(BigDecimal.ZERO)
            .feeDrag(BigDecimal.ZERO)
            .residual(BigDecimal.ZERO)
            .build();

    notifier.notify(List.of(result));

    var captor = org.mockito.ArgumentCaptor.forClass(String.class);
    then(notificationService).should().sendMessage(captor.capture(), eq(INVESTMENT));
    var message = captor.getValue();
    assertThat(message).contains("TD ESCALATION");
    assertThat(message).contains("4 consecutive days");
    assertThat(message).contains("Compounded: fund=");
    assertThat(message).contains("Multi-day attribution (arithmetic sum of daily contributions):");
    assertThat(message).contains("IE00BFG1TM61");
    assertThat(message).contains("Cash drag:");
    assertThat(message).contains("Fee drag:");
    assertThat(message).contains("Residual:");
  }

  @Test
  void showsNavResidualAsNonBlockingWhenModelTdBreachIsExplained() {
    var result =
        TrackingDifferenceResult.builder()
            .fund(TUK75)
            .checkDate(LocalDate.of(2026, 4, 3))
            .checkType(MODEL_PORTFOLIO)
            .trackingDifference(new BigDecimal("-0.0021"))
            .fundReturn(new BigDecimal("0.0023"))
            .benchmarkReturn(new BigDecimal("0.0044"))
            .breach(true)
            .consecutiveBreachDays(1)
            .consecutiveNetTd(new BigDecimal("-0.0021"))
            .securityAttributions(List.of())
            .cashDrag(BigDecimal.ZERO)
            .feeDrag(BigDecimal.ZERO)
            .residual(BigDecimal.ZERO)
            .bodImpliedFundReturn(new BigDecimal("0.0023"))
            .navResidual(new BigDecimal("0.00001"))
            .navResidualBreach(false)
            .build();

    notifier.notify(List.of(result));

    var captor = org.mockito.ArgumentCaptor.forClass(String.class);
    then(notificationService).should().sendMessage(captor.capture(), eq(INVESTMENT));
    var message = captor.getValue();
    assertThat(message).contains("NAV residual").contains("non-blocking");
  }

  @Test
  void withinLimitsDisclosesWhenNavResidualNotEvaluated() {
    // No breach, but the begin-of-day gate was skipped (bodImpliedFundReturn null) — "within
    // limits"
    // must say so rather than imply the NAV residual was validated clean.
    var result =
        TrackingDifferenceResult.builder()
            .fund(TUK75)
            .checkDate(LocalDate.of(2026, 4, 3))
            .checkType(MODEL_PORTFOLIO)
            .trackingDifference(new BigDecimal("0.0005"))
            .fundReturn(new BigDecimal("0.0100"))
            .benchmarkReturn(new BigDecimal("0.0095"))
            .breach(false)
            .consecutiveBreachDays(0)
            .consecutiveNetTd(BigDecimal.ZERO)
            .securityAttributions(List.of())
            .cashDrag(BigDecimal.ZERO)
            .feeDrag(BigDecimal.ZERO)
            .residual(BigDecimal.ZERO)
            .bodImpliedFundReturn(null)
            .navResidual(null)
            .navResidualBreach(false)
            .build();

    notifier.notify(List.of(result));

    var captor = org.mockito.ArgumentCaptor.forClass(String.class);
    then(notificationService).should().sendMessage(captor.capture(), eq(INVESTMENT));
    var message = captor.getValue();
    assertThat(message)
        .contains("within limits")
        .contains("TD=+0.05%")
        .contains("navResidual not evaluated");
  }

  @Test
  void withinLimitsHasNoDisclosureWhenNavResidualEvaluated() {
    var result =
        TrackingDifferenceResult.builder()
            .fund(TUK75)
            .checkDate(LocalDate.of(2026, 4, 3))
            .checkType(MODEL_PORTFOLIO)
            .trackingDifference(new BigDecimal("0.0005"))
            .fundReturn(new BigDecimal("0.0100"))
            .benchmarkReturn(new BigDecimal("0.0095"))
            .breach(false)
            .consecutiveBreachDays(0)
            .consecutiveNetTd(BigDecimal.ZERO)
            .securityAttributions(List.of())
            .cashDrag(BigDecimal.ZERO)
            .feeDrag(BigDecimal.ZERO)
            .residual(BigDecimal.ZERO)
            .bodImpliedFundReturn(new BigDecimal("0.0100"))
            .navResidual(BigDecimal.ZERO)
            .navResidualBreach(false)
            .build();

    notifier.notify(List.of(result));

    var captor = org.mockito.ArgumentCaptor.forClass(String.class);
    then(notificationService).should().sendMessage(captor.capture(), eq(INVESTMENT));
    var message = captor.getValue();
    assertThat(message).contains("within limits");
    assertThat(message).contains("TD=+0.05%").contains("navResidual 0.00%");
    assertThat(message).doesNotContain("not evaluated");
  }

  @Test
  void notifyCheckCouldNotRunSendsExplicitMessage() {
    notifier.notifyCheckCouldNotRun(TUK75, LocalDate.of(2026, 6, 25));

    var captor = org.mockito.ArgumentCaptor.forClass(String.class);
    then(notificationService).should().sendMessage(captor.capture(), eq(INVESTMENT));
    var message = captor.getValue();
    assertThat(message).contains("TD CHECK DID NOT RUN").contains("TUK75").contains("2026-06-25");
    assertThat(message).doesNotContain("within limits");
  }

  @Test
  void notifyCheckFailedNamesTheErrorRatherThanMissingData() {
    notifier.notifyCheckFailed(TUK75, LocalDate.of(2026, 6, 25), "connection reset");

    then(notificationService)
        .should()
        .sendMessage(
            "⚠️ TD CHECK FAILED: fund=TUK75, date=2026-06-25 — the check errored (connection"
                + " reset); NAV report published WITHOUT tracking-difference validation",
            INVESTMENT);
  }

  @Test
  void swallowsExceptionWhenCheckFailedNotificationFails() {
    willThrow(new RuntimeException("Slack down"))
        .given(notificationService)
        .sendMessage(any(String.class), eq(INVESTMENT));

    assertThatCode(() -> notifier.notifyCheckFailed(TUK75, LocalDate.of(2026, 6, 25), "boom"))
        .doesNotThrowAnyException();

    then(notificationService).should().sendMessage(any(String.class), eq(INVESTMENT));
  }

  @Test
  void swallowsExceptionWhenCheckCouldNotRunNotificationFails() {
    org.mockito.BDDMockito.willThrow(new RuntimeException("Slack down"))
        .given(notificationService)
        .sendMessage(any(String.class), eq(INVESTMENT));

    notifier.notifyCheckCouldNotRun(TUK75, LocalDate.of(2026, 6, 25));

    then(notificationService).should().sendMessage(any(String.class), eq(INVESTMENT));
  }

  @Test
  void withinLimitsAcrossMultipleFundsSeparatesEachOnItsOwnLine() {
    var tuk75 = withinLimitsResult(TUK75);
    var tuv100 = withinLimitsResult(TulevaFund.TUV100);

    notifier.notify(List.of(tuk75, tuv100));

    var captor = org.mockito.ArgumentCaptor.forClass(String.class);
    then(notificationService).should().sendMessage(captor.capture(), eq(INVESTMENT));
    var message = captor.getValue();
    assertThat(message)
        .contains("TUK75 TD check completed: within limits")
        .contains("TUV100 TD check completed: within limits");
    assertThat(message.lines().filter(l -> l.contains("within limits")).count()).isEqualTo(2);
  }

  @Test
  void withinLimitsForNonModelPortfolioCheckOmitsNavResidual() {
    var result =
        TrackingDifferenceResult.builder()
            .fund(TUK75)
            .checkDate(LocalDate.of(2026, 4, 3))
            .checkType(BENCHMARK_MODEL)
            .trackingDifference(new BigDecimal("0.0005"))
            .fundReturn(new BigDecimal("0.0100"))
            .benchmarkReturn(new BigDecimal("0.0095"))
            .breach(false)
            .consecutiveBreachDays(0)
            .consecutiveNetTd(BigDecimal.ZERO)
            .securityAttributions(List.of())
            .cashDrag(BigDecimal.ZERO)
            .feeDrag(BigDecimal.ZERO)
            .residual(BigDecimal.ZERO)
            .build();

    notifier.notify(List.of(result));

    var captor = org.mockito.ArgumentCaptor.forClass(String.class);
    then(notificationService).should().sendMessage(captor.capture(), eq(INVESTMENT));
    var message = captor.getValue();
    assertThat(message).contains("within limits").contains("BENCHMARK_MODEL");
    assertThat(message).doesNotContain("navResidual");
  }

  @Test
  void withinLimitsFlagsAFundMeasuredAgainstAnOutOfDateIndexPriceAndNamesTheHolding() {
    notifier.notify(List.of(withinLimitsAgainstAStaleProxyPrice()));

    then(notificationService)
        .should()
        .sendMessage(
            assertArg(
                message ->
                    assertThat(message)
                        .startsWith("⚠️ TUK75 TD check completed: within limits")
                        .containsOnlyOnce(STALE_PROXY_PRICE_WARNING)),
            eq(INVESTMENT));
  }

  @Test
  void anOutOfDateIndexPriceOnAFundWithinLimitsStillShowsWhenAnotherFundBreaches() {
    var otherFundBreach =
        result(true, 1, new BigDecimal("0.0015")).toBuilder().fund(TUV100).build();

    notifier.notify(List.of(withinLimitsAgainstAStaleProxyPrice(), otherFundBreach));

    then(notificationService)
        .should()
        .sendMessage(
            assertArg(
                message ->
                    assertThat(message)
                        .startsWith("🛑 TD BREACH DETECTED\n")
                        .containsOnlyOnce(STALE_PROXY_PRICE_WARNING)),
            eq(INVESTMENT));
  }

  @Test
  void aGapFillSummaryNamesARewrittenDayMeasuredAgainstAnOutOfDateIndexPrice() {
    notifier.notifyGapFillSummary(
        gapFill(withinLimitsAgainstAStaleProxyPrice(), result(false, 0, ZERO)));

    then(notificationService)
        .should()
        .sendMessage(
            assertArg(
                message ->
                    assertThat(message)
                        .contains("No breach on any of them.")
                        .containsOnlyOnce(STALE_PROXY_PRICE_WARNING)),
            eq(INVESTMENT));
  }

  @Test
  void aBackfillSummaryNamesABackfilledDayMeasuredAgainstAnOutOfDateIndexPrice() {
    notifier.notifyBackfillSummary(
        7, List.of(withinLimitsAgainstAStaleProxyPrice(), result(false, 0, ZERO)));

    then(notificationService)
        .should()
        .sendMessage(
            assertArg(
                message ->
                    assertThat(message)
                        .contains("TUK75 BENCHMARK_MODEL: 1 check dates")
                        .containsOnlyOnce(STALE_PROXY_PRICE_WARNING)),
            eq(INVESTMENT));
  }

  private static final String STALE_PROXY_PRICE_WARNING =
      "\n  ⚠️ TUK75 BENCHMARK_MODEL: IE000I9HGDZ3 index price out of date: IE00B4L5Y983 has no"
          + " price for 2026-11-11 in any source, used 2026-11-10";

  private static TrackingDifferenceResult withinLimitsAgainstAStaleProxyPrice() {
    return TrackingDifferenceResult.builder()
        .fund(TUK75)
        .checkDate(LocalDate.of(2026, 11, 11))
        .checkType(BENCHMARK_MODEL)
        .trackingDifference(new BigDecimal("0.0005"))
        .fundReturn(new BigDecimal("0.0005"))
        .benchmarkReturn(BigDecimal.ZERO)
        .breach(false)
        .consecutiveBreachDays(0)
        .consecutiveNetTd(BigDecimal.ZERO)
        .securityAttributions(
            List.of(
                new SecurityAttribution(
                    "IE000I9HGDZ3",
                    null,
                    new BigDecimal("0.25"),
                    null,
                    new BigDecimal("0.0005"),
                    BigDecimal.ZERO,
                    new BigDecimal("0.0005"),
                    List.of(
                        new StaleBenchmarkPrice(
                            "IE00B4L5Y983",
                            LocalDate.of(2026, 11, 11),
                            LocalDate.of(2026, 11, 10))))))
        .cashDrag(BigDecimal.ZERO)
        .feeDrag(BigDecimal.ZERO)
        .residual(BigDecimal.ZERO)
        .build();
  }

  @Test
  void alertsWhenNavResidualBreachesEvenIfModelTdWithinLimits() {
    // NAV error whose effect offsets the model deviation: fund-vs-model TD is below threshold but
    // the navResidual breaches and blocks the NAV report — must not be reported as within limits.
    var result =
        TrackingDifferenceResult.builder()
            .fund(TUK75)
            .checkDate(LocalDate.of(2026, 4, 3))
            .checkType(MODEL_PORTFOLIO)
            .trackingDifference(new BigDecimal("0.0005"))
            .fundReturn(new BigDecimal("0.0100"))
            .benchmarkReturn(new BigDecimal("0.0095"))
            .breach(false)
            .consecutiveBreachDays(0)
            .consecutiveNetTd(BigDecimal.ZERO)
            .securityAttributions(List.of())
            .cashDrag(BigDecimal.ZERO)
            .feeDrag(BigDecimal.ZERO)
            .residual(BigDecimal.ZERO)
            .bodImpliedFundReturn(new BigDecimal("0.0009"))
            .navResidual(new BigDecimal("0.0091"))
            .navResidualBreach(true)
            .build();

    notifier.notify(List.of(result));

    var captor = org.mockito.ArgumentCaptor.forClass(String.class);
    then(notificationService).should().sendMessage(captor.capture(), eq(INVESTMENT));
    var message = captor.getValue();
    assertThat(message).contains("TD BREACH DETECTED").contains("BLOCKS NAV");
    assertThat(message).doesNotContain("within limits");
  }

  @Test
  void showsNavResidualNotEvaluatedWhenBeginningOfDayHoldingsUnavailable() {
    // Fail-soft: bodImpliedFundReturn null means the navResidual gate was skipped; must not read as
    // "validated clean".
    var result =
        TrackingDifferenceResult.builder()
            .fund(TUK75)
            .checkDate(LocalDate.of(2026, 4, 3))
            .checkType(MODEL_PORTFOLIO)
            .trackingDifference(new BigDecimal("0.0015"))
            .fundReturn(new BigDecimal("0.0100"))
            .benchmarkReturn(new BigDecimal("0.0085"))
            .breach(true)
            .consecutiveBreachDays(1)
            .consecutiveNetTd(new BigDecimal("0.0015"))
            .securityAttributions(List.of())
            .cashDrag(BigDecimal.ZERO)
            .feeDrag(BigDecimal.ZERO)
            .residual(BigDecimal.ZERO)
            .bodImpliedFundReturn(null)
            .navResidual(null)
            .navResidualBreach(false)
            .build();

    notifier.notify(List.of(result));

    var captor = org.mockito.ArgumentCaptor.forClass(String.class);
    then(notificationService).should().sendMessage(captor.capture(), eq(INVESTMENT));
    var message = captor.getValue();
    assertThat(message).contains("NAV residual: not evaluated");
    assertThat(message).doesNotContain("non-blocking");
  }

  @Test
  void includesActionHintForModelPortfolio() {
    var result = result(true, 1, new BigDecimal("0.0015"));

    notifier.notify(List.of(result));

    var captor = org.mockito.ArgumentCaptor.forClass(String.class);
    then(notificationService).should().sendMessage(captor.capture(), eq(INVESTMENT));
    assertThat(captor.getValue()).contains("check NAV calculation");
  }

  @Test
  void includesActionHintAndAttributionForBenchmarkModel() {
    var attributions =
        List.of(
            new SecurityAttribution(
                "IE00BFG1TM61",
                null,
                new BigDecimal("0.40"),
                null,
                new BigDecimal("0.015"),
                new BigDecimal("0.010"),
                new BigDecimal("0.002"),
                List.of()),
            new SecurityAttribution(
                "IE00BKPTWY98",
                null,
                new BigDecimal("0.20"),
                null,
                new BigDecimal("0.008"),
                new BigDecimal("0.012"),
                new BigDecimal("-0.0008"),
                List.of()));

    var result =
        TrackingDifferenceResult.builder()
            .fund(TUK75)
            .checkDate(LocalDate.of(2026, 4, 3))
            .checkType(BENCHMARK_MODEL)
            .trackingDifference(new BigDecimal("0.005"))
            .fundReturn(new BigDecimal("0.0100"))
            .benchmarkReturn(new BigDecimal("0.0050"))
            .breach(true)
            .consecutiveBreachDays(1)
            .consecutiveNetTd(new BigDecimal("0.005"))
            .securityAttributions(attributions)
            .cashDrag(BigDecimal.ZERO)
            .feeDrag(BigDecimal.ZERO)
            .residual(BigDecimal.ZERO)
            .benchmarkNames(List.of("MSCI_EM", "MSCI_WORLD"))
            .build();

    notifier.notify(List.of(result));

    var captor = org.mockito.ArgumentCaptor.forClass(String.class);
    then(notificationService).should().sendMessage(captor.capture(), eq(INVESTMENT));
    var message = captor.getValue();
    assertThat(message).contains("Holdings vs their benchmarks: MSCI_EM, MSCI_WORLD.");
    assertThat(message).contains("check an outsized contribution for a stale price");
    assertThat(message).contains("IE00BFG1TM61").contains("IE00BKPTWY98");
    assertThat(message).contains("instrument").contains("index").contains("contributes");
  }

  @Test
  void filtersBenchmarkAcwiFromSlackAlerts() {
    var benchmarkResult =
        TrackingDifferenceResult.builder()
            .fund(TUK75)
            .checkDate(LocalDate.of(2026, 4, 3))
            .checkType(BENCHMARK)
            .trackingDifference(new BigDecimal("0.005"))
            .fundReturn(new BigDecimal("0.0100"))
            .benchmarkReturn(new BigDecimal("0.0050"))
            .breach(true)
            .consecutiveBreachDays(1)
            .consecutiveNetTd(new BigDecimal("0.005"))
            .securityAttributions(List.of())
            .cashDrag(BigDecimal.ZERO)
            .feeDrag(BigDecimal.ZERO)
            .residual(BigDecimal.ZERO)
            .build();

    notifier.notify(List.of(benchmarkResult));

    var captor = org.mockito.ArgumentCaptor.forClass(String.class);
    then(notificationService).should().sendMessage(captor.capture(), eq(INVESTMENT));
    // The ACWI benchmark is suppressed, so a breach on it must not raise a TD BREACH. But a run
    // holding only benchmark results checked nothing anyone acts on, so it must not report
    // "within limits" either - that is the same false all-clear as an empty run.
    assertThat(captor.getValue())
        .doesNotContain("TD BREACH DETECTED")
        .doesNotContain("within limits")
        .contains("produced no tracking difference results");
  }

  @Test
  void noEscalationWhenNetSumBelowThreshold() {
    // 3 consecutive days but net sum below the 0.005 threshold
    var result = result(true, 3, new BigDecimal("0.001"));

    notifier.notify(List.of(result));

    then(notificationService).should().sendMessage(contains("TD BREACH DETECTED"), eq(INVESTMENT));
  }

  @Test
  void mixedBreachAndNonBreachResultsSkipsNonBreaches() {
    var breachResult = result(true, 1, new BigDecimal("0.003"));
    var nonBreachResult = result(false, 0, BigDecimal.ZERO);

    notifier.notify(List.of(breachResult, nonBreachResult));

    var captor = org.mockito.ArgumentCaptor.forClass(String.class);
    then(notificationService).should().sendMessage(captor.capture(), eq(INVESTMENT));
    assertThat(captor.getValue()).contains("TD BREACH DETECTED");
    assertThat(captor.getValue()).doesNotContain("within limits");
  }

  @Test
  void isEscalationFallsBackWhenParameterMissing() {
    given(calculator.escalationThresholdDays(any(LocalDate.class)))
        .willThrow(new IllegalStateException("No parameter"));
    given(calculator.escalationNetTdThreshold(any(LocalDate.class)))
        .willThrow(new IllegalStateException("No parameter"));

    var result = result(true, 4, new BigDecimal("0.006"));

    notifier.notify(List.of(result));

    var captor = org.mockito.ArgumentCaptor.forClass(String.class);
    then(notificationService).should().sendMessage(captor.capture(), eq(INVESTMENT));
    assertThat(captor.getValue()).contains("TD ESCALATION");
  }

  @Test
  void escalationFallbackKeepsTheThirdBreachDayABreachSinceSisekord4P11_8NotifiesOnTheFourth() {
    given(calculator.escalationThresholdDays(any(LocalDate.class)))
        .willThrow(new IllegalStateException("No parameter"));
    given(calculator.escalationNetTdThreshold(any(LocalDate.class)))
        .willThrow(new IllegalStateException("No parameter"));

    var result = result(true, 3, new BigDecimal("0.006"));

    notifier.notify(List.of(result));

    var captor = org.mockito.ArgumentCaptor.forClass(String.class);
    then(notificationService).should().sendMessage(captor.capture(), eq(INVESTMENT));
    assertThat(captor.getValue()).contains("TD BREACH DETECTED").doesNotContain("TD ESCALATION");
  }

  @Test
  void escalationFallbackNetTdThresholdMatchesSeededValue() {
    given(calculator.escalationThresholdDays(any(LocalDate.class)))
        .willThrow(new IllegalStateException("No parameter"));
    given(calculator.escalationNetTdThreshold(any(LocalDate.class)))
        .willThrow(new IllegalStateException("No parameter"));

    var result = result(true, 4, new BigDecimal("0.003"));

    notifier.notify(List.of(result));

    then(notificationService).should().sendMessage(contains("TD ESCALATION"), eq(INVESTMENT));
  }

  @Test
  void escalationFallbackStillFiltersAStreakThatNetsOutBelowTheDailyThreshold() {
    given(calculator.escalationThresholdDays(any(LocalDate.class)))
        .willThrow(new IllegalStateException("No parameter"));
    given(calculator.escalationNetTdThreshold(any(LocalDate.class)))
        .willThrow(new IllegalStateException("No parameter"));

    var result = result(true, 4, new BigDecimal("0.0002"));

    notifier.notify(List.of(result));

    then(notificationService).should().sendMessage(contains("TD BREACH DETECTED"), eq(INVESTMENT));
  }

  @Test
  void aCleanDayEndingAThreeDayStreakSaysItIsWithinLimitsAndThatTheNotificationIsDueToday() {
    givenTheNotificationFallsDueOnWorkingDay(4);
    var streak =
        new ConsecutiveBreachTracker.ConsecutiveBreachInfo(
            3,
            new BigDecimal("0.0060"),
            new BigDecimal("0.0060"),
            ZERO,
            Map.of("IE00BFG1TM61", new BigDecimal("0.0040")),
            new BigDecimal("-0.0010"),
            ZERO,
            ZERO,
            false,
            false,
            false,
            0,
            0);

    notifier.notify(List.of(cleanDayEnding(streak)));

    then(notificationService)
        .should()
        .sendMessage(
            """
            🛑 TD ESCALATION — CONSECUTIVE BREACH DAYS

            🛑 [TUK75] MODEL_PORTFOLIO 2026-04-03: within limits (TD=+0.05%), but the 3 working \
            days before it breached. Sisekord 4 p 11.8 makes the notification due on this day, \
            working day 4: identify the cause and act on it.
              [3 consecutive days, compounded TD=+0.60%]
              Compounded: fund=+0.60%, benchmark=0.00%
              Multi-day attribution (arithmetic sum of daily contributions):
                IE00BFG1TM61: +0.40%
                Cash drag: -0.10%""",
            INVESTMENT);
  }

  @Test
  void aCleanDayAfterUncheckedDaysEndingAThreeDayStreakSaysTheNotificationIsLate() {
    givenTheNotificationFallsDueOnWorkingDay(4);
    var streak =
        new ConsecutiveBreachTracker.ConsecutiveBreachInfo(
            3,
            new BigDecimal("0.0060"),
            new BigDecimal("0.0060"),
            ZERO,
            Map.of(),
            ZERO,
            ZERO,
            ZERO,
            false,
            false,
            false,
            1,
            1);

    notifier.notify(List.of(cleanDayEnding(streak)));

    then(notificationService)
        .should()
        .sendMessage(
            """
            🛑 TD ESCALATION — CONSECUTIVE BREACH DAYS

            🛑 [TUK75] MODEL_PORTFOLIO 2026-04-03: within limits (TD=+0.05%). The last check \
            before it, 2 working days earlier, closed a 3-day breach streak, and no check ran in \
            between. Sisekord 4 p 11.8 made the notification due on working day 4, which had no \
            check, so it is sent now, late: identify the cause and act on it.
              [4 consecutive days, 2 of them with no check, compounded TD over the checked \
            days=+0.60%]
              Compounded: fund=+0.60%, benchmark=0.00%""",
            INVESTMENT);
  }

  @Test
  void anUncheckedThirdDayIsAssumedToHaveBreachedSoTheCleanDayAfterItIsNotifiedAsTheFourth() {
    givenTheNotificationFallsDueOnWorkingDay(4);

    notifier.notify(List.of(cleanDayEnding(streakOf(2, 0, 1))));

    then(notificationService)
        .should()
        .sendMessage(
            """
            🛑 TD ESCALATION — CONSECUTIVE BREACH DAYS

            🛑 [TUK75] MODEL_PORTFOLIO 2026-04-03: within limits (TD=+0.05%), but the 3 working \
            days before it breached. Sisekord 4 p 11.8 makes the notification due on this day, \
            working day 4: identify the cause and act on it.
              [3 consecutive days, 1 of them with no check, compounded TD over the checked \
            days=+0.60%]
              Compounded: fund=+0.60%, benchmark=0.00%""",
            INVESTMENT);
  }

  @Test
  void twoBreachDaysAndTwoUncheckedDaysBeforeACleanDayAreNotifiedLateForTheFourthWorkingDay() {
    givenTheNotificationFallsDueOnWorkingDay(4);

    notifier.notify(List.of(cleanDayEnding(streakOf(2, 0, 2))));

    then(notificationService)
        .should()
        .sendMessage(
            """
            🛑 TD ESCALATION — CONSECUTIVE BREACH DAYS

            🛑 [TUK75] MODEL_PORTFOLIO 2026-04-03: within limits (TD=+0.05%). The last check \
            before it, 3 working days earlier, closed a 2-day breach streak, and no check ran in \
            between. Sisekord 4 p 11.8 made the notification due on working day 4, which had no \
            check, so it is sent now, late: identify the cause and act on it.
              [4 consecutive days, 2 of them with no check, compounded TD over the checked \
            days=+0.60%]
              Compounded: fund=+0.60%, benchmark=0.00%""",
            INVESTMENT);
  }

  @Test
  void aBreachDayAndAnUncheckedDayBeforeACleanDayAreNotNotified() {
    givenTheNotificationFallsDueOnWorkingDay(4);

    notifier.notify(List.of(cleanDayEnding(streakOf(1, 0, 1))));

    var captor = org.mockito.ArgumentCaptor.forClass(String.class);
    then(notificationService).should().sendMessage(captor.capture(), eq(INVESTMENT));
    assertThat(captor.getValue())
        .contains("✅ TUK75 TD check completed: within limits")
        .doesNotContain("TD ESCALATION");
  }

  @Test
  void aBreachStreakRunningAcrossUncheckedDaysSaysHowManyAndThatItsTdCoversOnlyTheCheckedOnes() {
    givenTheNotificationFallsDueOnWorkingDay(4);
    var result =
        result(true, 4, new BigDecimal("0.0060")).toBuilder().escalationUncheckedDays(1).build();

    notifier.notify(List.of(result));

    var captor = org.mockito.ArgumentCaptor.forClass(String.class);
    then(notificationService).should().sendMessage(captor.capture(), eq(INVESTMENT));
    assertThat(captor.getValue())
        .contains("TD ESCALATION")
        .contains(
            "[4 consecutive days, 1 of them with no check, compounded TD over the checked days=");
  }

  @Test
  void aCleanDayEndingAStreakOfThreeNavResidualBreachesIsNotifiedEvenWhenTheirTdNetsOut() {
    givenTheNotificationFallsDueOnWorkingDay(4);

    notifier.notify(List.of(cleanDayEnding(threeDayStreak("0.0002", true))));

    var captor = org.mockito.ArgumentCaptor.forClass(String.class);
    then(notificationService).should().sendMessage(captor.capture(), eq(INVESTMENT));
    assertThat(captor.getValue())
        .contains("TD ESCALATION")
        .contains("The streak includes a NAV residual breach, which escalates whatever its TD.");
  }

  @Test
  void aCleanDayEndingAThreeDayStreakWhoseTdNetsOutIsReportedWithinLimits() {
    givenTheNotificationFallsDueOnWorkingDay(4);

    notifier.notify(List.of(cleanDayEnding(threeDayStreak("0.0005", false))));

    var captor = org.mockito.ArgumentCaptor.forClass(String.class);
    then(notificationService).should().sendMessage(captor.capture(), eq(INVESTMENT));
    assertThat(captor.getValue())
        .contains("✅ TUK75 TD check completed: within limits")
        .doesNotContain("TD ESCALATION");
  }

  @Test
  void aCleanDayEndingAStreakThatAlreadyReachedTheNotificationDayIsNotNotifiedAgain() {
    givenTheNotificationFallsDueOnWorkingDay(4);
    var fourDayStreak =
        new ConsecutiveBreachTracker.ConsecutiveBreachInfo(
            4,
            new BigDecimal("0.0080"),
            new BigDecimal("0.0080"),
            ZERO,
            Map.of(),
            ZERO,
            ZERO,
            ZERO,
            false,
            false,
            false,
            0,
            0);

    notifier.notify(List.of(cleanDayEnding(fourDayStreak)));

    var captor = org.mockito.ArgumentCaptor.forClass(String.class);
    then(notificationService).should().sendMessage(captor.capture(), eq(INVESTMENT));
    assertThat(captor.getValue())
        .contains("✅ TUK75 TD check completed: within limits")
        .doesNotContain("TD ESCALATION");
  }

  @Test
  void aBreachOfAnotherFundKeepsItsBreachHeaderBesideACleanDayThatIsNotified() {
    givenTheNotificationFallsDueOnWorkingDay(4);
    var otherFundBreach =
        result(true, 1, new BigDecimal("0.0015")).toBuilder().fund(TUV100).build();

    notifier.notify(List.of(cleanDayEnding(threeDayStreak("0.0060", false)), otherFundBreach));

    var captor = org.mockito.ArgumentCaptor.forClass(String.class);
    then(notificationService).should().sendMessage(captor.capture(), eq(INVESTMENT));
    assertThat(captor.getValue())
        .startsWith("🛑 TD ESCALATION — CONSECUTIVE BREACH DAYS\n🛑 TD BREACH DETECTED\n")
        .contains("[TUK75] MODEL_PORTFOLIO 2026-04-03: within limits (TD=")
        .contains("[TUV100] MODEL_PORTFOLIO 2026-04-03: TD=+0.15%");
  }

  @Test
  void aFourthBreachDayThatNetsTheStreakBelowTheThresholdEscalatesForTheThreeDaysBeforeIt() {
    givenTheNotificationFallsDueOnWorkingDay(4);
    var result =
        result(true, 4, new BigDecimal("0.0008")).toBuilder()
            .streakBefore(threeDayStreak("0.0028", false))
            .build();

    notifier.notify(List.of(result));

    then(notificationService).should().sendMessage(contains("TD ESCALATION"), eq(INVESTMENT));
  }

  @Test
  void aFourthBreachDayWhoseStreakBeforeNetsOutBelowTheThresholdIsJudgedOnItsOwnStreak() {
    givenTheNotificationFallsDueOnWorkingDay(4);
    var result =
        result(true, 4, new BigDecimal("0.0008")).toBuilder()
            .streakBefore(threeDayStreak("0.0005", false))
            .build();

    notifier.notify(List.of(result));

    var captor = org.mockito.ArgumentCaptor.forClass(String.class);
    then(notificationService).should().sendMessage(captor.capture(), eq(INVESTMENT));
    assertThat(captor.getValue()).contains("TD BREACH DETECTED").doesNotContain("TD ESCALATION");
  }

  @Test
  void escalationFallbackNotifiesACleanDayEndingAThreeDayStreak() {
    given(calculator.escalationThresholdDays(any(LocalDate.class)))
        .willThrow(new IllegalStateException("No parameter"));
    given(calculator.escalationNetTdThreshold(any(LocalDate.class)))
        .willThrow(new IllegalStateException("No parameter"));

    notifier.notify(List.of(cleanDayEnding(threeDayStreak("0.0015", false))));

    var captor = org.mockito.ArgumentCaptor.forClass(String.class);
    then(notificationService).should().sendMessage(captor.capture(), eq(INVESTMENT));
    assertThat(captor.getValue())
        .contains("TD ESCALATION")
        .contains("decided on built-in fallback constants");
  }

  private void givenTheNotificationFallsDueOnWorkingDay(int workingDay) {
    given(calculator.escalationThresholdDays(any(LocalDate.class))).willReturn(workingDay);
    given(calculator.escalationNetTdThreshold(any(LocalDate.class)))
        .willReturn(new BigDecimal("0.001"));
  }

  private TrackingDifferenceResult cleanDayEnding(
      ConsecutiveBreachTracker.ConsecutiveBreachInfo streak) {
    return withinLimitsResult(TUK75).toBuilder().streakBefore(streak).build();
  }

  private static ConsecutiveBreachTracker.ConsecutiveBreachInfo streakOf(
      int checkedThroughDays, int uncheckedDaysInside, int uncheckedDaysSince) {
    return new ConsecutiveBreachTracker.ConsecutiveBreachInfo(
        checkedThroughDays,
        new BigDecimal("0.0060"),
        new BigDecimal("0.0060"),
        ZERO,
        Map.of(),
        ZERO,
        ZERO,
        ZERO,
        false,
        false,
        false,
        uncheckedDaysInside,
        uncheckedDaysSince);
  }

  private static ConsecutiveBreachTracker.ConsecutiveBreachInfo threeDayStreak(
      String compoundedTd, boolean hadNavResidualBreach) {
    return new ConsecutiveBreachTracker.ConsecutiveBreachInfo(
        3,
        new BigDecimal(compoundedTd),
        new BigDecimal(compoundedTd),
        ZERO,
        Map.of(),
        ZERO,
        ZERO,
        ZERO,
        hadNavResidualBreach,
        false,
        false,
        0,
        0);
  }

  @Test
  void escalationWithoutCompoundedReturnsSkipsCompoundedLine() {
    var result =
        TrackingDifferenceResult.builder()
            .fund(TUK75)
            .checkDate(LocalDate.of(2026, 4, 5))
            .checkType(MODEL_PORTFOLIO)
            .trackingDifference(new BigDecimal("0.0015"))
            .fundReturn(new BigDecimal("0.0100"))
            .benchmarkReturn(new BigDecimal("0.0085"))
            .breach(true)
            .consecutiveBreachDays(4)
            .consecutiveNetTd(new BigDecimal("0.0060"))
            .compoundedFundReturn(null)
            .compoundedBenchmarkReturn(null)
            .escalationAttributions(null)
            .securityAttributions(List.of())
            .cashDrag(BigDecimal.ZERO)
            .feeDrag(BigDecimal.ZERO)
            .residual(BigDecimal.ZERO)
            .build();

    notifier.notify(List.of(result));

    var captor = org.mockito.ArgumentCaptor.forClass(String.class);
    then(notificationService).should().sendMessage(captor.capture(), eq(INVESTMENT));
    var message = captor.getValue();
    assertThat(message).contains("TD ESCALATION");
    assertThat(message).contains("4 consecutive days");
    assertThat(message).doesNotContain("Compounded: fund=");
    assertThat(message).doesNotContain("Multi-day attribution");
  }

  @Test
  void escalationWithEmptyAttributionsSkipsAttributionSection() {
    var result =
        TrackingDifferenceResult.builder()
            .fund(TUK75)
            .checkDate(LocalDate.of(2026, 4, 5))
            .checkType(MODEL_PORTFOLIO)
            .trackingDifference(new BigDecimal("0.0015"))
            .fundReturn(new BigDecimal("0.0100"))
            .benchmarkReturn(new BigDecimal("0.0085"))
            .breach(true)
            .consecutiveBreachDays(3)
            .consecutiveNetTd(new BigDecimal("0.0060"))
            .compoundedFundReturn(new BigDecimal("0.0300"))
            .compoundedBenchmarkReturn(new BigDecimal("0.0240"))
            .escalationAttributions(java.util.Map.of())
            .securityAttributions(List.of())
            .cashDrag(BigDecimal.ZERO)
            .feeDrag(BigDecimal.ZERO)
            .residual(BigDecimal.ZERO)
            .build();

    notifier.notify(List.of(result));

    var captor = org.mockito.ArgumentCaptor.forClass(String.class);
    then(notificationService).should().sendMessage(captor.capture(), eq(INVESTMENT));
    var message = captor.getValue();
    assertThat(message).contains("Compounded: fund=");
    assertThat(message).doesNotContain("Multi-day attribution");
  }

  @Test
  void escalationWithZeroDragsOmitsDragLines() {
    var attrs = java.util.Map.of("IE00BFG1TM61", new BigDecimal("0.0020"));
    var result =
        TrackingDifferenceResult.builder()
            .fund(TUK75)
            .checkDate(LocalDate.of(2026, 4, 5))
            .checkType(MODEL_PORTFOLIO)
            .trackingDifference(new BigDecimal("0.0015"))
            .fundReturn(new BigDecimal("0.0100"))
            .benchmarkReturn(new BigDecimal("0.0085"))
            .breach(true)
            .consecutiveBreachDays(3)
            .consecutiveNetTd(new BigDecimal("0.0060"))
            .compoundedFundReturn(new BigDecimal("0.0300"))
            .compoundedBenchmarkReturn(new BigDecimal("0.0240"))
            .escalationAttributions(attrs)
            .escalationCashDrag(BigDecimal.ZERO)
            .escalationFeeDrag(BigDecimal.ZERO)
            .escalationResidual(BigDecimal.ZERO)
            .securityAttributions(List.of())
            .cashDrag(BigDecimal.ZERO)
            .feeDrag(BigDecimal.ZERO)
            .residual(BigDecimal.ZERO)
            .build();

    notifier.notify(List.of(result));

    var captor = org.mockito.ArgumentCaptor.forClass(String.class);
    then(notificationService).should().sendMessage(captor.capture(), eq(INVESTMENT));
    var message = captor.getValue();
    assertThat(message).contains("Multi-day attribution (arithmetic sum of daily contributions):");
    assertThat(message).contains("IE00BFG1TM61");
    assertThat(message).doesNotContain("Cash drag:");
    assertThat(message).doesNotContain("Fee drag:");
    assertThat(message).doesNotContain("Residual:");
  }

  @Test
  void escalationWithNullDragsOmitsDragLines() {
    var attrs = java.util.Map.of("IE00BFG1TM61", new BigDecimal("0.0020"));
    var result =
        TrackingDifferenceResult.builder()
            .fund(TUK75)
            .checkDate(LocalDate.of(2026, 4, 5))
            .checkType(MODEL_PORTFOLIO)
            .trackingDifference(new BigDecimal("0.0015"))
            .fundReturn(new BigDecimal("0.0100"))
            .benchmarkReturn(new BigDecimal("0.0085"))
            .breach(true)
            .consecutiveBreachDays(3)
            .consecutiveNetTd(new BigDecimal("0.0060"))
            .compoundedFundReturn(new BigDecimal("0.0300"))
            .compoundedBenchmarkReturn(new BigDecimal("0.0240"))
            .escalationAttributions(attrs)
            .escalationCashDrag(null)
            .escalationFeeDrag(null)
            .escalationResidual(null)
            .securityAttributions(List.of())
            .cashDrag(BigDecimal.ZERO)
            .feeDrag(BigDecimal.ZERO)
            .residual(BigDecimal.ZERO)
            .build();

    notifier.notify(List.of(result));

    var captor = org.mockito.ArgumentCaptor.forClass(String.class);
    then(notificationService).should().sendMessage(captor.capture(), eq(INVESTMENT));
    assertThat(captor.getValue())
        .contains("Multi-day attribution (arithmetic sum of daily contributions):");
    assertThat(captor.getValue()).doesNotContain("Cash drag:");
  }

  private TrackingDifferenceResult withinLimitsResult(
      ee.tuleva.onboarding.tulevafund.TulevaFund fund) {
    return TrackingDifferenceResult.builder()
        .fund(fund)
        .checkDate(LocalDate.of(2026, 4, 3))
        .checkType(MODEL_PORTFOLIO)
        .trackingDifference(new BigDecimal("0.0005"))
        .fundReturn(new BigDecimal("0.0100"))
        .benchmarkReturn(new BigDecimal("0.0095"))
        .breach(false)
        .consecutiveBreachDays(0)
        .consecutiveNetTd(BigDecimal.ZERO)
        .securityAttributions(List.of())
        .cashDrag(BigDecimal.ZERO)
        .feeDrag(BigDecimal.ZERO)
        .residual(BigDecimal.ZERO)
        .bodImpliedFundReturn(new BigDecimal("0.0100"))
        .navResidual(BigDecimal.ZERO)
        .navResidualBreach(false)
        .build();
  }

  @Test
  void aRunThatDidNotRunSaysNothingWasCheckedAtAll() {
    notifier.notifyRunFailed("TD check", "connection reset");

    var captor = org.mockito.ArgumentCaptor.forClass(String.class);
    then(notificationService).should().sendMessage(captor.capture(), eq(INVESTMENT));
    assertThat(captor.getValue())
        .contains("TD check DID NOT RUN: connection reset")
        .contains("Nothing was checked");
  }

  @Test
  void aRunThatCoveredOnlySomeFundsNamesTheOnesItSkipped() {
    notifier.notifyRunIncomplete("TD check", "Incomplete price data:\nTUK75: IE00MISSING");

    var captor = org.mockito.ArgumentCaptor.forClass(String.class);
    then(notificationService).should().sendMessage(captor.capture(), eq(INVESTMENT));
    assertThat(captor.getValue())
        .contains("TD check RAN ONLY IN PART")
        .contains("TUK75: IE00MISSING")
        .contains("a whole fund or one check");
  }

  @Test
  void anUnexplainedResidualReportsBothTheResidualAndTheBandItLeft() {
    notifier.notifyResidualOutsideTolerance(
        TUK75,
        LocalDate.of(2026, 4, 1),
        LocalDate.of(2026, 4, 30),
        new BigDecimal("0.0012"),
        new BigDecimal("0.0005"));

    var captor = org.mockito.ArgumentCaptor.forClass(String.class);
    then(notificationService).should().sendMessage(captor.capture(), eq(INVESTMENT));
    assertThat(captor.getValue())
        .contains("TUK75")
        .contains("2026-04-01 to 2026-04-30")
        .contains("Residual 12.00 bps, tolerance 5.00 bps");
  }

  @Test
  void anUnexplainedResidualWithNoBandConfiguredSaysThereWasNone() {
    notifier.notifyResidualOutsideTolerance(
        TUK75, LocalDate.of(2026, 4, 1), LocalDate.of(2026, 4, 30), new BigDecimal("0.0012"), null);

    then(notificationService).should().sendMessage(contains("tolerance none bps"), eq(INVESTMENT));
  }

  @Test
  void aSlackFailureIsSwallowedRatherThanBreakingTheCaller() {
    willThrow(new RuntimeException("slack down"))
        .given(notificationService)
        .sendMessage(any(), eq(INVESTMENT));

    // The notifier is the last step of the check. Letting Slack take the run down with it would
    // turn a delivery problem into an unchecked NAV.
    assertThatCode(
            () -> {
              notifier.notifyRunFailed("TD check", "boom");
              notifier.notifyRunIncomplete("TD check", "boom");
              notifier.notifyCheckCouldNotRun(TUK75, LocalDate.of(2026, 4, 3));
              notifier.notifyResidualOutsideTolerance(
                  TUK75, LocalDate.of(2026, 4, 1), LocalDate.of(2026, 4, 30), ZERO, null);
              notifier.notify(List.of(result(true, 1, new BigDecimal("0.002"))));
            })
        .doesNotThrowAnyException();
  }

  @Test
  void aBenchmarkGapWithNoWeightBehindItStillNamesTheHoldings() {
    var result =
        result(false, 0, ZERO).toBuilder()
            .checkType(BENCHMARK_MODEL)
            .benchmarkGapIsins(List.of("IE00NOPROXY"))
            .benchmarkGapWeight(null)
            .build();

    notifier.notify(List.of(result));

    then(notificationService)
        .should()
        .sendMessage(contains("Part of the sleeve has no benchmark proxy"), eq(INVESTMENT));
  }

  @Test
  void aCleanDayWithAnUnmeasuredModelCheckOpensWithAWarningAndEndsWithTheHoldings() {
    notifier.notify(List.of(withinLimitsResult(TUK75)), List.of(NO_HOLDING_MEASURED));

    then(notificationService)
        .should()
        .sendMessage(
            assertArg(
                message ->
                    assertThat(message)
                        .startsWith("⚠️ TUK75 TD check completed: within limits")
                        .endsWith(NO_HOLDING_MEASURED_LINE)),
            eq(INVESTMENT));
  }

  @Test
  void onlyTheFundWithAnUnmeasuredModelCheckLosesItsAllClear() {
    notifier.notify(
        List.of(withinLimitsResult(TUK00), withinLimitsResult(TUK75)),
        List.of(NO_HOLDING_MEASURED));

    then(notificationService)
        .should()
        .sendMessage(
            assertArg(
                message ->
                    assertThat(message)
                        .contains("✅ TUK00 TD check completed: within limits")
                        .contains("⚠️ TUK75 TD check completed: within limits")
                        .doesNotContain("✅ TUK75")),
            eq(INVESTMENT));
  }

  @Test
  void aBreachDayEndsWithTheHoldingsTheModelCheckMeasuredNoneOfForWantOfABenchmarkPrice() {
    notifier.notify(
        List.of(result(true, 1, new BigDecimal("0.0015"))), List.of(NO_HOLDING_MEASURED));

    then(notificationService)
        .should()
        .sendMessage(
            assertArg(
                message ->
                    assertThat(message)
                        .startsWith("🛑 TD BREACH DETECTED")
                        .endsWith(NO_HOLDING_MEASURED_LINE)),
            eq(INVESTMENT));
  }

  @Test
  void aRunWithNothingToAlertOnStillEndsWithTheHoldingsTheModelCheckMeasuredNoneOf() {
    notifier.notify(
        List.of(result(false, 0, ZERO).toBuilder().checkType(BENCHMARK).build()),
        List.of(NO_HOLDING_MEASURED));

    then(notificationService)
        .should()
        .sendMessage(
            assertArg(
                message ->
                    assertThat(message)
                        .startsWith("⚠️ TD RUN produced no tracking difference results")
                        .endsWith(NO_HOLDING_MEASURED_LINE)),
            eq(INVESTMENT));
  }

  @Test
  void aTruncatedStreakIsReportedAsALowerBoundOnTheBreachMessage() {
    var result =
        result(true, 10, new BigDecimal("0.006")).toBuilder()
            .escalationCountTruncated(true)
            .build();

    notifier.notify(List.of(result));

    var captor = org.mockito.ArgumentCaptor.forClass(String.class);
    then(notificationService).should().sendMessage(captor.capture(), eq(INVESTMENT));
    assertThat(captor.getValue())
        .contains("TUK75 MODEL_PORTFOLIO: the streak fills the whole lookback window")
        .contains("at least 10 days");
  }

  @Test
  void aBenchmarkCheckThatCoveredOnlyPartOfTheSleeveSaysSo() {
    var result =
        TrackingDifferenceResult.builder()
            .fund(TUK75)
            .checkDate(LocalDate.of(2026, 4, 3))
            .checkType(BENCHMARK_MODEL)
            .trackingDifference(new BigDecimal("0.0001"))
            .fundReturn(new BigDecimal("0.0100"))
            .benchmarkReturn(new BigDecimal("0.0099"))
            .breach(false)
            .securityAttributions(List.of())
            .cashDrag(BigDecimal.ZERO)
            .feeDrag(BigDecimal.ZERO)
            .residual(BigDecimal.ZERO)
            .benchmarkGapIsins(List.of("IE00NOPROXY"))
            .benchmarkGapWeight(new BigDecimal("0.12"))
            .build();

    notifier.notify(List.of(result));

    var captor = org.mockito.ArgumentCaptor.forClass(String.class);
    then(notificationService).should().sendMessage(captor.capture(), eq(INVESTMENT));
    // Every holding is supposed to have a proxy with data behind it, so a gap is a data error.
    // Left unsaid, a check covering 88% of the sleeve reads as a clean all-clear over all of it.
    assertThat(captor.getValue()).contains("12.00%").contains("IE00NOPROXY");
  }

  @Test
  void anUncountableStreakWarningNamesTheFundItBelongsTo() {
    var breaching = result(true, 2, new BigDecimal("0.003"));
    var uncountable =
        result(false, 0, BigDecimal.ZERO).toBuilder().escalationCountUnavailable(true).build();

    notifier.notify(List.of(breaching, uncountable));

    var captor = org.mockito.ArgumentCaptor.forClass(String.class);
    then(notificationService).should().sendMessage(captor.capture(), eq(INVESTMENT));
    assertThat(captor.getValue())
        .contains("TUK75 MODEL_PORTFOLIO: the breach streak could not be counted");
  }

  @Test
  void aHoldingsVsIndexBreachAloneOpensAsANoticeSinceTheSisekordSetsItNoLimit() {
    var benchmarkModel =
        result(true, 1, new BigDecimal("0.0015")).toBuilder().checkType(BENCHMARK_MODEL).build();

    notifier.notify(List.of(benchmarkModel));

    then(notificationService)
        .should()
        .sendMessage(
            assertArg(
                message ->
                    assertThat(message)
                        .startsWith(
                            "⚠️ TD NOTICE — NO SISEKORD LIMIT\n\n"
                                + "⚠️ [TUK75] BENCHMARK_MODEL 2026-04-03: TD=+0.15%")
                        .doesNotContain("🛑")),
            eq(INVESTMENT));
  }

  @Test
  void
      aHoldingsVsIndexBreachBesideAModelPortfolioBreachOpensAsABreachWithEachLineMarkedByItsLimit() {
    var modelPortfolio = result(true, 1, new BigDecimal("0.0015"));
    var benchmarkModel = modelPortfolio.toBuilder().checkType(BENCHMARK_MODEL).build();

    notifier.notify(List.of(modelPortfolio, benchmarkModel));

    then(notificationService)
        .should()
        .sendMessage(
            assertArg(
                message ->
                    assertThat(message)
                        .startsWith(
                            "🛑 TD BREACH DETECTED\n\n🛑 [TUK75] MODEL_PORTFOLIO 2026-04-03")
                        .contains("\n⚠️ [TUK75] BENCHMARK_MODEL 2026-04-03")
                        .doesNotContain("TD NOTICE")),
            eq(INVESTMENT));
  }

  @Test
  void aHoldingsVsIndexBreachBesideAModelPortfolioWithinLimitsStillOpensAsANotice() {
    var modelPortfolioWithinLimits = result(false, 0, ZERO);
    var benchmarkModel =
        result(true, 1, new BigDecimal("0.0015")).toBuilder().checkType(BENCHMARK_MODEL).build();

    notifier.notify(List.of(modelPortfolioWithinLimits, benchmarkModel));

    then(notificationService)
        .should()
        .sendMessage(
            assertArg(
                message ->
                    assertThat(message)
                        .startsWith("⚠️ TD NOTICE — NO SISEKORD LIMIT\n")
                        .doesNotContain("🛑")),
            eq(INVESTMENT));
  }

  @Test
  void aHoldingsVsIndexBreachBesideALateModelPortfolioEscalationOpensAsABreachRatherThanANotice() {
    givenTheNotificationFallsDueOnWorkingDay(4);
    var lateModelPortfolioNotice = cleanDayEnding(threeDayStreak("0.0060", false));
    var benchmarkModel =
        result(true, 1, new BigDecimal("0.0015")).toBuilder().checkType(BENCHMARK_MODEL).build();

    notifier.notify(List.of(lateModelPortfolioNotice, benchmarkModel));

    then(notificationService)
        .should()
        .sendMessage(
            assertArg(
                message ->
                    assertThat(message)
                        .startsWith(
                            "🛑 TD ESCALATION — CONSECUTIVE BREACH DAYS\n🛑 TD BREACH DETECTED\n")
                        .contains("\n⚠️ [TUK75] BENCHMARK_MODEL 2026-04-03")
                        .doesNotContain("TD NOTICE")),
            eq(INVESTMENT));
  }

  @Test
  void aHoldingsVsIndexBreachOnTheFourthDayOfAStreakIsANoticeButNotAnEscalation() {
    givenTheNotificationFallsDueOnWorkingDay(4);
    var fourthBreachDay =
        result(true, 4, new BigDecimal("0.0060")).toBuilder().checkType(BENCHMARK_MODEL).build();

    notifier.notify(List.of(fourthBreachDay));

    then(notificationService)
        .should()
        .sendMessage(
            assertArg(
                message ->
                    assertThat(message)
                        .startsWith("⚠️ TD NOTICE — NO SISEKORD LIMIT\n")
                        .contains("⚠️ [TUK75] BENCHMARK_MODEL 2026-04-03: TD=+0.15%")
                        .doesNotContain("TD ESCALATION")
                        .doesNotContain("consecutive days")),
            eq(INVESTMENT));
  }

  @Test
  void aModelPortfolioBreachBesideAHoldingsVsIndexBreachStillEscalatesOnItsOwnStreak() {
    givenTheNotificationFallsDueOnWorkingDay(4);
    var modelPortfolio = result(true, 4, new BigDecimal("0.0060"));
    var benchmarkModel = modelPortfolio.toBuilder().checkType(BENCHMARK_MODEL).build();

    notifier.notify(List.of(modelPortfolio, benchmarkModel));

    then(notificationService)
        .should()
        .sendMessage(
            assertArg(
                message ->
                    assertThat(message)
                        .startsWith("🛑 TD ESCALATION — CONSECUTIVE BREACH DAYS\n")
                        .containsOnlyOnce("consecutive days, compounded TD=+0.60%")),
            eq(INVESTMENT));
  }

  @Test
  void aHoldingsVsIndexCleanDayEndingAThreeDayStreakIsNotNotifiedLate() {
    givenTheNotificationFallsDueOnWorkingDay(4);
    var cleanDay =
        cleanDayEnding(threeDayStreak("0.0060", false)).toBuilder()
            .checkType(BENCHMARK_MODEL)
            .build();

    notifier.notify(List.of(cleanDay));

    then(notificationService)
        .should()
        .sendMessage(
            assertArg(
                message ->
                    assertThat(message)
                        .startsWith("✅ TUK75 TD check completed: within limits")
                        .doesNotContain("TD ESCALATION")),
            eq(INVESTMENT));
  }

  @Test
  void aBackfillThatRewroteNothingSaysTheStoredEventsKeptTheirOldDefinition() {
    notifier.notifyBackfillSummary(7, List.of());

    var captor = org.mockito.ArgumentCaptor.forClass(String.class);
    then(notificationService).should().sendMessage(captor.capture(), eq(INVESTMENT));
    assertThat(captor.getValue())
        .contains("TD BACKFILL produced no results: daysBack=7")
        .contains("still carries the definition it was");
  }

  @Test
  void aBackfillReportsOneLinePerSubjectRatherThanOnePerRewrittenDay() {
    var results =
        List.of(
            result(false, 0, ZERO).toBuilder().checkDate(LocalDate.of(2026, 4, 1)).build(),
            result(true, 1, new BigDecimal("0.0015")).toBuilder()
                .checkDate(LocalDate.of(2026, 4, 3))
                .build(),
            result(false, 0, ZERO).toBuilder()
                .checkDate(LocalDate.of(2026, 4, 2))
                .checkType(BENCHMARK_MODEL)
                .build());

    notifier.notifyBackfillSummary(30, results);

    var captor = org.mockito.ArgumentCaptor.forClass(String.class);
    then(notificationService).should().sendMessage(captor.capture(), eq(INVESTMENT));
    assertThat(captor.getValue())
        .contains("TD BACKFILL COMPLETE: daysBack=30")
        .contains("TUK75 BENCHMARK_MODEL: 1 check dates 2026-04-02 to 2026-04-02, 0 breaches")
        .contains("TUK75 MODEL_PORTFOLIO: 2 check dates 2026-04-01 to 2026-04-03, 1 breaches");
  }

  @Test
  void aBackfillThatCouldNotRerunEveryDateIsHeadedIncompleteRatherThanComplete() {
    var results =
        List.of(
            result(true, 1, new BigDecimal("0.0015")).toBuilder()
                .checkDate(LocalDate.of(2026, 4, 3))
                .trackingDifference(new BigDecimal("0.0150"))
                .build());

    notifier.notifyIncompleteBackfillSummary(30, results);

    then(notificationService)
        .should()
        .sendMessage(
            """
            ⚠️ TD BACKFILL INCOMPLETE: daysBack=30
              The checks named in the message above were not re-run and keep their old \
            events, and the breach streaks counted after them still run through those events. \
            Rerun the backfill once their prices are in.

              TUK75 MODEL_PORTFOLIO: 1 check dates 2026-04-03 to 2026-04-03, 1 breaches, \
            largest TD +1.50%""",
            INVESTMENT);
  }

  @Test
  void theLargestBackfilledTdIsTheOneFurthestFromZeroInEitherDirection() {
    var results =
        List.of(
            result(false, 0, ZERO).toBuilder()
                .checkDate(LocalDate.of(2026, 4, 1))
                .trackingDifference(new BigDecimal("-0.0240"))
                .build(),
            result(false, 0, ZERO).toBuilder()
                .checkDate(LocalDate.of(2026, 4, 2))
                .trackingDifference(new BigDecimal("0.0080"))
                .build());

    notifier.notifyBackfillSummary(7, results);

    var captor = org.mockito.ArgumentCaptor.forClass(String.class);
    then(notificationService).should().sendMessage(captor.capture(), eq(INVESTMENT));
    assertThat(captor.getValue()).contains("largest TD -2.40%");
  }

  @Test
  void aBackfillSummaryThatCannotBeSentLeavesTheRewrittenDaysInPlace() {
    willThrow(new RuntimeException("Slack down"))
        .given(notificationService)
        .sendMessage(any(String.class), eq(INVESTMENT));

    assertThatCode(() -> notifier.notifyBackfillSummary(7, List.of(result(false, 0, ZERO))))
        .doesNotThrowAnyException();
  }

  @Test
  void aFundCheckedOnTwoBasesListsThemInAStableOrder() {
    var modelPortfolio = result(false, 0, ZERO);
    var benchmarkModel = result(false, 0, ZERO).toBuilder().checkType(BENCHMARK_MODEL).build();

    notifier.notify(List.of(modelPortfolio, benchmarkModel));

    var captor = org.mockito.ArgumentCaptor.forClass(String.class);
    then(notificationService).should().sendMessage(captor.capture(), eq(INVESTMENT));
    assertThat(captor.getValue().indexOf("BENCHMARK_MODEL"))
        .isLessThan(captor.getValue().indexOf("MODEL_PORTFOLIO"));
  }

  // Only the @Mock field was added when the lookup was wired in, so resolve() returned null in
  // every test and the PEVA/RAVA section was never proved to reach a message.
  @Test
  void namesThePevaRavaCycleOnAModelPortfolioBreach() {
    var result = result(true, 1, new BigDecimal("0.0015"));
    given(redemptionCycleLookup.resolve(TUK75, result.checkDate()))
        .willReturn(new RedemptionCycleHint(true, new BigDecimal("5928109.00"), null));

    notifier.notify(List.of(result));

    then(notificationService).should().sendMessage(contains("PEVA/RAVA"), eq(INVESTMENT));
  }

  @Test
  void doesNotLookUpARedemptionCycleForABenchmarkCheck() {
    var result =
        TrackingDifferenceResult.builder()
            .fund(TUK75)
            .checkDate(LocalDate.of(2026, 4, 3))
            .checkType(BENCHMARK)
            .trackingDifference(new BigDecimal("0.0015"))
            .fundReturn(new BigDecimal("0.0100"))
            .benchmarkReturn(new BigDecimal("0.0085"))
            .breach(true)
            .consecutiveBreachDays(1)
            .consecutiveNetTd(new BigDecimal("0.0015"))
            .securityAttributions(List.of())
            .cashDrag(ZERO)
            .feeDrag(ZERO)
            .residual(ZERO)
            .build();

    notifier.notify(List.of(result));

    then(redemptionCycleLookup).shouldHaveNoInteractions();
  }

  // A gap fill covering weeks of dates would otherwise send every historical breach through the
  // daily formatter, so a three-week-old breach arrives in the words of today's alert. The summary
  // has to date each breach and say up front that these are earlier days.
  @Test
  void theGapFillSummaryDatesEveryBreachItReplaysAndSaysTheyArePastDays() {
    var older =
        result(true, 2, new BigDecimal("0.004")).toBuilder()
            .checkDate(LocalDate.of(2026, 3, 20))
            .build();
    var newer =
        result(true, 3, new BigDecimal("0.006")).toBuilder()
            .checkDate(LocalDate.of(2026, 4, 3))
            .build();

    notifier.notifyGapFillSummary(gapFill(newer, older));

    then(notificationService)
        .should()
        .sendMessage(
            contains("TD GAP FILL: 2 past check dates rewritten, 2026-03-20 to 2026-04-03"),
            eq(INVESTMENT));
    then(notificationService).should().sendMessage(contains("2026-03-20 TUK75"), eq(INVESTMENT));
    then(notificationService)
        .should(never())
        .sendMessage(contains("🛑 TD BREACH DETECTED"), eq(INVESTMENT));
  }

  @Test
  void theGapFillSummarySaysSoWhenNoneOfTheFilledDaysBreached() {
    notifier.notifyGapFillSummary(
        gapFill(
            result(false, 0, ZERO),
            result(false, 0, ZERO).toBuilder().checkDate(LocalDate.of(2026, 4, 2)).build()));

    then(notificationService)
        .should()
        .sendMessage(contains("No breach on any of them."), eq(INVESTMENT));
  }

  @Test
  void theGapFillSummaryNamesTheDayWhoseNavResidualAnUnmatchedExitLeftUnchecked() {
    notifier.notifyGapFillSummary(gapFill(unmatchedExitOn(LocalDate.of(2026, 4, 2))));

    then(notificationService)
        .should()
        .sendMessage(
            """
            🕗 TD GAP FILL: 1 past check dates rewritten, 2026-04-02 to 2026-04-02 — these are \
            earlier days, not today's check
              No breach on any of them.
              ⚠️ 2026-04-02 TUK75 NAV residual not evaluated: a holding left the NAV report \
            without a listed sale of all its units: isin=IE00B4L5Y983, openingUnits=5000, \
            listedSaleUnits=none""",
            INVESTMENT);
  }

  @Test
  void theBackfillSummaryNamesTheDayWhoseNavResidualAnUnmatchedExitLeftUnchecked() {
    notifier.notifyBackfillSummary(30, List.of(unmatchedExitOn(LocalDate.of(2026, 4, 2))));

    then(notificationService)
        .should()
        .sendMessage(
            contains(
                "⚠️ 2026-04-02 TUK75 NAV residual not evaluated: a holding left the NAV report"
                    + " without a listed sale of all its units: isin=IE00B4L5Y983"),
            eq(INVESTMENT));
  }

  private TrackingDifferenceResult unmatchedExitOn(LocalDate checkDate) {
    return result(false, 0, ZERO).toBuilder()
        .checkDate(checkDate)
        .unmatchedExit(new UnmatchedExit("IE00B4L5Y983", new BigDecimal("5000"), null))
        .build();
  }

  @Test
  void theGapFillSummaryCarriesTheNotificationARewrittenCleanDayNowOwes() {
    givenTheNotificationFallsDueOnWorkingDay(4);
    var thirdBreachDay =
        result(true, 3, new BigDecimal("0.0060")).toBuilder()
            .checkDate(LocalDate.of(2026, 4, 2))
            .build();
    var fourthDayWithinLimits = cleanDayEnding(threeDayStreak("0.0060", false));

    notifier.notifyGapFillSummary(gapFill(thirdBreachDay, fourthDayWithinLimits));

    then(notificationService)
        .should()
        .sendMessage(
            """
            🕗 TD GAP FILL: 2 past check dates rewritten, 2026-04-02 to 2026-04-03 — these are \
            earlier days, not today's check
              🛑 2026-04-02 TUK75 MODEL_PORTFOLIO: TD=+0.15%, 3 consecutive days

            🛑 TD ESCALATION — CONSECUTIVE BREACH DAYS

            🛑 [TUK75] MODEL_PORTFOLIO 2026-04-03: within limits (TD=+0.05%), but the 3 working \
            days before it breached. Sisekord 4 p 11.8 makes the notification due on this day, \
            working day 4: identify the cause and act on it.
              [3 consecutive days, compounded TD=+0.60%]
              Compounded: fund=+0.60%, benchmark=0.00%""",
            INVESTMENT);
  }

  @Test
  void theGapFillSummaryOrdersBreachesOnOneDateByFundThenCheckType() {
    var sameDate = LocalDate.of(2026, 4, 3);
    var tuk75 = result(true, 2, new BigDecimal("0.004")).toBuilder().checkDate(sameDate).build();
    var tuv100 =
        result(true, 2, new BigDecimal("0.004")).toBuilder()
            .checkDate(sameDate)
            .fund(TUV100)
            .build();

    notifier.notifyGapFillSummary(gapFill(tuv100, tuk75));

    then(notificationService)
        .should()
        .sendMessage(contains("🛑 2026-04-03 TUK75 MODEL_PORTFOLIO"), eq(INVESTMENT));
    then(notificationService)
        .should()
        .sendMessage(contains("🛑 2026-04-03 TUV100 MODEL_PORTFOLIO"), eq(INVESTMENT));
  }

  @Test
  void theGapFillSummaryOrdersBreachesOfOneFundOnOneDateByCheckType() {
    var modelPortfolio = result(true, 2, new BigDecimal("0.004"));
    var benchmarkModel = modelPortfolio.toBuilder().checkType(BENCHMARK_MODEL).build();

    notifier.notifyGapFillSummary(gapFill(modelPortfolio, benchmarkModel));

    then(notificationService)
        .should()
        .sendMessage(
            """
            🕗 TD GAP FILL: 1 past check dates rewritten, 2026-04-03 to 2026-04-03 — these are \
            earlier days, not today's check
              ⚠️ 2026-04-03 TUK75 BENCHMARK_MODEL: TD=+0.15%, 2 consecutive days
              🛑 2026-04-03 TUK75 MODEL_PORTFOLIO: TD=+0.15%, 2 consecutive days""",
            INVESTMENT);
  }

  @Test
  void
      theGapFillSummaryMarksARewrittenHoldingsVsIndexBreachAsANoticeSinceTheSisekordSetsItNoLimit() {
    var benchmarkModel =
        result(true, 1, new BigDecimal("0.0015")).toBuilder().checkType(BENCHMARK_MODEL).build();

    notifier.notifyGapFillSummary(gapFill(benchmarkModel));

    then(notificationService)
        .should()
        .sendMessage(
            """
            🕗 TD GAP FILL: 1 past check dates rewritten, 2026-04-03 to 2026-04-03 — these are \
            earlier days, not today's check
              ⚠️ 2026-04-03 TUK75 BENCHMARK_MODEL: TD=+0.15%, 1 consecutive days""",
            INVESTMENT);
  }

  @Test
  void theGapFillSummaryNamesEveryDateRecheckedBecauseItsNavWasCorrectedAfterTheCheckRan() {
    var earlier = LocalDate.of(2026, 4, 2);
    var later = LocalDate.of(2026, 4, 3);
    var run =
        new GapFillRun(
            List.of(
                result(false, 0, ZERO).toBuilder().checkDate(earlier).build(),
                result(false, 0, ZERO).toBuilder().checkDate(later).build(),
                result(false, 0, ZERO).toBuilder().checkDate(earlier).fund(TUV100).build()),
            List.of(),
            Map.of(TUK75, List.of(earlier, later), TUV100, List.of(earlier)));

    notifier.notifyGapFillSummary(run);

    then(notificationService)
        .should()
        .sendMessage(
            """
            🕗 TD GAP FILL: 2 past check dates rewritten, 2026-04-02 to 2026-04-03 — these are \
            earlier days, not today's check
              Rechecked because the NAV changed after the check ran: TUK75 2026-04-02, \
            2026-04-03; TUV100 2026-04-02
              No breach on any of them.""",
            INVESTMENT);
  }

  @Test
  void theGapFillSummaryDoesNotCountAStaleDateItCouldNotRecheckAsRechecked() {
    var notRechecked = LocalDate.of(2026, 4, 2);
    var rechecked = LocalDate.of(2026, 4, 3);
    var run =
        new GapFillRun(
            List.of(
                result(true, 2, new BigDecimal("0.004")).toBuilder().checkDate(rechecked).build()),
            List.of(),
            Map.of(TUK75, List.of(notRechecked, rechecked)));

    notifier.notifyGapFillSummary(run);

    then(notificationService)
        .should()
        .sendMessage(
            """
            🕗 TD GAP FILL: 1 past check dates rewritten, 2026-04-03 to 2026-04-03 — these are \
            earlier days, not today's check
              Rechecked because the NAV changed after the check ran: TUK75 2026-04-03
              🛑 2026-04-03 TUK75 MODEL_PORTFOLIO: TD=+0.15%, 2 consecutive days""",
            INVESTMENT);
  }

  @Test
  void theGapFillSummaryCountsOnlyAModelPortfolioResultOfTheSameFundAsARecheck() {
    var earlier = LocalDate.of(2026, 4, 2);
    var later = LocalDate.of(2026, 4, 3);
    var run =
        new GapFillRun(
            List.of(
                result(false, 0, ZERO).toBuilder().checkDate(earlier).build(),
                result(false, 0, ZERO).toBuilder().checkDate(later).build(),
                result(false, 0, ZERO).toBuilder()
                    .checkDate(earlier)
                    .fund(TUV100)
                    .checkType(BENCHMARK_MODEL)
                    .build()),
            List.of(),
            Map.of(TUK75, List.of(later), TUV100, List.of(earlier)));

    notifier.notifyGapFillSummary(run);

    then(notificationService)
        .should()
        .sendMessage(
            """
            🕗 TD GAP FILL: 2 past check dates rewritten, 2026-04-02 to 2026-04-03 — these are \
            earlier days, not today's check
              Rechecked because the NAV changed after the check ran: TUK75 2026-04-03
              No breach on any of them.""",
            INVESTMENT);
  }

  @Test
  void theGapFillSummaryListsNoRecheckWhenNoNavWasCorrected() {
    notifier.notifyGapFillSummary(
        gapFill(
            result(true, 1, new BigDecimal("0.0015")),
            result(false, 0, ZERO).toBuilder().checkDate(LocalDate.of(2026, 4, 2)).build()));

    then(notificationService)
        .should()
        .sendMessage(
            """
            🕗 TD GAP FILL: 2 past check dates rewritten, 2026-04-02 to 2026-04-03 — these are \
            earlier days, not today's check
              🛑 2026-04-03 TUK75 MODEL_PORTFOLIO: TD=+0.15%, 1 consecutive days""",
            INVESTMENT);
  }

  @Test
  void theGapFillSummarySaysNothingWhenOnlyTheSuppressedBenchmarkWasRewritten() {
    notifier.notifyGapFillSummary(
        gapFill(result(false, 0, ZERO).toBuilder().checkType(BENCHMARK).build()));

    then(notificationService).shouldHaveNoInteractions();
  }

  @Test
  void anAttributionLeftUnwrittenBecauseOfStaleDatesNamesTheFundPeriodAndDates() {
    notifier.notifyAttributionNotWritten(
        TUK75,
        LocalDate.of(2026, 4, 1),
        LocalDate.of(2026, 4, 30),
        List.of(LocalDate.of(2026, 4, 10), LocalDate.of(2026, 4, 13)));

    then(notificationService)
        .should()
        .sendMessage(
            """
            ⚠️ TD ATTRIBUTION NOT WRITTEN: fund=TUK75, period=2026-04-01 to 2026-04-30
              The NAV of 2026-04-10, 2026-04-13 changed after the check ran and the recheck did not
              complete, so the stored fund return of those dates is stale. Any attribution already
              stored for this period is left as it was. Rerun it once those dates recheck; the
              reason per date is in the logs.""",
            INVESTMENT);
  }

  @Test
  void anAttributionThatErroredNamesTheFundPeriodAndReason() {
    notifier.notifyAttributionFailed(
        TUK75,
        LocalDate.of(2026, 6, 1),
        LocalDate.of(2026, 6, 30),
        "DataIntegrityViolationException");

    then(notificationService)
        .should()
        .sendMessage(
            """
            ⚠️ TD ATTRIBUTION FAILED: fund=TUK75, period=2026-06-01 to 2026-06-30
              The attribution errored (DataIntegrityViolationException), so nothing was written for
              this period. Any attribution already stored for it is left as it was. Rerun it once
              the cause is fixed; the stack trace is in the logs.""",
            INVESTMENT);
  }

  @Test
  void anAttributionRefusedForUnresolvedInstrumentRatesNamesEveryFundOnceAndHowToResolveThem() {
    notifier.notifyAttributionRefusedForUnresolvedRates(
        List.of(TUK75, TUK00),
        LocalDate.of(2026, 9, 1),
        LocalDate.of(2026, 9, 30),
        YearMonth.of(2026, 9));

    then(notificationService)
        .should()
        .sendMessage(
            """
            ⚠️ TD ATTRIBUTION NOT COMPUTED: funds=TUK75, TUK00, period=2026-09-01 to 2026-09-30
              The instrument rates of 2026-09 are not resolved yet, so nothing was written for
              this period. Any attribution already stored for it is left as it was. Resolve them
              with INSERT INTO investment_job_trigger (job_name) VALUES ('InstrumentFeeRateJob'),
              then rerun the attribution.""",
            INVESTMENT);
  }

  @Test
  void swallowsExceptionWhenAttributionRefusedNotificationFails() {
    willThrow(new RuntimeException("Slack down"))
        .given(notificationService)
        .sendMessage(any(String.class), eq(INVESTMENT));

    assertThatCode(
            () ->
                notifier.notifyAttributionRefusedForUnresolvedRates(
                    List.of(TUK75),
                    LocalDate.of(2026, 9, 1),
                    LocalDate.of(2026, 9, 30),
                    YearMonth.of(2026, 9)))
        .doesNotThrowAnyException();
  }

  @Test
  void swallowsExceptionWhenAttributionFailedNotificationFails() {
    willThrow(new RuntimeException("Slack down"))
        .given(notificationService)
        .sendMessage(any(String.class), eq(INVESTMENT));

    assertThatCode(
            () ->
                notifier.notifyAttributionFailed(
                    TUK75, LocalDate.of(2026, 6, 1), LocalDate.of(2026, 6, 30), "boom"))
        .doesNotThrowAnyException();
  }

  @Test
  void swallowsExceptionWhenAttributionNotWrittenNotificationFails() {
    willThrow(new RuntimeException("Slack down"))
        .given(notificationService)
        .sendMessage(any(String.class), eq(INVESTMENT));

    assertThatCode(
            () ->
                notifier.notifyAttributionNotWritten(
                    TUK75,
                    LocalDate.of(2026, 4, 1),
                    LocalDate.of(2026, 4, 30),
                    List.of(LocalDate.of(2026, 4, 10))))
        .doesNotThrowAnyException();
  }

  @Test
  void swallowsExceptionWhenGapFillSummaryFails() {
    willThrow(new RuntimeException("Slack down"))
        .given(notificationService)
        .sendMessage(any(String.class), eq(INVESTMENT));

    assertThatCode(() -> notifier.notifyGapFillSummary(gapFill(result(false, 0, ZERO))))
        .doesNotThrowAnyException();
  }

  private static GapFillRun gapFill(TrackingDifferenceResult... results) {
    return new GapFillRun(List.of(results), List.of(), Map.of());
  }

  private TrackingDifferenceResult result(
      boolean breach, int consecutiveBreachDays, BigDecimal consecutiveNetTd) {
    return TrackingDifferenceResult.builder()
        .fund(TUK75)
        .checkDate(LocalDate.of(2026, 4, 3))
        .checkType(MODEL_PORTFOLIO)
        .trackingDifference(breach ? new BigDecimal("0.0015") : new BigDecimal("0.0005"))
        .fundReturn(new BigDecimal("0.0100"))
        .benchmarkReturn(new BigDecimal("0.0085"))
        .breach(breach)
        .consecutiveBreachDays(consecutiveBreachDays)
        .consecutiveNetTd(consecutiveNetTd)
        .securityAttributions(List.of())
        .cashDrag(BigDecimal.ZERO)
        .feeDrag(BigDecimal.ZERO)
        .residual(BigDecimal.ZERO)
        .build();
  }
}
