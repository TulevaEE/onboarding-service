package ee.tuleva.onboarding.investment.check.tracking;

import static java.math.BigDecimal.ZERO;

import ee.tuleva.onboarding.investment.check.tracking.TrackingDifferenceCalculator.PriceSnapshot;
import ee.tuleva.onboarding.investment.check.tracking.TrackingDifferenceCalculator.SecurityData;
import ee.tuleva.onboarding.investment.portfolio.ModelPortfolioAllocation;
import ee.tuleva.onboarding.investment.position.FundPosition;
import ee.tuleva.onboarding.tulevafund.TulevaFund;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

@Slf4j
@Component
@RequiredArgsConstructor
class SecurityDataBuilder {

  private static final int SCALE = 6;

  private final HoldingPrices holdingPrices;

  List<SecurityData> buildSecurityData(
      TulevaFund fund,
      List<ModelPortfolioAllocation> allocations,
      List<ModelPortfolioAllocation> previousAllocations,
      List<FundPosition> todayPositions,
      BigDecimal totalSecurities,
      LocalDate checkDate,
      LocalDate previousDate) {

    Map<String, FundPosition> todayByIsin =
        todayPositions.stream()
            .filter(p -> p.getAccountId() != null)
            .collect(Collectors.toMap(FundPosition::getAccountId, p -> p, (a, b) -> a));

    var prices = holdingPrices.between(fund, previousDate, checkDate);

    var currentIsins =
        allocations.stream()
            .map(ModelPortfolioAllocation::getIsin)
            .filter(Objects::nonNull)
            .collect(Collectors.toSet());

    var result =
        new ArrayList<>(
            allocations.stream()
                .filter(a -> a.getIsin() != null)
                .map(
                    a ->
                        buildOneSecurityData(
                            a.getIsin(), a.getWeight(), todayByIsin, totalSecurities, prices))
                .toList());

    previousAllocations.stream()
        .filter(a -> a.getIsin() != null)
        .filter(a -> !currentIsins.contains(a.getIsin()))
        .filter(a -> todayByIsin.containsKey(a.getIsin()))
        .map(
            a ->
                buildOneSecurityData(
                    Objects.requireNonNull(
                        a.getIsin(), "Model portfolio allocation missing isin: fund=" + fund),
                    ZERO,
                    todayByIsin,
                    totalSecurities,
                    prices))
        .forEach(result::add);

    return result;
  }

  List<SecurityData> blendTransitionWeights(
      List<SecurityData> securities,
      List<ModelPortfolioAllocation> allocations,
      List<ModelPortfolioAllocation> previousAllocations,
      List<FundPosition> positions,
      TulevaFund fund) {

    if (previousAllocations.isEmpty()) {
      return securities;
    }

    // Membership is decided by carrying weight, not by appearing in the table: a switch leaves the
    // exiting instrument in the model at 0% until it is liquidated, and read by ISIN presence
    // nothing would ever count as removed.
    var currentIsins = weightedIsins(allocations);
    var previousIsins = weightedIsins(previousAllocations);

    var addedIsins = new HashSet<>(currentIsins);
    addedIsins.removeAll(previousIsins);
    var removedIsins = new HashSet<>(previousIsins);
    removedIsins.removeAll(currentIsins);

    if (addedIsins.isEmpty() && removedIsins.isEmpty()) {
      return securities;
    }

    var positionIsins =
        positions.stream()
            .map(FundPosition::getAccountId)
            .filter(Objects::nonNull)
            .collect(Collectors.toSet());

    var knownIsins =
        allocations.stream()
            .map(ModelPortfolioAllocation::getIsin)
            .filter(Objects::nonNull)
            .collect(Collectors.toCollection(HashSet::new));
    previousAllocations.stream()
        .map(ModelPortfolioAllocation::getIsin)
        .filter(Objects::nonNull)
        .forEach(knownIsins::add);
    var unexpectedIsins = new HashSet<>(positionIsins);
    unexpectedIsins.removeAll(knownIsins);

    if (!unexpectedIsins.isEmpty()) {
      log.warn(
          "Unexpected ISINs in portfolio, skipping transition blending: fund={}, unexpected={}",
          fund,
          unexpectedIsins);
      return securities;
    }

    var removedAndHeld = new HashSet<>(removedIsins);
    removedAndHeld.retainAll(positionIsins);

    if (removedAndHeld.isEmpty()) {
      return securities;
    }

    var transitionIsins = new HashSet<>(addedIsins);
    transitionIsins.addAll(removedIsins);

    log.info(
        "Transition blending applied: fund={}, removedAndHeld={}, addedIsins={}",
        fund,
        removedAndHeld,
        addedIsins);

    // The transition legs take their actual weights, so the legs that did not move have to give
    // up exactly that much - a model portfolio weighs 1, and one that weighs more scales the
    // benchmark return up with it and invents a tracking difference out of nothing.
    var transitionWeight =
        securities.stream()
            .filter(s -> transitionIsins.contains(s.isin()))
            .map(SecurityData::actualWeight)
            .reduce(ZERO, BigDecimal::add);
    var settledModelWeight =
        securities.stream()
            .filter(s -> !transitionIsins.contains(s.isin()))
            .map(SecurityData::modelWeight)
            .reduce(ZERO, BigDecimal::add);
    var remaining = BigDecimal.ONE.subtract(transitionWeight);
    if (remaining.signum() < 0 || settledModelWeight.signum() == 0) {
      log.warn(
          "Transition legs leave no room for the rest of the model, blending without rescaling: fund={}, transitionWeight={}, settledModelWeight={}",
          fund,
          transitionWeight,
          settledModelWeight);
      remaining = settledModelWeight;
    }
    var scale =
        settledModelWeight.signum() == 0
            ? BigDecimal.ONE
            : remaining.divide(settledModelWeight, 10, RoundingMode.HALF_UP);

    return securities.stream()
        .map(
            s ->
                transitionIsins.contains(s.isin())
                    ? new SecurityData(
                        s.isin(), s.actualWeight(), s.actualWeight(), s.today(), s.previous())
                    : new SecurityData(
                        s.isin(),
                        s.modelWeight().multiply(scale).setScale(SCALE, RoundingMode.HALF_UP),
                        s.actualWeight(),
                        s.today(),
                        s.previous()))
        .toList();
  }

