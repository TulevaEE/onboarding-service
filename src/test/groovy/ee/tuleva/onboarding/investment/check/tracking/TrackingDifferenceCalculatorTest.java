package ee.tuleva.onboarding.investment.check.tracking;

import static ee.tuleva.onboarding.investment.TrackingCheckType.BENCHMARK;
import static ee.tuleva.onboarding.investment.TrackingCheckType.BENCHMARK_MODEL;
import static ee.tuleva.onboarding.investment.TrackingCheckType.MODEL_PORTFOLIO;
import static ee.tuleva.onboarding.investment.config.InvestmentParameter.BENCHMARK_MODEL_BREACH_THRESHOLD;
import static ee.tuleva.onboarding.investment.config.InvestmentParameter.ESCALATION_LOOKBACK_DAYS;
import static ee.tuleva.onboarding.investment.config.InvestmentParameter.ESCALATION_NET_TD_THRESHOLD;
import static ee.tuleva.onboarding.investment.config.InvestmentParameter.ESCALATION_THRESHOLD_DAYS;
import static ee.tuleva.onboarding.investment.config.InvestmentParameter.TRACKING_BREACH_THRESHOLD;
import static ee.tuleva.onboarding.investment.config.InvestmentParameter.TRACKING_MAX_DAILY_RETURN;
import static ee.tuleva.onboarding.tulevafund.TulevaFund.TUK75;
import static java.math.BigDecimal.ONE;
import static java.math.BigDecimal.ZERO;
import static java.util.stream.Collectors.toMap;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.BDDMockito.given;

import ee.tuleva.onboarding.investment.check.tracking.TrackingDifferenceCalculator.PriceSnapshot;
import ee.tuleva.onboarding.investment.check.tracking.TrackingDifferenceCalculator.SecurityData;
import ee.tuleva.onboarding.investment.check.tracking.TrackingDifferenceCalculator.TrackingInput;
import ee.tuleva.onboarding.investment.config.InvestmentParameterRepository;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.assertj.core.api.recursive.comparison.RecursiveComparisonConfiguration;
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
class TrackingDifferenceCalculatorTest {

  private static final LocalDate CHECK_DATE = LocalDate.of(2026, 4, 3);
  private static final BigDecimal BREACH_THRESHOLD = new BigDecimal("0.005");
  private static final BigDecimal BENCHMARK_MODEL_OWN_BREACH_THRESHOLD = new BigDecimal("0.0015");
  private static final BigDecimal MAX_DAILY_RETURN = new BigDecimal("0.5");
  private static final RecursiveComparisonConfiguration BIG_DECIMALS_BY_VALUE =
      RecursiveComparisonConfiguration.builder()
          .withComparatorForType(BigDecimal::compareTo, BigDecimal.class)
          .build();

  @Mock private InvestmentParameterRepository parameterRepository;

  @InjectMocks private TrackingDifferenceCalculator calculator;

  @BeforeEach
  void setUp() {
    given(parameterRepository.findLatestValue(TRACKING_BREACH_THRESHOLD, CHECK_DATE))
        .willReturn(BREACH_THRESHOLD);
    given(parameterRepository.findLatestValue(TRACKING_MAX_DAILY_RETURN, CHECK_DATE))
        .willReturn(MAX_DAILY_RETURN);
  }

  @Test
  void benchmarkModelReadsItsOwnBreachThresholdOnceOneIsInEffect() {
    given(
            parameterRepository.findLatestValueIfPresent(
                BENCHMARK_MODEL_BREACH_THRESHOLD, CHECK_DATE))
        .willReturn(Optional.of(BENCHMARK_MODEL_OWN_BREACH_THRESHOLD));

    assertThat(calculator.breachThreshold(BENCHMARK_MODEL, CHECK_DATE))
        .isEqualByComparingTo(BENCHMARK_MODEL_OWN_BREACH_THRESHOLD);
  }

  @Test
  void benchmarkModelReadsTheTrackingBreachThresholdOnDatesBeforeItHadItsOwn() {
    given(
            parameterRepository.findLatestValueIfPresent(
                BENCHMARK_MODEL_BREACH_THRESHOLD, CHECK_DATE))
        .willReturn(Optional.empty());

    assertThat(calculator.breachThreshold(BENCHMARK_MODEL, CHECK_DATE))
        .isEqualByComparingTo(BREACH_THRESHOLD);
  }

  @Test
  void modelPortfolioAndBenchmarkReadTheTrackingBreachThresholdEvenWhenBenchmarkModelHasItsOwn() {
    given(
            parameterRepository.findLatestValueIfPresent(
                BENCHMARK_MODEL_BREACH_THRESHOLD, CHECK_DATE))
        .willReturn(Optional.of(BENCHMARK_MODEL_OWN_BREACH_THRESHOLD));

    assertThat(calculator.breachThreshold(MODEL_PORTFOLIO, CHECK_DATE))
        .isEqualByComparingTo(BREACH_THRESHOLD);
    assertThat(calculator.breachThreshold(BENCHMARK, CHECK_DATE))
        .isEqualByComparingTo(BREACH_THRESHOLD);
  }

  @Test
  void calculatesFundDailyReturn() {
    var input = inputWithNav(new BigDecimal("10.50"), new BigDecimal("10.00"));

    var result = calculator.calculate(input);

    assertThat(result).isPresent();
    assertThat(result.get().fundReturn()).isEqualByComparingTo(new BigDecimal("0.05"));
  }

  @Test
  void calculatesModelPortfolioReturn() {
    var securities =
        List.of(
            security("IE00A", new BigDecimal("0.60"), new BigDecimal("0.60"), "102", "100"),
            security("IE00B", new BigDecimal("0.40"), new BigDecimal("0.40"), "99", "100"));

    var input = inputWithSecurities(securities);

    var result = calculator.calculate(input);

    assertThat(result).isPresent();
    assertThat(result.get().benchmarkReturn()).isEqualByComparingTo(new BigDecimal("0.008"));
  }

