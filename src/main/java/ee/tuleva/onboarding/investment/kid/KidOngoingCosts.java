package ee.tuleva.onboarding.investment.kid;

import static ee.tuleva.onboarding.investment.kid.CostsOverTimeCalculator.ANNEX_VI_P78_WHOLE_EUROS_SCALE;
import static ee.tuleva.onboarding.investment.kid.CostsOverTimeCalculator.ANNEX_VI_P88_PERCENT_TO_TWO_DECIMALS_AS_A_FRACTION_SCALE;
import static ee.tuleva.onboarding.investment.kid.ScenarioPresentation.ANNEX_VI_P90_EXAMPLE_INVESTMENT_EUR;
import static ee.tuleva.onboarding.investment.kid.ScenarioPresentation.STORED_UNROUNDED_SCALE;
import static java.math.MathContext.DECIMAL64;
import static java.math.RoundingMode.HALF_UP;

import ee.tuleva.onboarding.investment.fees.ocf.OcfForANewKid;
import java.math.BigDecimal;
import java.util.Objects;

record KidOngoingCosts(OcfForANewKid ocf, StoredTransactionCost transactionCosts) {

  KidOngoingCosts {
    if (transactionCosts.kidFigure() == null) {
      throw new InvalidKidRequestException(
          "Not a KID transaction-cost figure: id=%d, kind=%s"
              .formatted(transactionCosts.id(), transactionCosts.kind()));
    }
  }

  BigDecimal ongoingCharges() {
    return ocf.managementAndOtherCosts().add(transactionCostFigure(), DECIMAL64);
  }

  CostComposition composition(KidCost firstYearAtZeroNetReturn) {
    var transactionCostsEur = transactionCostsEur().setScale(STORED_UNROUNDED_SCALE, HALF_UP);
    var printedTransactionCostsEur =
        transactionCostsEur().setScale(ANNEX_VI_P78_WHOLE_EUROS_SCALE, HALF_UP);
    return new CostComposition(
        ocf,
        transactionCosts.id(),
        transactionCosts.period().to(),
        ongoingCharges(),
        new CostComposition.Row(
            ocf.managementAndOtherCosts(),
            printed(ocf.managementAndOtherCosts()),
            annexVIP67TotalCostsLessTransactionCosts(
                firstYearAtZeroNetReturn.totalCostsEur(), printedTransactionCostsEur),
            annexVIP67TotalCostsLessTransactionCosts(
                firstYearAtZeroNetReturn.unroundedTotalCostsEur(), transactionCostsEur)),
        new CostComposition.Row(
            transactionCostFigure(),
            kidFigure().printedFigure(),
            printedTransactionCostsEur,
            transactionCostsEur));
  }

  private BigDecimal transactionCostsEur() {
    return ANNEX_VI_P90_EXAMPLE_INVESTMENT_EUR
        .multiply(transactionCostFigure())
        .divide(BigDecimal.ONE.subtract(ongoingCharges()), DECIMAL64);
  }

  private BigDecimal transactionCostFigure() {
    return kidFigure().figure();
  }

  private KidTransactionCostFigure kidFigure() {
    return Objects.requireNonNull(transactionCosts.kidFigure());
  }

  private static BigDecimal annexVIP67TotalCostsLessTransactionCosts(
      BigDecimal totalCosts, BigDecimal transactionCosts) {
    return totalCosts.subtract(transactionCosts);
  }

  private static BigDecimal printed(BigDecimal rate) {
    return rate.setScale(ANNEX_VI_P88_PERCENT_TO_TWO_DECIMALS_AS_A_FRACTION_SCALE, HALF_UP);
  }
}
