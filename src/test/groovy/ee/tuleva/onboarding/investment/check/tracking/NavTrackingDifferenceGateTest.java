package ee.tuleva.onboarding.investment.check.tracking;

import static ee.tuleva.onboarding.tulevafund.TulevaFund.TUK75;
import static java.math.BigDecimal.ZERO;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.then;
import static org.mockito.Mockito.never;

import ee.tuleva.onboarding.investment.TrackingCheckType;
import ee.tuleva.onboarding.investment.check.tracking.BenchmarkModelCheck.NoHoldingMeasured;
import ee.tuleva.onboarding.investment.check.tracking.FundCheck.Checked;
import ee.tuleva.onboarding.pipeline.PipelineTracker;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class NavTrackingDifferenceGateTest {

  @Mock private TrackingDifferenceService trackingDifferenceService;
  @Mock private TrackingDifferenceNotifier trackingDifferenceNotifier;
  @Mock private PipelineTracker pipelineTracker;

  @InjectMocks private NavTrackingDifferenceGate gate;

  private static final LocalDate NAV_DATE = LocalDate.of(2026, 3, 14);

  @Test
  void passes_whenNoBreaches() {
    var result =
        TrackingDifferenceResult.builder()
            .fund(TUK75)
            .checkDate(NAV_DATE)
            .checkType(TrackingCheckType.MODEL_PORTFOLIO)
            .trackingDifference(new BigDecimal("0.001"))
            .fundReturn(new BigDecimal("0.01"))
            .benchmarkReturn(new BigDecimal("0.009"))
            .breach(false)
            .consecutiveBreachDays(0)
            .consecutiveNetTd(ZERO)
            .securityAttributions(List.of())
            .cashDrag(ZERO)
            .feeDrag(ZERO)
            .residual(ZERO)
            .build();

    given(trackingDifferenceService.checkFund(TUK75, NAV_DATE)).willReturn(checked(result));

    assertThat(gate.check(TUK75, NAV_DATE)).isEmpty();

    then(trackingDifferenceNotifier).should().notify(List.of(result), List.of());
  }

  @Test
  void passes_whenACleanDayIsDueTheNotificationForTheStreakItEnded() {
    var result =
        TrackingDifferenceResult.builder()
            .fund(TUK75)
            .checkDate(NAV_DATE)
            .checkType(TrackingCheckType.MODEL_PORTFOLIO)
            .trackingDifference(new BigDecimal("0.0002"))
            .fundReturn(new BigDecimal("0.01"))
            .benchmarkReturn(new BigDecimal("0.0098"))
            .breach(false)
            .consecutiveBreachDays(0)
            .consecutiveNetTd(ZERO)
            .securityAttributions(List.of())
            .cashDrag(ZERO)
            .feeDrag(ZERO)
            .residual(ZERO)
            .streakBefore(
                new ConsecutiveBreachTracker.ConsecutiveBreachInfo(
                    3,
                    new BigDecimal("0.006"),
                    new BigDecimal("0.006"),
                    ZERO,
                    java.util.Map.of(),
                    ZERO,
                    ZERO,
                    ZERO,
                    true,
                    false,
                    false,
                    0,
                    0))
            .build();

    given(trackingDifferenceService.checkFund(TUK75, NAV_DATE)).willReturn(checked(result));

    assertThat(gate.check(TUK75, NAV_DATE)).isEmpty();

    then(trackingDifferenceNotifier).should().notify(List.of(result), List.of());
  }

  @Test
  void fails_whenNavResidualBreachDetected() {
    var result =
        TrackingDifferenceResult.builder()
            .fund(TUK75)
            .checkDate(NAV_DATE)
            .checkType(TrackingCheckType.MODEL_PORTFOLIO)
            .trackingDifference(new BigDecimal("0.015"))
            .fundReturn(new BigDecimal("0.02"))
            .benchmarkReturn(new BigDecimal("0.005"))
            .breach(true)
            .bodImpliedFundReturn(new BigDecimal("0.005"))
            .navResidual(new BigDecimal("0.015"))
            .navResidualBreach(true)
            .consecutiveBreachDays(1)
            .consecutiveNetTd(new BigDecimal("0.015"))
            .securityAttributions(List.of())
            .cashDrag(ZERO)
            .feeDrag(ZERO)
            .residual(ZERO)
            .build();

    given(trackingDifferenceService.checkFund(TUK75, NAV_DATE)).willReturn(checked(result));

    var failure = gate.check(TUK75, NAV_DATE);
    assertThat(failure).isPresent();
    assertThat(failure.get()).contains("TD breach").contains("TUK75").contains("navResidual");

    then(trackingDifferenceNotifier).should().notify(List.of(result), List.of());
  }

  @Test
  void holds_whenAHoldingLeftTheNavReportWithoutAListedSaleOfAllItsUnits() {
    var result =
        breachResult(TrackingCheckType.MODEL_PORTFOLIO).toBuilder()
            .unmatchedExit(new UnmatchedExit("IE00B4L5Y983", new BigDecimal("5000.000"), null))
            .build();
    given(trackingDifferenceService.checkFund(TUK75, NAV_DATE)).willReturn(checked(result));

    var hold = gate.check(TUK75, NAV_DATE);

    assertThat(hold).isPresent();
    assertThat(hold.get())
        .contains("fund=TUK75")
        .contains("isin=IE00B4L5Y983, openingUnits=5000, listedSaleUnits=none");
  }

  @Test
  void passes_whenOnlyABenchmarkResultNamesAHoldingThatLeftTheNavReport() {
    var result =
        breachResult(TrackingCheckType.BENCHMARK).toBuilder()
            .unmatchedExit(new UnmatchedExit("IE00B4L5Y983", new BigDecimal("5000"), null))
            .build();
    given(trackingDifferenceService.checkFund(TUK75, NAV_DATE)).willReturn(checked(result));

    assertThat(gate.check(TUK75, NAV_DATE)).isEmpty();
  }

  @Test
  void passes_whenModelTdBreachButNavResidualWithinLimits() {
    // Trade / model-switch day: fund-vs-model TD breaches, but the NAV matches the begin-of-day
    // holdings the fund actually held intraday, so navResidual is ~0 and the NAV report is not
    // blocked.
    var result =
        TrackingDifferenceResult.builder()
            .fund(TUK75)
            .checkDate(NAV_DATE)
            .checkType(TrackingCheckType.MODEL_PORTFOLIO)
            .trackingDifference(new BigDecimal("-0.0021"))
            .fundReturn(new BigDecimal("0.0023"))
            .benchmarkReturn(new BigDecimal("0.0044"))
            .breach(true)
            .bodImpliedFundReturn(new BigDecimal("0.0023"))
            .navResidual(new BigDecimal("0.00001"))
            .navResidualBreach(false)
            .consecutiveBreachDays(1)
            .consecutiveNetTd(new BigDecimal("-0.0021"))
            .securityAttributions(List.of())
            .cashDrag(ZERO)
            .feeDrag(ZERO)
            .residual(ZERO)
            .build();

    given(trackingDifferenceService.checkFund(TUK75, NAV_DATE)).willReturn(checked(result));

    assertThat(gate.check(TUK75, NAV_DATE)).isEmpty();

    then(trackingDifferenceNotifier).should().notify(List.of(result), List.of());
  }

  @Test
  void passes_whenOnlyBenchmarkBreach() {
    var result = breachResult(TrackingCheckType.BENCHMARK);

    given(trackingDifferenceService.checkFund(TUK75, NAV_DATE)).willReturn(checked(result));

    assertThat(gate.check(TUK75, NAV_DATE)).isEmpty();

    then(trackingDifferenceNotifier).should().notify(List.of(result), List.of());
  }

  @Test
  void passes_whenOnlyBenchmarkModelBreach() {
    var result = breachResult(TrackingCheckType.BENCHMARK_MODEL);

    given(trackingDifferenceService.checkFund(TUK75, NAV_DATE)).willReturn(checked(result));

    assertThat(gate.check(TUK75, NAV_DATE)).isEmpty();

    then(trackingDifferenceNotifier).should().notify(List.of(result), List.of());
  }

  @Test
  void passes_andNamesTheHoldingsTheModelCheckMeasuredNoneOfForWantOfABenchmarkPrice() {
    var result = breachResult(TrackingCheckType.MODEL_PORTFOLIO);
    var noHoldingMeasured = new NoHoldingMeasured(TUK75, NAV_DATE, List.of("IE00B4L5Y983"));
    given(trackingDifferenceService.checkFund(TUK75, NAV_DATE))
        .willReturn(new Checked(List.of(result), List.of(noHoldingMeasured)));

    assertThat(gate.check(TUK75, NAV_DATE)).isEmpty();

    then(trackingDifferenceNotifier).should().notify(List.of(result), List.of(noHoldingMeasured));
  }

  private static Checked checked(TrackingDifferenceResult result) {
    return new Checked(List.of(result), List.of());
  }

  private static TrackingDifferenceResult breachResult(TrackingCheckType checkType) {
    return TrackingDifferenceResult.builder()
        .fund(TUK75)
        .checkDate(NAV_DATE)
        .checkType(checkType)
        .trackingDifference(new BigDecimal("0.015"))
        .fundReturn(new BigDecimal("0.02"))
        .benchmarkReturn(new BigDecimal("0.005"))
        .breach(true)
        .consecutiveBreachDays(1)
        .consecutiveNetTd(new BigDecimal("0.015"))
        .securityAttributions(List.of())
        .cashDrag(ZERO)
        .feeDrag(ZERO)
        .residual(ZERO)
        .build();
  }

  @Test
  void passes_butAlertsCheckCouldNotRun_whenNoResults() {
    given(trackingDifferenceService.checkFund(TUK75, NAV_DATE))
        .willReturn(new Checked(List.of(), List.of()));

    assertThat(gate.check(TUK75, NAV_DATE)).isEmpty();

    then(trackingDifferenceNotifier).should().notifyCheckCouldNotRun(TUK75, NAV_DATE);
    then(trackingDifferenceNotifier).should(never()).notify(anyList());
    then(trackingDifferenceNotifier).should(never()).notify(anyList(), anyList());
  }

  @Test
  void passes_andAlertsCheckCouldNotRun_whenIncompletePriceDataWithNoResults() {
    given(trackingDifferenceService.checkFund(TUK75, NAV_DATE))
        .willThrow(
            new TrackingDifferenceService.IncompletePriceDataException(
                "missing prices", List.of()));

    assertThat(gate.check(TUK75, NAV_DATE)).isEmpty();

    then(trackingDifferenceNotifier).should().notifyCheckCouldNotRun(TUK75, NAV_DATE);
  }

  @Test
  void passes_andNotifiesPartialResults_whenIncompletePriceDataWithResults() {
    var partial =
        List.of(
            TrackingDifferenceResult.builder()
                .fund(TUK75)
                .checkDate(NAV_DATE)
                .checkType(TrackingCheckType.MODEL_PORTFOLIO)
                .trackingDifference(new BigDecimal("0.001"))
                .fundReturn(new BigDecimal("0.01"))
                .benchmarkReturn(new BigDecimal("0.009"))
                .breach(false)
                .consecutiveBreachDays(0)
                .consecutiveNetTd(ZERO)
                .securityAttributions(List.of())
                .cashDrag(ZERO)
                .feeDrag(ZERO)
                .residual(ZERO)
                .build());
    given(trackingDifferenceService.checkFund(TUK75, NAV_DATE))
        .willThrow(
            new TrackingDifferenceService.IncompletePriceDataException("missing prices", partial));

    assertThat(gate.check(TUK75, NAV_DATE)).isEmpty();

    then(trackingDifferenceNotifier).should().notify(partial);
  }

  @Test
  void passes_andAlertsCheckFailed_whenUnexpectedException() {
    given(trackingDifferenceService.checkFund(TUK75, NAV_DATE))
        .willThrow(new RuntimeException("unexpected"));

    assertThat(gate.check(TUK75, NAV_DATE)).isEmpty();

    then(trackingDifferenceNotifier).should().notifyCheckFailed(TUK75, NAV_DATE, "unexpected");
    then(trackingDifferenceNotifier).should(never()).notifyCheckCouldNotRun(TUK75, NAV_DATE);
  }

  @Test
  void passes_andAlertsTheExceptionType_whenUnexpectedExceptionHasNoMessage() {
    given(trackingDifferenceService.checkFund(TUK75, NAV_DATE))
        .willThrow(new IllegalStateException());

    assertThat(gate.check(TUK75, NAV_DATE)).isEmpty();

    then(trackingDifferenceNotifier)
        .should()
        .notifyCheckFailed(TUK75, NAV_DATE, "IllegalStateException");
  }
}