  @Test
  void calculatesTrackingDifference() {
    var securities =
        List.of(
            security("IE00A", new BigDecimal("0.60"), new BigDecimal("0.60"), "102", "100"),
            security("IE00B", new BigDecimal("0.40"), new BigDecimal("0.40"), "99", "100"));

    var input =
        TrackingInput.builder()
            .fund(TUK75)
            .checkDate(CHECK_DATE)
            .checkType(MODEL_PORTFOLIO)
            .todayNav(new BigDecimal("10.10"))
            .yesterdayNav(new BigDecimal("10.00"))
            .securities(securities)
            .cashWeight(BigDecimal.ZERO)
            .accruedFeeFraction(BigDecimal.ZERO)
            .build();

    var result = calculator.calculate(input);

    assertThat(result).isPresent();
    assertThat(result.get().trackingDifference()).isEqualByComparingTo(new BigDecimal("0.002"));
  }

  @Test
  void determinesBreachWhenAboveThreshold() {
    var securities =
        List.of(security("IE00A", new BigDecimal("1.00"), new BigDecimal("1.00"), "102", "100"));

    var input =
        TrackingInput.builder()
            .fund(TUK75)
            .checkDate(CHECK_DATE)
            .checkType(MODEL_PORTFOLIO)
            .todayNav(new BigDecimal("10.30"))
            .yesterdayNav(new BigDecimal("10.00"))
            .securities(securities)
            .cashWeight(BigDecimal.ZERO)
            .accruedFeeFraction(BigDecimal.ZERO)
            .build();

    var result = calculator.calculate(input);

    assertThat(result).isPresent();
    // fund return = 0.03, model return = 0.02, TD = 0.01 > 0.005 threshold
    assertThat(result.get().breach()).isTrue();
  }

  @Test
  void noBreach() {
    var securities =
        List.of(security("IE00A", new BigDecimal("1.00"), new BigDecimal("1.00"), "101", "100"));

    var input =
        TrackingInput.builder()
            .fund(TUK75)
            .checkDate(CHECK_DATE)
            .checkType(MODEL_PORTFOLIO)
            .todayNav(new BigDecimal("10.10"))
            .yesterdayNav(new BigDecimal("10.00"))
            .securities(securities)
            .cashWeight(BigDecimal.ZERO)
            .accruedFeeFraction(BigDecimal.ZERO)
            .build();

    var result = calculator.calculate(input);

    assertThat(result).isPresent();
    assertThat(result.get().breach()).isFalse();
  }

  @Test
  void calculatesSecurityAttribution() {
    var securities =
        List.of(
            security("IE00A", new BigDecimal("0.60"), new BigDecimal("0.55"), "102", "100"),
            security("IE00B", new BigDecimal("0.40"), new BigDecimal("0.45"), "99", "100"));

    var input = inputWithSecurities(securities);

    var result = calculator.calculate(input);

    assertThat(result).isPresent();
    var attributions = result.get().securityAttributions();
    assertThat(attributions).hasSize(2);

    var attrA =
        attributions.stream().filter(a -> a.isin().equals("IE00A")).findFirst().orElseThrow();
    assertThat(attrA.weightDifference()).isEqualByComparingTo(new BigDecimal("-0.05"));
    assertThat(attrA.contribution()).isEqualByComparingTo(new BigDecimal("-0.001"));

    var attrB =
        attributions.stream().filter(a -> a.isin().equals("IE00B")).findFirst().orElseThrow();
    assertThat(attrB.weightDifference()).isEqualByComparingTo(new BigDecimal("0.05"));
    assertThat(attrB.contribution()).isEqualByComparingTo(new BigDecimal("-0.0005"));
  }

  @Test
  void weightDeviationIsZeroWhenTheDayStartedAtTheModelWhateverThePricesDidDuringIt() {
    var securities =
        List.of(
            security("IE00A", new BigDecimal("0.50"), new BigDecimal("0.51"), "102", "100"),
            security("IE00B", new BigDecimal("0.50"), new BigDecimal("0.49"), "98", "100"));

    var result =
        calculator
            .calculate(
                flatDayInput(securities)
                    .bodWeights(
                        Map.of("IE00A", new BigDecimal("0.50"), "IE00B", new BigDecimal("0.50")))
                    .build())
            .orElseThrow();

    assertThat(result.securityAttributions())
        .usingRecursiveFieldByFieldElementComparator(BIG_DECIMALS_BY_VALUE)
        .containsExactly(
            new SecurityAttribution(
                "IE00A",
                new BigDecimal("0.50"),
                new BigDecimal("0.50"),
                ZERO,
                new BigDecimal("0.02"),
                null,
                ZERO,
                List.of()),
            new SecurityAttribution(
                "IE00B",
                new BigDecimal("0.50"),
                new BigDecimal("0.50"),
                ZERO,
                new BigDecimal("-0.02"),
                null,
                ZERO,
                List.of()));
    assertThat(result.residual()).isEqualByComparingTo(ZERO);
  }

