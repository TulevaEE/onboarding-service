package ee.tuleva.onboarding.investment.transaction;

import static ee.tuleva.onboarding.investment.transaction.LimitStatus.HARD_LIMIT_EXCEEDED;
import static ee.tuleva.onboarding.investment.transaction.PreTradeCheck.DISTANCE_FROM_MODEL;
import static ee.tuleva.onboarding.investment.transaction.PreTradeFindingKind.BOUGHT_ABOVE_TARGET;
import static ee.tuleva.onboarding.investment.transaction.PreTradeFindingKind.MODEL_DISTANCE;
import static ee.tuleva.onboarding.investment.transaction.TransactionMode.SELL;
import static ee.tuleva.onboarding.investment.transaction.TransactionMode.SELL_FAST;
import static ee.tuleva.onboarding.investment.transaction.TransactionType.BUY;
import static java.math.BigDecimal.ONE;
import static java.math.BigDecimal.TWO;
import static java.math.BigDecimal.ZERO;
import static java.math.RoundingMode.HALF_UP;
import static java.util.stream.Collectors.joining;
import static java.util.stream.Collectors.toCollection;
import static java.util.stream.Collectors.toMap;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import java.util.function.Function;
import java.util.stream.Stream;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

@NullMarked
final class ModelDistanceCheck {

  private static final int WEIGHT_SCALE = 10;

  private ModelDistanceCheck() {}

  record Outcome(ModelDistance distance, List<PreTradeFinding> findings) {}

  record Context(
      List<ModelWeight> modelWeights,
      BigDecimal cashBuffer,
      FundCalculationResult result,
      List<TransactionOrder> orders,
      Set<String> excludedIsins,
      List<String> droppedSales,
      @Nullable BigDecimal rebalanceTolerance,
      @Nullable String rebalanceDeadline) {}

  static Outcome check(ProjectedPortfolio portfolio, Context context) {
    Map<String, BigDecimal> targets = targets(context, portfolio);
    BigDecimal cashTarget = portfolio.share(context.cashBuffer());
    ModelDistance distance =
        new ModelDistance(
            distance(
                targets,
                portfolio::weightBefore,
                portfolio.cashWeightBefore(),
                cashTarget,
                portfolio),
            distance(
                targets,
                portfolio::weightAfter,
                portfolio.cashWeightAfter(),
                cashTarget,
                portfolio));
    List<PreTradeFinding> findings = new ArrayList<>();
    findings.add(distanceFinding(distance, portfolio, context));
    context.orders().stream()
        .filter(order -> order.getTransactionType() == BUY)
        .map(TransactionOrder::getInstrumentIsin)
        .filter(isin -> isAtOrAboveTarget(portfolio.weightBefore(isin), targets.get(isin)))
        .filter(isin -> portfolio.weightAfter(isin).compareTo(targets.getOrDefault(isin, ZERO)) > 0)
        .sorted()
        .map(
            isin ->
                PreTradeFinding.warning(
                    DISTANCE_FROM_MODEL,
                    BOUGHT_ABOVE_TARGET,
                    isin,
                    "%s is bought although it is already at or above its target weight: %s → %s, target %s"
                        .formatted(
                            isin,
                            percent(portfolio.weightBefore(isin)),
                            percent(portfolio.weightAfter(isin)),
                            percent(targets.getOrDefault(isin, ZERO)))))
        .forEach(findings::add);
    return new Outcome(distance, findings);
  }

  private static PreTradeFinding distanceFinding(
      ModelDistance distance, ProjectedPortfolio portfolio, Context context) {
    if (!distance.grows()) {
      return PreTradeFinding.passed(
          DISTANCE_FROM_MODEL, MODEL_DISTANCE, "Distance from model " + distance.describe());
    }
    List<String> reasons = reasons(context);
    List<String> notes = new ArrayList<>();
    if (!reasons.isEmpty()) {
      notes.add(String.join("; ", reasons));
    }
    outsideTolerance(portfolio, context).ifPresent(notes::add);
    if (context.rebalanceDeadline() != null) {
      notes.add(context.rebalanceDeadline());
    }
    return PreTradeFinding.warning(
        DISTANCE_FROM_MODEL,
        MODEL_DISTANCE,
        null,
        "Distance from model grows "
            + distance.describe()
            + (notes.isEmpty() ? "" : ": " + String.join(". ", notes)));
  }

