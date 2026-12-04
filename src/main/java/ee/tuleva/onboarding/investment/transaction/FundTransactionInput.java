package ee.tuleva.onboarding.investment.transaction;

import static java.math.BigDecimal.ZERO;
import static java.math.RoundingMode.HALF_UP;
import static java.util.function.Function.identity;
import static java.util.stream.Collectors.toSet;

import ee.tuleva.onboarding.tulevafund.TulevaFund;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Stream;
import org.jspecify.annotations.Nullable;

public record FundTransactionInput(
    TulevaFund fund,
    List<PositionSnapshot> positions,
    List<PositionSnapshot> excludedPositions,
    List<ModelWeight> modelWeights,
    BigDecimal grossPortfolioValue,
    BigDecimal cashBuffer,
    BigDecimal liabilities,
    BigDecimal receivables,
    BigDecimal freeCash,
    BigDecimal minTransactionThreshold,
    Map<String, PositionLimitSnapshot> positionLimits,
    Set<String> fastSellIsins,
    Map<String, InstrumentType> instrumentTypes,
    Map<String, OrderVenue> orderVenues,
    @Nullable LiabilityBreakdown liabilityBreakdown,
    @Nullable BigDecimal reportCash,
    @Nullable BigDecimal appliedCash,
    @Nullable BigDecimal ledgerCash,
    @Nullable LocalDate positionDate,
    @Nullable LocalDate modelEffectiveDate,
    List<CalculationWarning> inputWarnings,
    @Nullable CashSection cashSection,
    Map<String, SellableUnits> sellableUnits,
    PositionAdjustments positionAdjustments) {

  public static FundTransactionInputBuilder builder() {
    return new FundTransactionInputBuilder();
  }

  public FundTransactionInput excluding(Set<String> isins) {
    if (isins.isEmpty()) {
      return this;
    }
    requireInFund(isins, "Excluded instrument");
    requireNoNegativeModelWeights();
    List<ModelWeight> remainingWeights =
        modelWeights.stream().filter(weight -> !isins.contains(weight.isin())).toList();
    return new FundTransactionInput(
        fund,
        positions.stream().filter(position -> !isExcluded(position, isins)).toList(),
        setAside(isins),
        spreadExcludedWeight(remainingWeights, isins),
        grossPortfolioValue,
        cashBuffer,
        liabilities,
        receivables,
        freeCash,
        minTransactionThreshold,
        positionLimits,
        fastSellIsins,
        instrumentTypes,
        orderVenues,
        liabilityBreakdown,
        reportCash,
        appliedCash,
        ledgerCash,
        positionDate,
        modelEffectiveDate,
        inputWarnings,
        cashSection,
        sellableUnits,
        positionAdjustments);
  }

  public FundTransactionInput withVenueOverrides(List<VenueOverride> overrides) {
    if (overrides.isEmpty()) {
      return this;
    }
    Set<String> isins = overrides.stream().map(VenueOverride::isin).collect(toSet());
    if (isins.size() != overrides.size()) {
      throw new IllegalArgumentException(
          "Venue override names an instrument more than once: fund=%s, overrides=%s"
              .formatted(fund.name(), overrides));
    }
    requireInFund(isins, "Venue override");
    requireNoIndexFunds(isins);
    Map<String, OrderVenue> venues = new HashMap<>(orderVenues);
    overrides.forEach(override -> venues.put(override.isin(), override.venue()));
    return new FundTransactionInput(
        fund,
        positions,
        excludedPositions,
        modelWeights,
        grossPortfolioValue,
        cashBuffer,
        liabilities,
        receivables,
        freeCash,
        minTransactionThreshold,
        positionLimits,
        fastSellIsins,
        instrumentTypes,
        Map.copyOf(venues),
        liabilityBreakdown,
        reportCash,
        appliedCash,
        ledgerCash,
        positionDate,
        modelEffectiveDate,
        inputWarnings,
        cashSection,
        sellableUnits,
        positionAdjustments);
  }

  private void requireNoIndexFunds(Set<String> isins) {
    List<String> indexFunds =
        isins.stream()
            .filter(isin -> instrumentTypes.get(isin) == InstrumentType.FUND)
            .sorted()
            .toList();
    if (!indexFunds.isEmpty()) {
      throw new IllegalArgumentException(
          "Index funds always go through SEB, their venue cannot be overridden: fund=%s, isins=%s"
              .formatted(fund.name(), indexFunds));
    }
  }

  private List<PositionSnapshot> setAside(Set<String> isins) {
    Set<String> heldIsins =
        positions.stream().map(PositionSnapshot::isin).filter(Objects::nonNull).collect(toSet());
    return Stream.of(
            excludedPositions.stream(),
            positions.stream().filter(position -> isExcluded(position, isins)),
            isins.stream()
                .filter(isin -> !heldIsins.contains(isin))
                .sorted()
                .map(isin -> new PositionSnapshot(isin, ZERO)))
        .flatMap(identity())
        .toList();
  }

  public BigDecimal excludedMarketValue() {
    return excludedPositions.stream()
        .map(PositionSnapshot::marketValue)
        .reduce(ZERO, BigDecimal::add);
  }

  private void requireInFund(Set<String> isins, String named) {
    Set<String> fundIsins =
        Stream.concat(
                positions.stream().map(PositionSnapshot::isin),
                modelWeights.stream().map(ModelWeight::isin))
            .filter(Objects::nonNull)
            .collect(toSet());
    List<String> unknown =
        isins.stream().filter(isin -> !fundIsins.contains(isin)).sorted().toList();
    if (!unknown.isEmpty()) {
      throw new IllegalArgumentException(
          "%s names an instrument neither held nor in the model portfolio: fund=%s, isins=%s"
              .formatted(named, fund.name(), unknown));
    }
  }

  public void requireNoNegativeModelWeights() {
    modelWeights.stream()
        .filter(weight -> weight.weight().signum() < 0)
        .findFirst()
        .ifPresent(
            weight -> {
              throw new IllegalArgumentException(
                  "Model weight cannot be negative: fund=%s, isin=%s, weight=%s"
                      .formatted(fund.name(), weight.isin(), weight.weight().toPlainString()));
            });
  }

  private List<ModelWeight> spreadExcludedWeight(
      List<ModelWeight> remainingWeights, Set<String> isins) {
    if (remainingWeights.size() == modelWeights.size()) {
      return modelWeights;
    }
    BigDecimal totalWeight = sumOfWeights(modelWeights);
    BigDecimal remainingWeight = sumOfWeights(remainingWeights);
    if (remainingWeight.signum() <= 0) {
      throw new IllegalArgumentException(
          "No instrument with a model weight is left to trade: fund=%s, excludeIsins=%s"
              .formatted(fund.name(), isins.stream().sorted().toList()));
    }
    return remainingWeights.stream()
        .map(
            weight ->
                new ModelWeight(
                    weight.isin(),
                    weight.weight().multiply(totalWeight).divide(remainingWeight, 10, HALF_UP)))
        .toList();
  }

  private static boolean isExcluded(PositionSnapshot position, Set<String> isins) {
    return position.isin() != null && isins.contains(position.isin());
  }

  private static BigDecimal sumOfWeights(List<ModelWeight> weights) {
    return weights.stream().map(ModelWeight::weight).reduce(ZERO, BigDecimal::add);
  }

  public static class FundTransactionInputBuilder {
    private @Nullable TulevaFund fund;
    private @Nullable List<PositionSnapshot> positions;
    private List<PositionSnapshot> excludedPositions = List.of();
    private @Nullable List<ModelWeight> modelWeights;
    private @Nullable BigDecimal grossPortfolioValue;
    private @Nullable BigDecimal cashBuffer;
    private @Nullable BigDecimal liabilities;
    private BigDecimal receivables = ZERO;
    private @Nullable BigDecimal freeCash;
    private @Nullable BigDecimal minTransactionThreshold;
    private Map<String, PositionLimitSnapshot> positionLimits = Map.of();
    private Set<String> fastSellIsins = Set.of();
    private Map<String, InstrumentType> instrumentTypes = Map.of();
    private Map<String, OrderVenue> orderVenues = Map.of();
    private @Nullable LiabilityBreakdown liabilityBreakdown;
    private @Nullable BigDecimal reportCash;
    private @Nullable BigDecimal appliedCash;
    private @Nullable BigDecimal ledgerCash;
    private @Nullable LocalDate positionDate;
    private @Nullable LocalDate modelEffectiveDate;
    private List<CalculationWarning> inputWarnings = List.of();
    private @Nullable CashSection cashSection;
    private Map<String, SellableUnits> sellableUnits = Map.of();
    private PositionAdjustments positionAdjustments = PositionAdjustments.NONE;

    public FundTransactionInputBuilder fund(TulevaFund fund) {
      this.fund = fund;
      return this;
    }

    public FundTransactionInputBuilder positions(List<PositionSnapshot> positions) {
      this.positions = positions;
      return this;
    }

    public FundTransactionInputBuilder excludedPositions(List<PositionSnapshot> excludedPositions) {
      this.excludedPositions = excludedPositions;
      return this;
    }

    public FundTransactionInputBuilder modelWeights(List<ModelWeight> modelWeights) {
      this.modelWeights = modelWeights;
      return this;
    }

    public FundTransactionInputBuilder grossPortfolioValue(BigDecimal grossPortfolioValue) {
      this.grossPortfolioValue = grossPortfolioValue;
      return this;
    }

    public FundTransactionInputBuilder cashBuffer(BigDecimal cashBuffer) {
      this.cashBuffer = cashBuffer;
      return this;
    }

    public FundTransactionInputBuilder liabilities(BigDecimal liabilities) {
      this.liabilities = liabilities;
      return this;
    }

    public FundTransactionInputBuilder receivables(BigDecimal receivables) {
      this.receivables = receivables;
      return this;
    }

    public FundTransactionInputBuilder freeCash(BigDecimal freeCash) {
      this.freeCash = freeCash;
      return this;
    }

    public FundTransactionInputBuilder minTransactionThreshold(BigDecimal minTransactionThreshold) {
      this.minTransactionThreshold = minTransactionThreshold;
      return this;
    }

    public FundTransactionInputBuilder positionLimits(
        Map<String, PositionLimitSnapshot> positionLimits) {
      this.positionLimits = positionLimits;
      return this;
    }

    public FundTransactionInputBuilder fastSellIsins(Set<String> fastSellIsins) {
      this.fastSellIsins = fastSellIsins;
      return this;
    }

    public FundTransactionInputBuilder instrumentTypes(
        Map<String, InstrumentType> instrumentTypes) {
      this.instrumentTypes = instrumentTypes;
      return this;
    }

    public FundTransactionInputBuilder orderVenues(Map<String, OrderVenue> orderVenues) {
      this.orderVenues = orderVenues;
      return this;
    }

    public FundTransactionInputBuilder liabilityBreakdown(
        @Nullable LiabilityBreakdown liabilityBreakdown) {
      this.liabilityBreakdown = liabilityBreakdown;
      return this;
    }

    public FundTransactionInputBuilder reportCash(@Nullable BigDecimal reportCash) {
      this.reportCash = reportCash;
      return this;
    }

    public FundTransactionInputBuilder appliedCash(@Nullable BigDecimal appliedCash) {
      this.appliedCash = appliedCash;
      return this;
    }

    public FundTransactionInputBuilder ledgerCash(@Nullable BigDecimal ledgerCash) {
      this.ledgerCash = ledgerCash;
      return this;
    }

    public FundTransactionInputBuilder positionDate(@Nullable LocalDate positionDate) {
      this.positionDate = positionDate;
      return this;
    }

    public FundTransactionInputBuilder modelEffectiveDate(@Nullable LocalDate modelEffectiveDate) {
      this.modelEffectiveDate = modelEffectiveDate;
      return this;
    }

    public FundTransactionInputBuilder sellableUnits(Map<String, SellableUnits> sellableUnits) {
      this.sellableUnits = sellableUnits;
      return this;
    }

    public FundTransactionInputBuilder positionAdjustments(
        PositionAdjustments positionAdjustments) {
      this.positionAdjustments = positionAdjustments;
      return this;
    }

    public FundTransactionInputBuilder cashSection(@Nullable CashSection cashSection) {
      this.cashSection = cashSection;
      return this;
    }

    public FundTransactionInputBuilder inputWarnings(List<CalculationWarning> inputWarnings) {
      this.inputWarnings = inputWarnings;
      return this;
    }

    public FundTransactionInput build() {
      return new FundTransactionInput(
          requireField(fund, "fund"),
          requireField(positions, "positions"),
          excludedPositions,
          requireField(modelWeights, "modelWeights"),
          requireField(grossPortfolioValue, "grossPortfolioValue"),
          requireField(cashBuffer, "cashBuffer"),
          requireField(liabilities, "liabilities"),
          receivables,
          requireField(freeCash, "freeCash"),
          requireField(minTransactionThreshold, "minTransactionThreshold"),
          positionLimits,
          fastSellIsins,
          instrumentTypes,
          orderVenues,
          liabilityBreakdown,
          reportCash,
          appliedCash,
          ledgerCash,
          positionDate,
          modelEffectiveDate,
          inputWarnings,
          cashSection,
          sellableUnits,
          positionAdjustments);
    }
  }

  private static <T> T requireField(@Nullable T value, String fieldName) {
    if (value == null) {
      throw new IllegalStateException("Missing required field: field=" + fieldName);
    }
    return value;
  }
}