  @Test
  void anInstrumentBoughtDuringTheDayExplainsTheReturnTheFundDidNotHoldItFor() {
    var securities =
        List.of(
            security("IE00A", new BigDecimal("0.50"), new BigDecimal("0.50"), "100", "100"),
            security("IE00B", new BigDecimal("0.50"), new BigDecimal("0.50"), "102", "100"));

    var result =
        calculator
            .calculate(flatDayInput(securities).bodWeights(Map.of("IE00A", ONE)).build())
            .orElseThrow();

    assertThat(result.trackingDifference()).isEqualByComparingTo(new BigDecimal("-0.01"));
    assertThat(result.securityAttributions())
        .usingRecursiveFieldByFieldElementComparator(BIG_DECIMALS_BY_VALUE)
        .containsExactly(
            new SecurityAttribution(
                "IE00A",
                new BigDecimal("0.50"),
                ONE,
                new BigDecimal("0.50"),
                ZERO,
                null,
                ZERO,
                List.of()),
            new SecurityAttribution(
                "IE00B",
                new BigDecimal("0.50"),
                ZERO,
                new BigDecimal("-0.50"),
                new BigDecimal("0.02"),
                null,
                new BigDecimal("-0.01"),
                List.of()));
    assertThat(result.residual()).isEqualByComparingTo(ZERO);
  }

  @Test
  void leavesTheWeightEffectInTheResidualWhenTheDayHasNoBeginningOfDayPositions() {
    var securities =
        List.of(
            security("IE00A", new BigDecimal("0.50"), new BigDecimal("0.51"), "102", "100"),
            security("IE00B", new BigDecimal("0.50"), new BigDecimal("0.49"), "98", "100"));

    var result =
        calculator.calculate(flatDayInput(securities).bodWeights(null).build()).orElseThrow();

    assertThat(result.securityAttributions()).isEmpty();
    assertThat(result.residual())
        .isEqualByComparingTo(
            result.trackingDifference().subtract(result.cashDrag()).subtract(result.feeDrag()));
  }

  @Test
  void calculatesCashDrag() {
    var securities =
        List.of(security("IE00A", new BigDecimal("1.00"), new BigDecimal("0.95"), "102", "100"));

    var input =
        TrackingInput.builder()
            .fund(TUK75)
            .checkDate(CHECK_DATE)
            .checkType(MODEL_PORTFOLIO)
            .todayNav(new BigDecimal("10.10"))
            .yesterdayNav(new BigDecimal("10.00"))
            .securities(securities)
            .cashWeight(new BigDecimal("0.05"))
            .accruedFeeFraction(BigDecimal.ZERO)
            .build();

    var result = calculator.calculate(input);

    assertThat(result).isPresent();
    assertThat(result.get().cashDrag()).isEqualByComparingTo(new BigDecimal("-0.001"));
  }

  @Test
  void calculatesFeeDrag() {
    var securities =
        List.of(security("IE00A", new BigDecimal("1.00"), new BigDecimal("1.00"), "102", "100"));

    var input =
        TrackingInput.builder()
            .fund(TUK75)
            .checkDate(CHECK_DATE)
            .checkType(MODEL_PORTFOLIO)
            .todayNav(new BigDecimal("10.20"))
            .yesterdayNav(new BigDecimal("10.00"))
            .securities(securities)
            .cashWeight(BigDecimal.ZERO)
            .accruedFeeFraction(new BigDecimal("0.0000548"))
            .build();

    var result = calculator.calculate(input);

    assertThat(result).isPresent();
    assertThat(result.get().feeDrag()).isNegative();
  }

  @Test
  void feeDragIsTheAccruedFractionItselfNotAnAnnualRateSpreadOverADay() {
    var input =
        TrackingInput.builder()
            .fund(TUK75)
            .checkDate(CHECK_DATE)
            .checkType(MODEL_PORTFOLIO)
            .todayNav(new BigDecimal("10.20"))
            .yesterdayNav(new BigDecimal("10.00"))
            .securities(
                List.of(
                    security(
                        "IE00A", new BigDecimal("1.00"), new BigDecimal("1.00"), "102", "100")))
            .cashWeight(BigDecimal.ZERO)
            .accruedFeeFraction(new BigDecimal("0.000027"))
            .build();

    var result = calculator.calculate(input);

    assertThat(result).isPresent();
    assertThat(result.get().feeDrag()).isEqualByComparingTo(new BigDecimal("-0.000027"));
  }

  @Test
  void calculatesResidual() {
    var securities =
        List.of(
            security("IE00A", new BigDecimal("0.60"), new BigDecimal("0.55"), "102", "100"),
            security("IE00B", new BigDecimal("0.40"), new BigDecimal("0.40"), "99", "100"));

    var input =
        TrackingInput.builder()
            .fund(TUK75)
            .checkDate(CHECK_DATE)
            .checkType(MODEL_PORTFOLIO)
            .todayNav(new BigDecimal("10.10"))
            .yesterdayNav(new BigDecimal("10.00"))
            .securities(securities)
            .cashWeight(new BigDecimal("0.05"))
            .accruedFeeFraction(BigDecimal.ZERO)
            .build();

    var result = calculator.calculate(input);

    assertThat(result).isPresent();
    var td = result.get().trackingDifference();
    var attributedSum =
        result.get().securityAttributions().stream()
            .map(SecurityAttribution::contribution)
            .reduce(BigDecimal.ZERO, BigDecimal::add)
            .add(result.get().cashDrag())
            .add(result.get().feeDrag());
    assertThat(result.get().residual()).isEqualByComparingTo(td.subtract(attributedSum));
  }

