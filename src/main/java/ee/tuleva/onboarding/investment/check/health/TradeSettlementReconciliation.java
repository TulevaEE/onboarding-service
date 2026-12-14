package ee.tuleva.onboarding.investment.check.health;

import static ee.tuleva.onboarding.investment.check.health.HealthCheckSeverity.NOT_RUN;
import static ee.tuleva.onboarding.investment.check.health.HealthCheckSeverity.WARNING;
import static ee.tuleva.onboarding.investment.check.health.HealthCheckType.TRADE_SETTLEMENT;
import static ee.tuleva.onboarding.investment.check.health.ReconciliationDay.euros;
import static ee.tuleva.onboarding.investment.check.health.ReconciliationDay.nextStep;
import static ee.tuleva.onboarding.investment.transaction.TransactionType.BUY;
import static ee.tuleva.onboarding.investment.transaction.TransactionType.SELL;

import java.math.BigDecimal;
import java.util.List;
import java.util.function.IntSupplier;
import java.util.function.Supplier;

final class TradeSettlementReconciliation {

  private TradeSettlementReconciliation() {}

  static List<HealthCheckFinding> findings(
      ReconciliationDay day,
      OpenTradeChanges tradeChanges,
      Supplier<BigDecimal> settledCash,
      IntSupplier entriesStillInSuspense) {
    var unavailableReason = tradeChanges.unavailableReason();
    if (unavailableReason != null) {
      return List.of(
          new HealthCheckFinding(
              day.fund(),
              TRADE_SETTLEMENT,
              NOT_RUN,
              "Trades not reconciled: " + unavailableReason));
    }
    if (!tradeChanges.unknownFundRows().isEmpty()) {
      return List.of(
          new HealthCheckFinding(
              day.fund(),
              TRADE_SETTLEMENT,
              NOT_RUN,
              "Trades not reconciled: SEB's trade list has rows not attributed to a fund"));
    }
    var sells = tradeChanges.disappearedTotal(SELL);
    var buys = tradeChanges.disappearedTotal(BUY);
    var leftTheList = sells.subtract(buys);
    var settled = settledCash.get();
    var difference = settled.subtract(leftTheList);
    if (!day.exceedsThreshold(difference)) {
      return List.of();
    }
    return List.of(
        new HealthCheckFinding(
            day.fund(),
            TRADE_SETTLEMENT,
            WARNING,
            ("Trade settlements on the bank %s, trades that left SEB's trade list since %s %s"
                    + " (sells %s, buys %s), difference %s. %s. %s")
                .formatted(
                    euros(settled),
                    day.precedingNavDay(),
                    euros(leftTheList),
                    euros(sells),
                    euros(buys),
                    euros(difference),
                    cause(settled, leftTheList),
                    nextStep(
                        day.precedingNavDay(),
                        entriesStillInSuspense.getAsInt(),
                        "check it with SEB before the NAV"))));
  }

  private static String cause(BigDecimal settled, BigDecimal leftTheList) {
    if (settled.signum() == 0) {
      return "A trade left the list with no settlement on the bank (cancelled?)";
    }
    if (leftTheList.signum() == 0) {
      return "A settlement on the bank with no trade leaving the list";
    }
    return "The settled amounts differ from the trades";
  }
}