  private static Optional<String> outsideTolerance(ProjectedPortfolio portfolio, Context context) {
    BigDecimal tolerance = context.rebalanceTolerance();
    if (tolerance == null) {
      return Optional.empty();
    }
    List<String> outside =
        context.modelWeights().stream()
            .filter(
                model ->
                    portfolio
                            .weightAfter(model.isin())
                            .subtract(model.weight())
                            .abs()
                            .compareTo(tolerance)
                        > 0)
            .map(
                model ->
                    "%s %s (model %s)"
                        .formatted(
                            model.isin(),
                            percent(portfolio.weightAfter(model.isin())),
                            percent(model.weight())))
            .sorted()
            .toList();
    return outside.isEmpty()
        ? Optional.empty()
        : Optional.of(
            "outside the %s tolerance after the trades: %s"
                .formatted(percentagePoints(tolerance), String.join(", ", outside)));
  }

  private static List<String> reasons(Context context) {
    List<String> reasons = new ArrayList<>();
    TransactionMode mode = context.result().mode();
    if (mode == SELL || mode == SELL_FAST) {
      reasons.add("liquidity sale");
    }
    List<String> cut =
        context.result().trades().stream()
            .filter(trade -> trade.limitStatus() == HARD_LIMIT_EXCEEDED)
            .map(TradeCalculation::isin)
            .filter(Objects::nonNull)
            .sorted()
            .toList();
    if (!cut.isEmpty()) {
      reasons.add("cut at a hard limit: " + String.join(", ", cut));
    }
    if (!context.excludedIsins().isEmpty()) {
      reasons.add("left out: " + String.join(", ", new TreeSet<>(context.excludedIsins())));
    }
    if (!context.droppedSales().isEmpty()) {
      reasons.add(
          "no units the fund may sell: "
              + context.droppedSales().stream().sorted().collect(joining(", ")));
    }
    return reasons;
  }

  private static Map<String, BigDecimal> targets(Context context, ProjectedPortfolio portfolio) {
    BigDecimal totalWeight =
        context.modelWeights().stream().map(ModelWeight::weight).reduce(ZERO, BigDecimal::add);
    BigDecimal invested = ONE.subtract(portfolio.share(context.cashBuffer()));
    BigDecimal normaliser = totalWeight.signum() == 0 ? ONE : totalWeight;
    return context.modelWeights().stream()
        .collect(
            toMap(
                ModelWeight::isin,
                weight ->
                    weight.weight().multiply(invested).divide(normaliser, WEIGHT_SCALE, HALF_UP),
                BigDecimal::add));
  }

  private static BigDecimal distance(
      Map<String, BigDecimal> targets,
      Function<String, BigDecimal> weights,
      BigDecimal cashWeight,
      BigDecimal cashTarget,
      ProjectedPortfolio portfolio) {
    Set<String> instruments =
        Stream.of(
                targets.keySet().stream(),
                portfolio.valuesBefore().keySet().stream(),
                portfolio.valuesAfter().keySet().stream())
            .flatMap(Function.identity())
            .collect(toCollection(TreeSet::new));
    BigDecimal deviations =
        instruments.stream()
            .map(isin -> weights.apply(isin).subtract(targets.getOrDefault(isin, ZERO)).abs())
            .reduce(cashWeight.subtract(cashTarget).abs(), BigDecimal::add);
    return deviations.divide(TWO, WEIGHT_SCALE, HALF_UP);
  }

  private static boolean isAtOrAboveTarget(BigDecimal weight, @Nullable BigDecimal target) {
    return target == null || weight.compareTo(target) >= 0;
  }

  static String percent(BigDecimal share) {
    return share.movePointRight(2).setScale(2, HALF_UP).toPlainString() + "%";
  }

  private static String percentagePoints(BigDecimal share) {
    return share.movePointRight(2).setScale(2, HALF_UP).toPlainString() + " pp";
  }
}