  @Test
  void navResidualIsZeroWhenFundNavMatchesBeginningOfDayHoldings() {
    var input =
        TrackingInput.builder()
            .fund(TUK75)
            .checkDate(CHECK_DATE)
            .checkType(MODEL_PORTFOLIO)
            .todayNav(new BigDecimal("10.20"))
            .yesterdayNav(new BigDecimal("10.00"))
            .securities(
                List.of(
                    security(
                        "IE00A", new BigDecimal("1.00"), new BigDecimal("1.00"), "102", "100")))
            .cashWeight(BigDecimal.ZERO)
            .accruedFeeFraction(BigDecimal.ZERO)
            .bodHoldings(List.of(bodHolding("IE00A", new BigDecimal("1.00"), "102", "100")))
            .bodSecuritiesFraction(new BigDecimal("1.00"))
            .build();

    var result = calculator.calculate(input);

    assertThat(result).isPresent();
    // fund return 0.02 == implied (1.0 sleeve fraction * 1.0 weight * 0.02 return)
    assertThat(result.get().bodImpliedFundReturn()).isEqualByComparingTo(new BigDecimal("0.02"));
    assertThat(result.get().navResidual()).isEqualByComparingTo(BigDecimal.ZERO);
    assertThat(result.get().navResidualBreach()).isFalse();
  }

  @Test
  void navResidualReDilutesBySecuritiesFractionAndAppliesFeeDrag() {
    // 95% securities sleeve (5% cash) and a management fee. bodImpliedFundReturn must re-dilute the
    // sleeve return by the securities fraction and subtract the fee drag.
    var input =
        TrackingInput.builder()
            .fund(TUK75)
            .checkDate(CHECK_DATE)
            .checkType(MODEL_PORTFOLIO)
            .todayNav(new BigDecimal("10.189"))
            .yesterdayNav(new BigDecimal("10.00"))
            .securities(
                List.of(
                    security(
                        "IE00A", new BigDecimal("1.00"), new BigDecimal("1.00"), "102", "100")))
            .cashWeight(new BigDecimal("0.05"))
            .accruedFeeFraction(new BigDecimal("0.0001"))
            .bodHoldings(List.of(bodHolding("IE00A", new BigDecimal("1.00"), "102", "100")))
            .bodSecuritiesFraction(new BigDecimal("0.95"))
            .build();

    var result = calculator.calculate(input);

    assertThat(result).isPresent();
    // 0.95 * (1.0 * 0.02) + (-0.0365/365) = 0.019 - 0.0001 = 0.0189
    assertThat(result.get().bodImpliedFundReturn()).isEqualByComparingTo(new BigDecimal("0.0189"));
    // fund return = 10.189/10.00 - 1 = 0.0189 -> navResidual 0
    assertThat(result.get().navResidual()).isEqualByComparingTo(BigDecimal.ZERO);
    assertThat(result.get().navResidualBreach()).isFalse();
  }

  @Test
  void navResidualBreachesWhenFundNavDivergesFromHeldHoldings() {
    var input =
        TrackingInput.builder()
            .fund(TUK75)
            .checkDate(CHECK_DATE)
            .checkType(MODEL_PORTFOLIO)
            .todayNav(new BigDecimal("10.30"))
            .yesterdayNav(new BigDecimal("10.00"))
            .securities(
                List.of(
                    security(
                        "IE00A", new BigDecimal("1.00"), new BigDecimal("1.00"), "102", "100")))
            .cashWeight(BigDecimal.ZERO)
            .accruedFeeFraction(BigDecimal.ZERO)
            .bodHoldings(List.of(bodHolding("IE00A", new BigDecimal("1.00"), "102", "100")))
            .bodSecuritiesFraction(new BigDecimal("1.00"))
            .build();

    var result = calculator.calculate(input);

    assertThat(result).isPresent();
    // fund return 0.03 vs implied 0.02 -> navResidual 0.01 > 0.005 threshold
    assertThat(result.get().navResidual()).isEqualByComparingTo(new BigDecimal("0.01"));
    assertThat(result.get().navResidualBreach()).isTrue();
  }

  @Test
  void navResidualUsesRawReturnSoLargeMovesAboveCapStillReconcile() {
    // A held instrument legitimately moves +60% (above the 50% maxDailyReturn cap). The NAV used
    // this price, so the residual must reconcile against the raw return (no cap) -> navResidual 0.
    // With a cap the implied return would be zeroed, manufacturing a spurious full-size breach.
    var input =
        TrackingInput.builder()
            .fund(TUK75)
            .checkDate(CHECK_DATE)
            .checkType(MODEL_PORTFOLIO)
            .todayNav(new BigDecimal("16.00"))
            .yesterdayNav(new BigDecimal("10.00"))
            .securities(
                List.of(
                    security(
                        "IE00A", new BigDecimal("1.00"), new BigDecimal("1.00"), "160", "100")))
            .cashWeight(BigDecimal.ZERO)
            .accruedFeeFraction(BigDecimal.ZERO)
            .bodHoldings(List.of(bodHolding("IE00A", new BigDecimal("1.00"), "160", "100")))
            .bodSecuritiesFraction(new BigDecimal("1.00"))
            .build();

    var result = calculator.calculate(input);

    assertThat(result).isPresent();
    // raw implied = 1.0 * 0.60 = 0.60; fund return = 16/10 - 1 = 0.60 -> navResidual 0
    assertThat(result.get().bodImpliedFundReturn()).isEqualByComparingTo(new BigDecimal("0.60"));
    assertThat(result.get().navResidual()).isEqualByComparingTo(BigDecimal.ZERO);
    assertThat(result.get().navResidualBreach()).isFalse();
  }

  @Test
  void modelTdBreachesButNavResidualDoesNotOnTradeDay() {
    // Model already swapped to the freshly bought instrument (+0.81%); the fund still held its
    // begin-of-day portfolio (+0.23%) intraday. Fund-vs-model TD breaches, navResidual ~0.
    var input =
        TrackingInput.builder()
            .fund(TUK75)
            .checkDate(CHECK_DATE)
            .checkType(MODEL_PORTFOLIO)
            .todayNav(new BigDecimal("10.023"))
            .yesterdayNav(new BigDecimal("10.00"))
            .securities(
                List.of(
                    security(
                        "IE000NEW",
                        new BigDecimal("1.00"),
                        new BigDecimal("1.00"),
                        "100.81",
                        "100")))
            .cashWeight(BigDecimal.ZERO)
            .accruedFeeFraction(BigDecimal.ZERO)
            .bodHoldings(List.of(bodHolding("IE00OLD", new BigDecimal("1.00"), "100.23", "100")))
            .bodSecuritiesFraction(new BigDecimal("1.00"))
            .build();

    var result = calculator.calculate(input);

    assertThat(result).isPresent();
    assertThat(result.get().breach()).isTrue();
    assertThat(result.get().navResidualBreach()).isFalse();
    assertThat(result.get().navResidual()).isEqualByComparingTo(BigDecimal.ZERO);
  }

