package ee.tuleva.onboarding.investment.kid;

import ee.tuleva.onboarding.investment.fees.ocf.OcfForANewKid;
import java.math.BigDecimal;
import java.time.LocalDate;

record CostComposition(
    OcfForANewKid ocf,
    long transactionCostId,
    LocalDate transactionCostDataDate,
    BigDecimal ongoingCharges,
    Row managementAndOtherCosts,
    Row transactionCosts) {

  record Row(
      BigDecimal rate, BigDecimal printedRate, BigDecimal costEur, BigDecimal unroundedCostEur) {}
}
