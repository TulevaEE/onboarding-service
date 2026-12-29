package ee.tuleva.onboarding.investment.transaction;

import static java.math.BigDecimal.ZERO;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.Set;

record PendingOrderImpact(
    BigDecimal pendingBuys,
    BigDecimal pendingSells,
    Map<String, BigDecimal> unreportedBuyValues,
    Map<String, BigDecimal> unreportedBuyQuantities,
    BigDecimal buysInTheBalance,
    BigDecimal sellsInTheBalance,
    Map<String, BigDecimal> unreportedSellQuantities,
    Map<String, BigDecimal> unreportedSellValues,
    Map<String, BigDecimal> unreportedBuyValuesWithoutUnits,
    List<CashLeftUncertain> cashLeftUncertain) {

  static PendingOrderImpact none() {
    return new PendingOrderImpact(
        ZERO, ZERO, Map.of(), Map.of(), ZERO, ZERO, Map.of(), Map.of(), Map.of(), List.of());
  }

  List<CalculationWarning> warningsExceptFor(Set<Long> fillsTheBankSettled) {
    return cashLeftUncertain.stream()
        .filter(fill -> !fill.settledByTheBank(fillsTheBankSettled))
        .map(CashLeftUncertain::warning)
        .toList();
  }
}