  @Test
  void navResidualNotComputedWhenBeginningOfDayHoldingsAbsent() {
    var input = inputWithNav(new BigDecimal("10.30"), new BigDecimal("10.00"));

    var result = calculator.calculate(input);

    assertThat(result).isPresent();
    assertThat(result.get().navResidualBreach()).isFalse();
    assertThat(result.get().navResidual()).isNull();
    assertThat(result.get().bodImpliedFundReturn()).isNull();
  }

  @Test
  void navResidualNotComputedWhenBodHoldingsNullDespiteSecuritiesFraction() {
    var input =
        TrackingInput.builder()
            .fund(TUK75)
            .checkDate(CHECK_DATE)
            .checkType(MODEL_PORTFOLIO)
            .todayNav(new BigDecimal("10.30"))
            .yesterdayNav(new BigDecimal("10.00"))
            .securities(
                List.of(
                    security(
                        "IE00A", new BigDecimal("1.00"), new BigDecimal("1.00"), "102", "100")))
            .cashWeight(BigDecimal.ZERO)
            .accruedFeeFraction(BigDecimal.ZERO)
            .bodHoldings(null)
            .bodSecuritiesFraction(new BigDecimal("1.00"))
            .build();

    var result = calculator.calculate(input);

    assertThat(result).isPresent();
    assertThat(result.get().bodImpliedFundReturn()).isNull();
    assertThat(result.get().navResidual()).isNull();
    assertThat(result.get().navResidualBreach()).isFalse();
  }

  @Test
  void carriesTheHoldingsThatLeftTheNavReportWithoutAListedSaleIntoTheResult() {
    var exit = new UnmatchedExit("IE00B", new BigDecimal("5000"), null);
    var input =
        TrackingInput.builder()
            .fund(TUK75)
            .checkDate(CHECK_DATE)
            .checkType(MODEL_PORTFOLIO)
            .todayNav(new BigDecimal("10.30"))
            .yesterdayNav(new BigDecimal("10.00"))
            .securities(
                List.of(
                    security(
                        "IE00A", new BigDecimal("1.00"), new BigDecimal("1.00"), "102", "100")))
            .cashWeight(BigDecimal.ZERO)
            .accruedFeeFraction(BigDecimal.ZERO)
            .unmatchedExit(exit)
            .build();

    var result = calculator.calculate(input);

    assertThat(result).isPresent();
    assertThat(result.get().unmatchedExits()).containsExactly(exit);
    assertThat(result.get().navResidual()).isNull();
  }

  @Test
  void navResidualNotComputedWhenBodHoldingsEmpty() {
    var input =
        TrackingInput.builder()
            .fund(TUK75)
            .checkDate(CHECK_DATE)
            .checkType(MODEL_PORTFOLIO)
            .todayNav(new BigDecimal("10.30"))
            .yesterdayNav(new BigDecimal("10.00"))
            .securities(
                List.of(
                    security(
                        "IE00A", new BigDecimal("1.00"), new BigDecimal("1.00"), "102", "100")))
            .cashWeight(BigDecimal.ZERO)
            .accruedFeeFraction(BigDecimal.ZERO)
            .bodHoldings(List.of())
            .bodSecuritiesFraction(new BigDecimal("1.00"))
            .build();

    var result = calculator.calculate(input);

    assertThat(result).isPresent();
    assertThat(result.get().bodImpliedFundReturn()).isNull();
    assertThat(result.get().navResidual()).isNull();
    assertThat(result.get().navResidualBreach()).isFalse();
  }

  @Test
  void navResidualSkipsBeginningOfDayHoldingsWithMissingOrZeroPrices() {
    // A held instrument with a missing today price, and one with a zero anchor price, cannot be
    // priced into the implied return — both are skipped, only the priceable holding contributes.
    var input =
        TrackingInput.builder()
            .fund(TUK75)
            .checkDate(CHECK_DATE)
            .checkType(MODEL_PORTFOLIO)
            .todayNav(new BigDecimal("10.20"))
            .yesterdayNav(new BigDecimal("10.00"))
            .securities(
                List.of(
                    security(
                        "IE00A", new BigDecimal("1.00"), new BigDecimal("1.00"), "102", "100")))
            .cashWeight(BigDecimal.ZERO)
            .accruedFeeFraction(BigDecimal.ZERO)
            .bodHoldings(
                List.of(
                    bodHolding("IE00A", new BigDecimal("1.00"), "102", "100"),
                    new TrackingDifferenceCalculator.BodHolding(
                        "IE00B",
                        new BigDecimal("0.50"),
                        new PriceSnapshot(null, null),
                        new PriceSnapshot(new BigDecimal("100"), null)),
                    new TrackingDifferenceCalculator.BodHolding(
                        "IE00C",
                        new BigDecimal("0.50"),
                        new PriceSnapshot(new BigDecimal("100"), null),
                        new PriceSnapshot(BigDecimal.ZERO, null)),
                    new TrackingDifferenceCalculator.BodHolding(
                        "IE00D",
                        new BigDecimal("0.50"),
                        new PriceSnapshot(new BigDecimal("100"), null),
                        new PriceSnapshot(null, null))))
            .bodSecuritiesFraction(new BigDecimal("1.00"))
            .build();

    var result = calculator.calculate(input);

    assertThat(result).isPresent();
    // Only IE00A is priceable: 1.0 sleeve fraction * 1.0 weight * 0.02 return = 0.02 == fund
    // return.
    assertThat(result.get().bodImpliedFundReturn()).isEqualByComparingTo(new BigDecimal("0.02"));
    assertThat(result.get().navResidual()).isEqualByComparingTo(BigDecimal.ZERO);
    assertThat(result.get().navResidualBreach()).isFalse();
  }

