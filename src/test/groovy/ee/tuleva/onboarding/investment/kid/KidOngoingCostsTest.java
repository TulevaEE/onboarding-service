package ee.tuleva.onboarding.investment.kid;

import static ee.tuleva.onboarding.investment.kid.PeriodTransactionCostTest.period;
import static ee.tuleva.onboarding.tulevafund.TulevaFund.TKF100;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ee.tuleva.onboarding.investment.fees.ocf.OcfForANewKid;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.List;
import org.junit.jupiter.api.Test;

class KidOngoingCostsTest {

  private static final LocalDate LAUNCH = LocalDate.of(2026, 2, 2);
  private static final LocalDate FIRST_HALF_YEAR_ENDS = LocalDate.of(2026, 8, 1);
  private static final LocalDate DATA_DATE = LocalDate.of(2026, 11, 30);
  private static final OcfForANewKid OCF =
      new OcfForANewKid(
          42L,
          YearMonth.of(2026, 11),
          2,
          LocalDate.of(2027, 1, 12),
          new BigDecimal("0.00450000"),
          new BigDecimal("0.00010000"));

  private final CostsOverTimeCalculator costsOverTime = new CostsOverTimeCalculator();

  @Test
  void theOngoingChargesAreTheOcfWithoutItsTransactionFeesPlusTheTransactionCostFigure() {
    var costs = new KidOngoingCosts(OCF, worked777Example());

    assertThat(costs.ongoingCharges()).isEqualByComparingTo("0.00446");
  }

  @Test
  void tableTwoTakesTheTransactionCostRowFromTheFigureAndLeavesTheRestOfTableOneToTheOtherRow() {
    var costs = new KidOngoingCosts(OCF, worked777Example());

    var composition =
        costs.composition(
            costsOverTime.firstYearAtZeroNetReturn(costs.ongoingCharges().doubleValue()));

    assertThat(composition)
        .isEqualTo(
            new CostComposition(
                OCF,
                7L,
                DATA_DATE,
                new BigDecimal("0.0044600000000000000"),
                new CostComposition.Row(
                    new BigDecimal("0.00440000"),
                    new BigDecimal("0.0044"),
                    new BigDecimal("44"),
                    new BigDecimal("44.19711915")),
                new CostComposition.Row(
                    new BigDecimal("0.0000600000000000000"),
                    new BigDecimal("0.0001"),
                    new BigDecimal("1"),
                    new BigDecimal("0.60268799"))));
  }

  @Test
  void theRowsInEurosAddUpToTableOnesFirstYearTotalCostsWhicheverWayEachRowRounds() {
    var costs = new KidOngoingCosts(OCF, worked777Example());
    var firstYear = costsOverTime.firstYearAtZeroNetReturn(costs.ongoingCharges().doubleValue());

    var composition = costs.composition(firstYear);

    assertThat(
            composition
                .managementAndOtherCosts()
                .costEur()
                .add(composition.transactionCosts().costEur()))
        .isEqualTo(firstYear.totalCostsEur());
    assertThat(
            composition
                .managementAndOtherCosts()
                .unroundedCostEur()
                .add(composition.transactionCosts().unroundedCostEur()))
        .isEqualByComparingTo(firstYear.unroundedTotalCostsEur());
  }

  @Test
  void transactionCostsJustBelowHalfAEuroPrintAsNothingRatherThanRoundingTwice() {
    var costs = new KidOngoingCosts(OCF, figureFromActualCostsOnly("2986.65066746"));

    var composition =
        costs.composition(
            costsOverTime.firstYearAtZeroNetReturn(costs.ongoingCharges().doubleValue()));

    assertThat(composition.transactionCosts().unroundedCostEur())
        .isEqualTo(new BigDecimal("0.50000000"));
    assertThat(composition.transactionCosts().costEur()).isEqualTo(new BigDecimal("0"));
    assertThat(composition.managementAndOtherCosts().costEur()).isEqualTo(new BigDecimal("45"));
  }