  private static Set<String> weightedIsins(List<ModelPortfolioAllocation> allocations) {
    return allocations.stream()
        .filter(a -> a.getWeight() != null && a.getWeight().signum() > 0)
        .map(ModelPortfolioAllocation::getIsin)
        .filter(Objects::nonNull)
        .collect(Collectors.toSet());
  }

  private SecurityData buildOneSecurityData(
      String isin,
      BigDecimal modelWeight,
      Map<String, FundPosition> todayByIsin,
      BigDecimal totalSecurities,
      Function<String, PricePair> prices) {

    var pair = prices.apply(isin);
    var today = pair.today();
    var previous = pair.previous();

    var todayPos = todayByIsin.get(isin);
    var todayMarketValue = todayPos != null ? todayPos.getMarketValue() : null;
    var actualMarketValue = todayMarketValue != null ? todayMarketValue : ZERO;
    var actualWeight =
        totalSecurities.signum() != 0
            ? actualMarketValue.divide(totalSecurities, 6, RoundingMode.HALF_UP)
            : ZERO;

    return new SecurityData(isin, modelWeight, actualWeight, today, previous);
  }

  BodHoldings buildBodHoldings(
      TulevaFund fund,
      LocalDate checkDate,
      LocalDate previousDate,
      Map<String, BigDecimal> openingWeights) {
    var valuations = holdingPrices.ofOpeningHoldings(fund, previousDate, checkDate);
    var holdings = new ArrayList<TrackingDifferenceCalculator.BodHolding>();
    var unmatchedExits = new ArrayList<UnmatchedExit>();
    openingWeights.forEach(
        (isin, weight) -> {
          switch (valuations.apply(isin)) {
            case PricePair pair ->
                holdings.add(
                    new TrackingDifferenceCalculator.BodHolding(
                        isin, weight, pair.today(), pair.previous()));
            case UnmatchedExit exit -> unmatchedExits.add(exit);
          }
        });
    if (!unmatchedExits.isEmpty()) {
      return new BodHoldings(null, List.copyOf(unmatchedExits));
    }
    var missingPrices =
        holdings.stream()
            .filter(SecurityDataBuilder::lacksAUsablePricePair)
            .map(TrackingDifferenceCalculator.BodHolding::isin)
            .toList();
    if (!missingPrices.isEmpty()) {
      log.warn(
          "Missing begin-of-day prices for NAV residual, skipping gate: fund={}, checkDate={}, anchorDate={}, missingIsins={}",
          fund,
          checkDate,
          previousDate,
          missingPrices);
      return BodHoldings.unavailable();
    }
    return new BodHoldings(List.copyOf(holdings), List.of());
  }

  private static boolean lacksAUsablePricePair(TrackingDifferenceCalculator.BodHolding holding) {
    return holding.today().price() == null
        || holding.previous().price() == null
        || holding.previous().price().signum() == 0;
  }

  static BigDecimal totalMarketValue(List<FundPosition> positions) {
    return positions.stream()
        .map(FundPosition::getMarketValue)
        .filter(Objects::nonNull)
        .reduce(ZERO, BigDecimal::add);
  }

  static boolean isStaleDate(PriceSnapshot snapshot, LocalDate expectedDate) {
    return snapshot.date() != null && !snapshot.date().equals(expectedDate);
  }
}