  @Test
  void returnsEmptyWhenYesterdayNavIsZero() {
    var input = inputWithNav(new BigDecimal("10.50"), BigDecimal.ZERO);

    var result = calculator.calculate(input);

    assertThat(result).isEmpty();
  }

  @Test
  void usesRawSecurityReturnForModelTdEvenAboveMaxDailyCap() {
    // The fund NAV was valued with this price, so the model TD must reconcile against the raw
    // return. No cap is applied (price-value sanity lives upstream in FundValueIntegrityChecker);
    // the persisted benchmarkReturn/securityReturn feed the periodic attribution's compounding.
    var securities =
        List.of(security("IE00A", new BigDecimal("1.00"), new BigDecimal("1.00"), "200", "100"));

    var input = inputWithSecurities(securities);

    var result = calculator.calculate(input);

    assertThat(result).isPresent();
    // 100% raw return, model weight 1.0 -> benchmarkReturn 1.0 (not clamped to 0)
    assertThat(result.get().benchmarkReturn()).isEqualByComparingTo(BigDecimal.ONE);
    assertThat(result.get().securityAttributions().getFirst().securityReturn())
        .isEqualByComparingTo(BigDecimal.ONE);
  }

  @Test
  void skipsMissingSecurityPrices() {
    var securities =
        List.of(
            security("IE00A", new BigDecimal("0.60"), new BigDecimal("0.60"), "102", "100"),
            new SecurityData(
                "IE00B",
                new BigDecimal("0.40"),
                new BigDecimal("0.40"),
                new PriceSnapshot(null, null),
                new PriceSnapshot(new BigDecimal("100"), null)));

    var input = inputWithSecurities(securities);

    var result = calculator.calculate(input);

    assertThat(result).isPresent();
    assertThat(result.get().securityAttributions()).hasSize(1);
    assertThat(result.get().benchmarkReturn()).isEqualByComparingTo(new BigDecimal("0.012"));
  }

  @Test
  void throwsWhenBreachThresholdParameterMissing() {
    given(parameterRepository.findLatestValue(TRACKING_BREACH_THRESHOLD, CHECK_DATE))
        .willThrow(
            new IllegalStateException(
                "No investment parameter found: parameter=TRACKING_BREACH_THRESHOLD"));

    var input = inputWithNav(new BigDecimal("10.10"), new BigDecimal("10.00"));

    assertThatThrownBy(() -> calculator.calculate(input))
        .isInstanceOf(IllegalStateException.class)
        .hasMessageContaining("parameter=TRACKING_BREACH_THRESHOLD");
  }

  private TrackingInput inputWithNav(BigDecimal todayNav, BigDecimal yesterdayNav) {
    var securities =
        List.of(security("IE00A", new BigDecimal("1.00"), new BigDecimal("1.00"), "102", "100"));

    return TrackingInput.builder()
        .fund(TUK75)
        .checkDate(CHECK_DATE)
        .checkType(MODEL_PORTFOLIO)
        .todayNav(todayNav)
        .yesterdayNav(yesterdayNav)
        .securities(securities)
        .cashWeight(BigDecimal.ZERO)
        .accruedFeeFraction(BigDecimal.ZERO)
        .build();
  }

  private TrackingInput inputWithSecurities(List<SecurityData> securities) {
    return TrackingInput.builder()
        .fund(TUK75)
        .checkDate(CHECK_DATE)
        .checkType(MODEL_PORTFOLIO)
        .todayNav(new BigDecimal("10.10"))
        .yesterdayNav(new BigDecimal("10.00"))
        .securities(securities)
        .cashWeight(BigDecimal.ZERO)
        .accruedFeeFraction(BigDecimal.ZERO)
        .bodWeights(weightsTheDayStartedWith(securities))
        .build();
  }

  private TrackingInput.TrackingInputBuilder flatDayInput(List<SecurityData> securities) {
    return TrackingInput.builder()
        .fund(TUK75)
        .checkDate(CHECK_DATE)
        .checkType(MODEL_PORTFOLIO)
        .todayNav(new BigDecimal("10.00"))
        .yesterdayNav(new BigDecimal("10.00"))
        .securities(securities)
        .cashWeight(ZERO)
        .accruedFeeFraction(ZERO);
  }

  private static Map<String, BigDecimal> weightsTheDayStartedWith(List<SecurityData> securities) {
    return securities.stream().collect(toMap(SecurityData::isin, SecurityData::actualWeight));
  }

  @Test
  void escalationLookbackDaysReadsFromParameter() {
    given(parameterRepository.findLatestValue(ESCALATION_LOOKBACK_DAYS, CHECK_DATE))
        .willReturn(new BigDecimal("10"));

    assertThat(calculator.escalationLookbackDays(CHECK_DATE)).isEqualTo(10);
  }

  @Test
  void escalationThresholdDaysReadsFromParameter() {
    given(parameterRepository.findLatestValue(ESCALATION_THRESHOLD_DAYS, CHECK_DATE))
        .willReturn(new BigDecimal("3"));

    assertThat(calculator.escalationThresholdDays(CHECK_DATE)).isEqualTo(3);
  }

