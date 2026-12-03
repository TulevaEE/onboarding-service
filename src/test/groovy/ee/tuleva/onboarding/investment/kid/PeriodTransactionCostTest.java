package ee.tuleva.onboarding.investment.kid;

import static java.math.MathContext.DECIMAL64;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import java.time.LocalDate;
import org.junit.jupiter.api.Test;

class PeriodTransactionCostTest {

  private static final LocalDate LAUNCH = LocalDate.of(2026, 2, 2);
  private static final LocalDate END_OF_NOVEMBER = LocalDate.of(2026, 11, 30);

  @Test
  void theTotalIsNeverBelowTheDirectFees() {
    var period = period(LAUNCH, END_OF_NOVEMBER, "-50", "10", "0", "20000000");

    assertThat(period.totalCosts()).isEqualByComparingTo("10");
  }

  @Test
  void theTotalAddsTheImplicitCostsToTheDirectFees() {
    var period = period(LAUNCH, END_OF_NOVEMBER, "890", "10", "0", "20000000");

    assertThat(period.totalCosts()).isEqualByComparingTo("900");
  }

  @Test
  void theCostRateIsTheTotalOverTheAverageNetAssets() {
    var period = period(LAUNCH, LocalDate.of(2026, 8, 1), "900", "0", "0", "20000000");

    assertThat(period.costRate()).isEqualByComparingTo("0.000045");
  }

  @Test
  void theAnnualisedRateScalesTheRateOfThePeriodToAYear() {
    var period = period(LAUNCH, END_OF_NOVEMBER, "900", "0", "0", "20000000");

    assertThat(period.days()).isEqualTo(302);
    assertThat(period.annualisedCostRate())
        .isEqualByComparingTo(
            new BigDecimal("0.000045")
                .multiply(
                    new BigDecimal("365").divide(new BigDecimal("302"), DECIMAL64), DECIMAL64));
  }

  @Test
  void theTurnoverIsTheTradedValueOverTheAverageNetAssetsPerYear() {
    var aYear =
        period(
            LocalDate.of(2027, 1, 1), LocalDate.of(2027, 12, 31), "0", "0", "12000000", "20000000");

    assertThat(aYear.annualisedTurnover()).isEqualByComparingTo("0.6");
  }

  @Test
  void refusesAPeriodEndingBeforeItStarts() {
    assertThatThrownBy(() -> period(END_OF_NOVEMBER, LAUNCH, "0", "0", "0", "20000000"))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void refusesAPeriodWithoutNetAssets() {
    assertThatThrownBy(() -> period(LAUNCH, END_OF_NOVEMBER, "0", "0", "0", "0"))
        .isInstanceOf(IllegalArgumentException.class);
  }

  static PeriodTransactionCost period(
      LocalDate from,
      LocalDate to,
      String implicitCosts,
      String directFees,
      String tradedValue,
      String averageNetAssets) {
    return new PeriodTransactionCost(
        from,
        to,
        new BigDecimal(implicitCosts),
        new BigDecimal(directFees),
        new BigDecimal(tradedValue),
        new BigDecimal(averageNetAssets));
  }
}
