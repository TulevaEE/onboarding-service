package ee.tuleva.onboarding.investment.transaction;

import static ee.tuleva.onboarding.investment.check.limit.BreachSeverity.HARD;
import static ee.tuleva.onboarding.investment.check.limit.BreachSeverity.SOFT;
import static ee.tuleva.onboarding.investment.transaction.ModelDistanceCheck.percent;
import static ee.tuleva.onboarding.investment.transaction.PreTradeCheck.LIMITS;
import static ee.tuleva.onboarding.investment.transaction.PreTradeFindingKind.OWNERSHIP_LIMIT;
import static ee.tuleva.onboarding.investment.transaction.PreTradeFindingKind.OWNERSHIP_NOT_CHECKED;
import static ee.tuleva.onboarding.investment.transaction.PreTradeFindingKind.POSITION_LIMIT;
import static ee.tuleva.onboarding.investment.transaction.TransactionType.BUY;

import ee.tuleva.onboarding.investment.check.limit.OwnershipBasis;
import ee.tuleva.onboarding.investment.check.limit.OwnershipBasis.ProjectedOwnership;
import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Stream;
import org.jspecify.annotations.NullMarked;

@NullMarked
final class ProjectedLimitsCheck {

  private ProjectedLimitsCheck() {}

  static List<PreTradeFinding> check(
      ProjectedPortfolio portfolio,
      List<TransactionOrder> orders,
      Map<String, PositionLimitSnapshot> positionLimits,
      Optional<OwnershipBasis> ownership) {
    List<String> traded =
        orders.stream().map(TransactionOrder::getInstrumentIsin).distinct().sorted().toList();
    List<String> bought =
        orders.stream()
            .filter(order -> order.getTransactionType() == BUY)
            .map(TransactionOrder::getInstrumentIsin)
            .distinct()
            .sorted()
            .toList();
    return Stream.concat(
            traded.stream()
                .flatMap(isin -> positionLimit(portfolio, isin, positionLimits).stream()),
            ownership.stream()
                .flatMap(
                    basis ->
                        bought.stream()
                            .flatMap(isin -> ownership(portfolio, isin, basis).stream())))
        .toList();
  }

  private static Optional<PreTradeFinding> positionLimit(
      ProjectedPortfolio portfolio, String isin, Map<String, PositionLimitSnapshot> limits) {
    PositionLimitSnapshot limit = limits.get(isin);
    if (limit == null) {
      return Optional.empty();
    }
    BigDecimal before = portfolio.shareOfAssetsBefore(isin);
    BigDecimal after = portfolio.shareOfAssetsAfter(isin);
    String reading =
        "%s %s → %s of the fund's assets (soft %s, hard %s)"
            .formatted(
                isin,
                percent(before),
                percent(after),
                percent(limit.softLimit()),
                percent(limit.hardLimit()));
    if (after.compareTo(limit.hardLimit()) > 0) {
      return Optional.of(
          after.compareTo(before) > 0
              ? PreTradeFinding.error(
                  LIMITS,
                  POSITION_LIMIT,
                  isin,
                  "The trades take a position over its hard limit: " + reading)
              : PreTradeFinding.warning(
                  LIMITS,
                  POSITION_LIMIT,
                  isin,
                  "A position stays over its hard limit, the trades do not raise it: " + reading));
    }
    if (after.compareTo(limit.softLimit()) > 0) {
      return Optional.of(
          PreTradeFinding.warning(
              LIMITS,
              POSITION_LIMIT,
              isin,
              "A position is over its soft limit after the trades: " + reading));
    }
    return Optional.empty();
  }

  private static Optional<PreTradeFinding> ownership(
      ProjectedPortfolio portfolio, String isin, OwnershipBasis basis) {
    if (basis.leftOutByDesign().contains(isin)) {
      return Optional.empty();
    }
    BigDecimal holding = portfolio.valueAfter(isin);
    return basis
        .project(isin, holding)
        .map(projected -> ownershipFinding(isin, projected))
        .orElseGet(
            () ->
                Optional.of(
                    PreTradeFinding.warning(
                        LIMITS,
                        OWNERSHIP_NOT_CHECKED,
                        isin,
                        "Ownership of %s not checked: no size of the underlying fund on record%s"
                            .formatted(
                                isin,
                                basis.sizesCheckedOn() == null
                                    ? ""
                                    : " (ownership check of " + basis.sizesCheckedOn() + ")"))));
  }

  private static Optional<PreTradeFinding> ownershipFinding(
      String isin, ProjectedOwnership projected) {
    String reading =
        "%s %s%% of its underlying fund after the trades (soft %s%%, hard %s%%)"
            .formatted(
                isin,
                projected.percent().stripTrailingZeros().toPlainString(),
                projected.softLimitPercent().stripTrailingZeros().toPlainString(),
                projected.hardLimitPercent().stripTrailingZeros().toPlainString());
    if (projected.severity() == HARD) {
      return Optional.of(
          PreTradeFinding.error(
              LIMITS, OWNERSHIP_LIMIT, isin, "Ownership at its hard limit: " + reading));
    }
    if (projected.severity() == SOFT) {
      return Optional.of(
          PreTradeFinding.warning(
              LIMITS, OWNERSHIP_LIMIT, isin, "Ownership over its soft limit: " + reading));
    }
    return Optional.empty();
  }
}