  @Test
  void escalationLookbackDaysRejectsZeroOrNegative() {
    given(parameterRepository.findLatestValue(ESCALATION_LOOKBACK_DAYS, CHECK_DATE))
        .willReturn(new BigDecimal("0"));

    org.assertj.core.api.Assertions.assertThatThrownBy(
            () -> calculator.escalationLookbackDays(CHECK_DATE))
        .isInstanceOf(IllegalStateException.class);
  }

  @Test
  void escalationThresholdDaysRejectsZeroOrNegative() {
    given(parameterRepository.findLatestValue(ESCALATION_THRESHOLD_DAYS, CHECK_DATE))
        .willReturn(new BigDecimal("-1"));

    org.assertj.core.api.Assertions.assertThatThrownBy(
            () -> calculator.escalationThresholdDays(CHECK_DATE))
        .isInstanceOf(IllegalStateException.class);
  }

  @Test
  void escalationLookbackDaysRejectsFractionalValue() {
    given(parameterRepository.findLatestValue(ESCALATION_LOOKBACK_DAYS, CHECK_DATE))
        .willReturn(new BigDecimal("3.5"));

    org.assertj.core.api.Assertions.assertThatThrownBy(
            () -> calculator.escalationLookbackDays(CHECK_DATE))
        .isInstanceOf(IllegalStateException.class);
  }

  @Test
  void escalationNetTdThresholdReadsFromParameter() {
    given(parameterRepository.findLatestValue(ESCALATION_NET_TD_THRESHOLD, CHECK_DATE))
        .willReturn(new BigDecimal("0.005"));

    assertThat(calculator.escalationNetTdThreshold(CHECK_DATE))
        .isEqualByComparingTo(new BigDecimal("0.005"));
  }

  @Test
  void escalationNetTdThresholdRejectsZeroOrNegative() {
    given(parameterRepository.findLatestValue(ESCALATION_NET_TD_THRESHOLD, CHECK_DATE))
        .willReturn(BigDecimal.ZERO);

    org.assertj.core.api.Assertions.assertThatThrownBy(
            () -> calculator.escalationNetTdThreshold(CHECK_DATE))
        .isInstanceOf(IllegalStateException.class);
  }

  @Test
  void navFlowIsNotEvaluatedWithoutNetAssetsAndUnits() {
    var input =
        TrackingInput.builder()
            .fund(TUK75)
            .checkDate(CHECK_DATE)
            .checkType(MODEL_PORTFOLIO)
            .todayNav(new BigDecimal("10.20"))
            .yesterdayNav(new BigDecimal("10.00"))
            .securities(
                List.of(
                    security(
                        "IE00A", new BigDecimal("1.00"), new BigDecimal("1.00"), "102", "100")))
            .cashWeight(BigDecimal.ZERO)
            .accruedFeeFraction(BigDecimal.ZERO)
            .bodHoldings(List.of(bodHolding("IE00A", new BigDecimal("1.00"), "102", "100")))
            .bodSecuritiesFraction(new BigDecimal("1.00"))
            .tradeFlow(TradeFlow.none())
            .build();

    var result = calculator.calculate(input);

    assertThat(result).isPresent();
    assertThat(result.get().navFlow()).isNull();
  }

  @Test
  void navFlowLeavesNothingUnexplainedWhenPricesAndUnitFlowAccountForEverything() {
    var input =
        navFlowInput(
                new BigDecimal("1.02"),
                new BigDecimal("1.00"),
                bodHolding("IE00A", new BigDecimal("1.00"), "102", "100"))
            .netAssets(netAssets("1000000", "1000000", "1122000"))
            .previousUnits(new BigDecimal("1000000"))
            .todayUnits(new BigDecimal("1100000"))
            .build();

    var result = calculator.calculate(input);

    assertThat(result).isPresent();
    var flow = result.get().navFlow();
    assertThat(flow).isNotNull();
    assertThat(flow.marketPnl()).isEqualByComparingTo(new BigDecimal("20000"));
    assertThat(flow.unitFlow()).isEqualByComparingTo(new BigDecimal("102000"));
    assertThat(flow.unexplained()).isEqualByComparingTo(BigDecimal.ZERO);
  }

  @Test
  void navFlowUnexplainedIsTheRedemptionPayoutLeftBehindInTheFund() {
    var input =
        navFlowInput(
                new BigDecimal("1.25"),
                new BigDecimal("1.00"),
                bodHolding("IE00A", new BigDecimal("1.00"), "100", "100"))
            .netAssets(netAssets("1000000", "1000000", "1000000"))
            .previousUnits(new BigDecimal("1000000"))
            .todayUnits(new BigDecimal("800000"))
            .build();

    var result = calculator.calculate(input);

    assertThat(result).isPresent();
    var flow = result.get().navFlow();
    assertThat(flow).isNotNull();
    assertThat(flow.marketPnl()).isEqualByComparingTo(BigDecimal.ZERO);
    assertThat(flow.unitsChange()).isEqualByComparingTo(new BigDecimal("-200000"));
    assertThat(flow.unitFlow()).isEqualByComparingTo(new BigDecimal("-250000"));
    assertThat(flow.unexplained()).isEqualByComparingTo(new BigDecimal("250000"));
  }

  @Test
  void navFlowUnexplainedOverOpeningNetAssetsEqualsNavResidual() {
    var input =
        navFlowInput(
                new BigDecimal("1.25"),
                new BigDecimal("1.00"),
                bodHolding("IE00A", new BigDecimal("1.00"), "100", "100"))
            .netAssets(netAssets("1000000", "1000000", "1000000"))
            .previousUnits(new BigDecimal("1000000"))
            .todayUnits(new BigDecimal("800000"))
            .build();

    var result = calculator.calculate(input);

    assertThat(result).isPresent();
    var flow = result.get().navFlow();
    assertThat(flow).isNotNull();
    assertThat(flow.unexplainedFraction()).isEqualByComparingTo(result.get().navResidual());
  }

