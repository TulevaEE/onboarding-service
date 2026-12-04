package ee.tuleva.onboarding.investment.kid;

import static ee.tuleva.onboarding.investment.kid.PeriodTransactionCostTest.period;
import static java.math.MathContext.DECIMAL64;
import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.time.LocalDate;
import org.junit.jupiter.api.Test;

class KidTransactionCostFigureTest {

  private static final LocalDate LAUNCH = LocalDate.of(2026, 2, 2);
  private static final LocalDate FIRST_HALF_YEAR_ENDS = LocalDate.of(2026, 8, 1);
  private static final LocalDate SECOND_HALF_YEAR_ENDS = LocalDate.of(2027, 2, 1);

  @Test
  void theWorkedExampleOfIssue777AveragesSixMonthsActualWithThirtyMonthsEstimated() {
    var figure =
        new KidTransactionCostFigure(
            period(LAUNCH, FIRST_HALF_YEAR_ENDS, "900", "0", "0", "20000000"),
            new BigDecimal("0.6"),
            new BigDecimal("0.00009"));

    assertThat(figure.actualHalfYears()).isEqualTo(1);
    assertThat(figure.estimatedYears()).isEqualByComparingTo("2.5");
    assertThat(figure.estimatedAnnualCostRate()).isEqualByComparingTo("0.000054");
    assertThat(figure.figure()).isEqualByComparingTo("0.00006");
    assertThat(figure.printedFigure()).isEqualTo(new BigDecimal("0.0001"));
  }

  @Test
  void aSecondFullHalfYearLeavesTwoYearsToEstimate() {
    var figure =
        new KidTransactionCostFigure(
            period(LAUNCH, SECOND_HALF_YEAR_ENDS, "1800", "0", "0", "20000000"),
            new BigDecimal("0.6"),
            new BigDecimal("0.00009"));

    assertThat(figure.actualHalfYears()).isEqualTo(2);
    assertThat(figure.estimatedYears()).isEqualByComparingTo("2");
    assertThat(figure.figure()).isEqualByComparingTo("0.000066");
  }

  @Test
  void theEstimateKeepsEnoughDecimalsNotToMoveThePrintedFigureAcrossARoundingEdge() {
    var firstHalfYear = period(LAUNCH, FIRST_HALF_YEAR_ENDS, "0", "0", "200100", "1680478.82");
    var figure =
        new KidTransactionCostFigure(
            firstHalfYear,
            firstHalfYear.annualisedTurnover(),
            new BigDecimal("50").divide(new BigDecimal("200100"), DECIMAL64));

    assertThat(figure.printedFigure()).isEqualTo(new BigDecimal("0.0001"));
  }
}
