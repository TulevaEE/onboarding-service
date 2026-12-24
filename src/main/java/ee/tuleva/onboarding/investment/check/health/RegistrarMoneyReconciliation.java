package ee.tuleva.onboarding.investment.check.health;

import static ee.tuleva.onboarding.investment.check.health.HealthCheckSeverity.NOT_RUN;
import static ee.tuleva.onboarding.investment.check.health.HealthCheckSeverity.WARNING;
import static ee.tuleva.onboarding.investment.check.health.HealthCheckType.REGISTRAR_MONEY;
import static ee.tuleva.onboarding.investment.check.health.ReconciliationDay.euros;
import static ee.tuleva.onboarding.investment.check.health.ReconciliationDay.nextStep;
import static ee.tuleva.onboarding.investment.position.AccountType.LIABILITY;
import static ee.tuleva.onboarding.investment.position.AccountType.RECEIVABLES;
import static ee.tuleva.onboarding.investment.position.AccountType.UNITS;
import static java.math.BigDecimal.ZERO;
import static java.math.RoundingMode.HALF_UP;
import static java.util.stream.Collectors.joining;
import static java.util.stream.Collectors.toMap;

import ee.tuleva.onboarding.investment.epis.RegistrarPayoutReason;
import ee.tuleva.onboarding.investment.position.FundPosition;
import ee.tuleva.onboarding.ledger.RegistrarContribution;
import ee.tuleva.onboarding.ledger.RegistrarPayout;
import ee.tuleva.onboarding.tulevafund.TulevaFund;
import java.math.BigDecimal;
import java.util.EnumMap;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.function.IntSupplier;
import java.util.function.Predicate;

final class RegistrarMoneyReconciliation {

  private static final int UNIT_SCALE = 3;

  private RegistrarMoneyReconciliation() {}

  static List<HealthCheckFinding> findings(
      ReconciliationDay day,
      BigDecimal precedingNav,
      List<RegistrarContribution> contributions,
      List<RegistrarPayout> payouts,
      IntSupplier entriesStillInSuspense) {
    var units = units(day.positions());
    var previousUnits = units(day.previousPositions());
    if (units.isEmpty() || previousUnits.isEmpty()) {
      return notRun(
          day,
          "No units in the position report of %s or %s"
              .formatted(day.precedingNavDay(), day.navDate()));
    }
    if (hasUnreadableAmount(day.fund(), day.positions())
        || hasUnreadableAmount(day.fund(), day.previousPositions())) {
      return notRun(
          day,
          "No amount in a unit receivable or redemption payable row of the report of %s or %s"
              .formatted(day.precedingNavDay(), day.navDate()));
    }
    var unitChange = units.get().subtract(previousUnits.get()).setScale(UNIT_SCALE, HALF_UP);
    var unitValue = unitChange.multiply(precedingNav).setScale(2, HALF_UP);
    var moneyIn =
        contributions.stream().map(RegistrarContribution::amount).reduce(ZERO, BigDecimal::add);
    var moneyOut = payouts.stream().map(RegistrarPayout::amount).reduce(ZERO, BigDecimal::add);
    var receivablesChange =
        PositionTotals.total(day.positions(), unitReceivableOf(day.fund()))
            .subtract(PositionTotals.total(day.previousPositions(), unitReceivableOf(day.fund())));
    var payablesChange =
        PositionTotals.total(day.positions(), redemptionPayableOf(day.fund()))
            .subtract(
                PositionTotals.total(day.previousPositions(), redemptionPayableOf(day.fund())));
    var leftover =
        unitValue
            .subtract(moneyIn)
            .add(moneyOut)
            .subtract(receivablesChange)
            .subtract(payablesChange);
    if (!day.exceedsThreshold(leftover)) {
      return List.of();
    }
    return List.of(
        new HealthCheckFinding(
            day.fund(),
            REGISTRAR_MONEY,
            WARNING,
            ("Unit change and registrar money differ by %s (%s%% of net assets), NAV too %s."
                    + " Units %s × NAV %s of %s = %s; registrar money on the bank: in %s, %s;"
                    + " change in unit receivables %s, in redemption payables %s. %s")
                .formatted(
                    euros(leftover),
                    day.shareOfNetAssets(leftover),
                    leftover.signum() < 0 ? "high" : "low",
                    unitChange.toPlainString(),
                    precedingNav.toPlainString(),
                    day.precedingNavDay(),
                    euros(unitValue),
                    euros(moneyIn),
                    moneyOut(moneyOut, payouts),
                    euros(receivablesChange),
                    euros(payablesChange),
                    nextStep(
                        day.precedingNavDay(),
                        entriesStillInSuspense.getAsInt(),
                        leftover.signum() < 0
                            ? "ask SEB whether a payable of redeemed units, or units for money"
                                + " received, are missing from the report before the NAV"
                            : "ask SEB whether a unit receivable is missing, or money left the"
                                + " fund with no units cancelled, before the NAV"))));
  }

  private static String moneyOut(BigDecimal moneyOut, List<RegistrarPayout> payouts) {
    var total = "out " + euros(moneyOut);
    if (payouts.isEmpty()) {
      return total;
    }
    var byReason =
        payouts.stream()
            .collect(
                toMap(
                    payout -> RegistrarPayoutReason.fromRemittance(payout.remittance()),
                    RegistrarPayout::amount,
                    BigDecimal::add,
                    () -> new EnumMap<>(RegistrarPayoutReason.class)));
    return byReason.entrySet().stream()
        .map(entry -> "%s %s".formatted(entry.getKey(), euros(entry.getValue())))
        .collect(joining(", ", total + " (", ")"));
  }

  private static List<HealthCheckFinding> notRun(ReconciliationDay day, String reason) {
    return List.of(new HealthCheckFinding(day.fund(), REGISTRAR_MONEY, NOT_RUN, reason));
  }

  private static Optional<BigDecimal> units(List<FundPosition> positions) {
    return positions.stream()
        .filter(position -> position.getAccountType() == UNITS)
        .map(FundPosition::getQuantity)
        .filter(Objects::nonNull)
        .findFirst();
  }

  private static boolean hasUnreadableAmount(TulevaFund fund, List<FundPosition> positions) {
    return positions.stream()
        .filter(unitReceivableOf(fund).or(redemptionPayableOf(fund)))
        .anyMatch(position -> position.getMarketValue() == null);
  }

  private static Predicate<FundPosition> unitReceivableOf(TulevaFund fund) {
    return position ->
        position.getAccountType() == RECEIVABLES && position.isUnitReceivableOf(fund);
  }

  private static Predicate<FundPosition> redemptionPayableOf(TulevaFund fund) {
    return position ->
        position.getAccountType() == LIABILITY && position.isRedemptionPayableOf(fund);
  }
}