  @Test
  void navFlowIgnoresAHoldingWhosePriceIsStaleOnBothLegs() {
    var input =
        navFlowInput(
                new BigDecimal("1.01"),
                new BigDecimal("1.00"),
                bodHolding("IE00A", new BigDecimal("0.50"), "102", "100"),
                bodHolding("IE00B", new BigDecimal("0.50"), "50", "50"))
            .netAssets(netAssets("1000000", "1000000", "1010000"))
            .previousUnits(new BigDecimal("1000000"))
            .todayUnits(new BigDecimal("1000000"))
            .build();

    var result = calculator.calculate(input);

    assertThat(result).isPresent();
    var flow = result.get().navFlow();
    assertThat(flow).isNotNull();
    assertThat(flow.marketPnl()).isEqualByComparingTo(new BigDecimal("10000"));
    assertThat(flow.unexplained()).isEqualByComparingTo(BigDecimal.ZERO);
  }

  @Test
  void navFlowReconcilesWhenSecuritiesAreWorthMoreThanTheFund() {
    var input =
        navFlowInput(
                new BigDecimal("1.0108"),
                new BigDecimal("1.00"),
                bodHolding("IE00A", new BigDecimal("1.00"), "101", "100"))
            .bodSecuritiesFraction(new BigDecimal("1.08"))
            .netAssets(netAssets("1080000", "1000000", "1010800"))
            .previousUnits(new BigDecimal("1000000"))
            .todayUnits(new BigDecimal("1000000"))
            .build();

    var result = calculator.calculate(input);

    assertThat(result).isPresent();
    var flow = result.get().navFlow();
    assertThat(flow).isNotNull();
    assertThat(flow.marketPnl()).isEqualByComparingTo(new BigDecimal("10800"));
    assertThat(flow.unexplained()).isEqualByComparingTo(BigDecimal.ZERO);
    assertThat(result.get().navResidualBreach()).isFalse();
  }

  @Test
  void navFlowMeasuresTheMarketMoveOnTheSecuritiesValueItIsGiven() {
    var input =
        navFlowInput(
                new BigDecimal("1.02"),
                new BigDecimal("1.00"),
                bodHolding("IE00A", new BigDecimal("1.00"), "102", "100"))
            .bodSecuritiesFraction(new BigDecimal("0.95"))
            .netAssets(netAssets("1000000", "1000000", "1020000"))
            .previousUnits(new BigDecimal("1000000"))
            .todayUnits(new BigDecimal("1000000"))
            .build();

    var flow = calculator.calculate(input).orElseThrow().navFlow();

    assertThat(flow).isNotNull();
    assertThat(flow.marketPnl()).isEqualByComparingTo(new BigDecimal("20000"));
    assertThat(flow.unexplained()).isEqualByComparingTo(BigDecimal.ZERO);
  }

  @Test
  void navFlowIsNotEvaluatedWhenTheClosingNetAssetsAreUnknown() {
    var input =
        navFlowInput(
                new BigDecimal("1.02"),
                new BigDecimal("1.00"),
                bodHolding("IE00A", new BigDecimal("1.00"), "102", "100"))
            .bodSecuritiesFraction(BigDecimal.ONE)
            .netAssets(
                new NetAssets(
                    new SecuritiesHeld(
                        List.of(new SecuritiesHeld.Holding("IE00A", new BigDecimal("1000000")))),
                    new BigDecimal("1000000"),
                    null))
            .previousUnits(new BigDecimal("1000000"))
            .todayUnits(new BigDecimal("1000000"))
            .build();

    assertThat(calculator.calculate(input).orElseThrow().navFlow()).isNull();
  }

  private static NetAssets netAssets(String openingSecurities, String opening, String closing) {
    return new NetAssets(
        new SecuritiesHeld(
            List.of(new SecuritiesHeld.Holding("ISIN_A", new BigDecimal(openingSecurities)))),
        new BigDecimal(opening),
        new BigDecimal(closing));
  }

  private TrackingInput.TrackingInputBuilder navFlowInput(
      BigDecimal todayNav,
      BigDecimal yesterdayNav,
      TrackingDifferenceCalculator.BodHolding... bodHoldings) {
    return TrackingInput.builder()
        .fund(TUK75)
        .checkDate(CHECK_DATE)
        .checkType(MODEL_PORTFOLIO)
        .todayNav(todayNav)
        .yesterdayNav(yesterdayNav)
        .securities(List.of())
        .cashWeight(BigDecimal.ZERO)
        .accruedFeeFraction(BigDecimal.ZERO)
        .bodHoldings(List.of(bodHoldings))
        .bodSecuritiesFraction(BigDecimal.ONE);
  }

  private SecurityData security(
      String isin,
      BigDecimal modelWeight,
      BigDecimal actualWeight,
      String todayPrice,
      String yesterdayPrice) {
    return new SecurityData(
        isin,
        modelWeight,
        actualWeight,
        new PriceSnapshot(new BigDecimal(todayPrice), null),
        new PriceSnapshot(new BigDecimal(yesterdayPrice), null));
  }

  private TrackingDifferenceCalculator.BodHolding bodHolding(
      String isin, BigDecimal weight, String todayPrice, String yesterdayPrice) {
    return new TrackingDifferenceCalculator.BodHolding(
        isin,
        weight,
        new PriceSnapshot(new BigDecimal(todayPrice), null),
        new PriceSnapshot(new BigDecimal(yesterdayPrice), null));
  }
}