  @Test
  void transactionCostsASixteenthDigitBelowTwoAndAHalfEurosPrintAsTwo() {
    var costs =
        new KidOngoingCosts(OCF, figureFromActualCostsOnly("14930.26743294", "19999999.99972979"));

    var composition =
        costs.composition(
            costsOverTime.firstYearAtZeroNetReturn(costs.ongoingCharges().doubleValue()));

    assertThat(composition.transactionCosts().costEur()).isEqualTo(new BigDecimal("2"));
    assertThat(composition.managementAndOtherCosts().costEur()).isEqualTo(new BigDecimal("45"));
  }

  @Test
  void theCostRateKeepsEveryDigitOfItsTwoRowsSoTheEuroRowsRoundOnTheExactRate() {
    var ocf =
        new OcfForANewKid(
            42L,
            YearMonth.of(2026, 11),
            2,
            LocalDate.of(2027, 1, 12),
            new BigDecimal("0.00225035"),
            new BigDecimal("0.00010000"));
    var costs =
        new KidOngoingCosts(ocf, figureFromActualCostsOnly("2993.39927989", "19999999.99902453"));

    var composition =
        costs.composition(
            costsOverTime.firstYearAtZeroNetReturn(costs.ongoingCharges().doubleValue()));

    assertThat(costs.ongoingCharges())
        .isEqualTo(
            ocf.managementAndOtherCosts().add(costs.transactionCosts().kidFigure().figure()));
    assertThat(composition.transactionCosts().costEur()).isEqualTo(new BigDecimal("0"));
    assertThat(composition.managementAndOtherCosts().costEur()).isEqualTo(new BigDecimal("22"));
  }

  @Test
  void transactionCostsOfHalfAEuroPrintAsOneEuro() {
    var costs = new KidOngoingCosts(OCF, figureFromActualCostsOnly("2986.65066747"));

    var composition =
        costs.composition(
            costsOverTime.firstYearAtZeroNetReturn(costs.ongoingCharges().doubleValue()));

    assertThat(composition.transactionCosts().costEur()).isEqualTo(new BigDecimal("1"));
    assertThat(composition.managementAndOtherCosts().costEur()).isEqualTo(new BigDecimal("44"));
  }

  private static StoredTransactionCost figureFromActualCostsOnly(String implicitCosts) {
    return figureFromActualCostsOnly(implicitCosts, "20000000");
  }

  private static StoredTransactionCost figureFromActualCostsOnly(
      String implicitCosts, String averageNetAssets) {
    return new StoredTransactionCost(
        9L,
        TKF100,
        period(LAUNCH, DATA_DATE, implicitCosts, "0", "0", averageNetAssets),
        new KidTransactionCostFigure(
            period(LAUNCH, FIRST_HALF_YEAR_ENDS, implicitCosts, "0", "0", averageNetAssets),
            BigDecimal.ZERO,
            BigDecimal.ZERO),
        List.of(),
        Instant.parse("2026-12-08T09:00:00Z"));
  }

  @Test
  void anActualPeriodIsNotAKidFigure() {
    var actualPeriod =
        new StoredTransactionCost(
            8L,
            TKF100,
            period(LAUNCH, DATA_DATE, "1500", "0", "6000000", "20000000"),
            null,
            List.of(),
            Instant.parse("2026-12-08T09:00:00Z"));

    assertThatThrownBy(() -> new KidOngoingCosts(OCF, actualPeriod))
        .isInstanceOf(InvalidKidRequestException.class);
  }

  static StoredTransactionCost worked777Example() {
    return new StoredTransactionCost(
        7L,
        TKF100,
        period(LAUNCH, DATA_DATE, "1500", "0", "6000000", "20000000"),
        new KidTransactionCostFigure(
            period(LAUNCH, FIRST_HALF_YEAR_ENDS, "900", "0", "0", "20000000"),
            new BigDecimal("0.6"),
            new BigDecimal("0.00009")),
        List.of(),
        Instant.parse("2026-12-08T09:00:00Z"));
  }
}
