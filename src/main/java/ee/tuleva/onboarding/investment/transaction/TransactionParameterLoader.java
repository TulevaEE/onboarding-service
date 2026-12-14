package ee.tuleva.onboarding.investment.transaction;

import static java.math.BigDecimal.ONE;
import static java.math.BigDecimal.ZERO;

import ee.tuleva.onboarding.investment.portfolio.FundLimit;
import ee.tuleva.onboarding.investment.portfolio.FundLimitRepository;
import ee.tuleva.onboarding.investment.portfolio.ModelPortfolioAllocation;
import ee.tuleva.onboarding.investment.portfolio.ModelPortfolioAllocationRepository;
import ee.tuleva.onboarding.investment.portfolio.PositionLimit;
import ee.tuleva.onboarding.investment.portfolio.PositionLimitRepository;
import ee.tuleva.onboarding.tulevafund.TulevaFund;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
@NullMarked
class TransactionParameterLoader {

  private static final BigDecimal MODEL_WEIGHT_SUM_TOLERANCE = new BigDecimal("0.0001");

  private final ModelPortfolioAllocationRepository modelPortfolioAllocationRepository;
  private final FundLimitRepository fundLimitRepository;
  private final PositionLimitRepository positionLimitRepository;
  private final InstrumentTradingSettings instrumentTradingSettings;

  TransactionParameters load(TulevaFund fund, LocalDate asOfDate, Collection<String> heldIsins) {
    List<ModelPortfolioAllocation> allocations = getModelAllocations(fund, asOfDate);
    List<ModelPortfolioAllocation> previousAllocations = getPreviousAllocations(fund, asOfDate);
    List<ModelWeight> modelWeights = toModelWeights(allocations);
    assertModelWeightsSumToOne(fund, modelWeights);
    LocalDate modelEffectiveDate = getModelEffectiveDate(allocations);
    FundLimit limit = getFundLimit(fund, asOfDate);
    BigDecimal cashBuffer = required(fund, limit.getReserveSoft(), "reserveSoft");
    BigDecimal minTransaction = required(fund, limit.getMinTransaction(), "minTransaction");
    Map<String, PositionLimitSnapshot> positionLimits = getPositionLimits(fund, asOfDate);
    requireAHardLimitForEveryWeightedInstrument(fund, asOfDate, modelWeights, positionLimits);
    var tradingSettings =
        instrumentTradingSettings.of(
            isinsOf(allocations, previousAllocations), heldIsins, asOfDate);
    return new TransactionParameters(
        modelWeights,
        modelEffectiveDate,
        cashBuffer,
        limit.getReserveHard(),
        minTransaction,
        positionLimits,
        tradingSettings.fastSell(),
        tradingSettings.types(),
        tradingSettings.venues());
  }

  private List<ModelPortfolioAllocation> getModelAllocations(TulevaFund fund, LocalDate asOfDate) {
    return modelPortfolioAllocationRepository.findLatestByFundAsOf(fund, asOfDate).stream()
        .filter(allocation -> allocation.getIsin() != null)
        .toList();
  }

  private List<ModelPortfolioAllocation> getPreviousAllocations(
      TulevaFund fund, LocalDate asOfDate) {
    return modelPortfolioAllocationRepository.findPreviousByFundAsOf(fund, asOfDate).stream()
        .filter(a -> a.getIsin() != null)
        .toList();
  }

  private List<ModelWeight> toModelWeights(List<ModelPortfolioAllocation> allocations) {
    return allocations.stream()
        .map(
            allocation ->
                new ModelWeight(
                    Objects.requireNonNull(
                        allocation.getIsin(), "Missing isin: allocationId=" + allocation.getId()),
                    allocation.getWeight()))
        .toList();
  }

  private void assertModelWeightsSumToOne(TulevaFund fund, List<ModelWeight> modelWeights) {
    if (modelWeights.isEmpty()) {
      return;
    }
    BigDecimal totalWeight =
        modelWeights.stream().map(ModelWeight::weight).reduce(ZERO, BigDecimal::add);
    if (totalWeight.subtract(ONE).abs().compareTo(MODEL_WEIGHT_SUM_TOLERANCE) > 0) {
      throw new IllegalStateException(
          "Model weights do not sum to 1: fund=" + fund + ", sum=" + totalWeight.toPlainString());
    }
  }

  private static void requireAHardLimitForEveryWeightedInstrument(
      TulevaFund fund,
      LocalDate asOfDate,
      List<ModelWeight> modelWeights,
      Map<String, PositionLimitSnapshot> positionLimits) {
    List<String> uncapped =
        modelWeights.stream()
            .filter(weight -> weight.weight().signum() > 0)
            .map(ModelWeight::isin)
            .filter(isin -> !positionLimits.containsKey(isin))
            .sorted()
            .toList();
    if (!uncapped.isEmpty()) {
      throw new TransactionBatchRefusedException(
          ("Model instrument has no hard limit in force, store its position limit first:"
                  + " fund=%s, asOfDate=%s, isins=%s")
              .formatted(fund.name(), asOfDate, uncapped));
    }
  }

  @Nullable
  private static LocalDate getModelEffectiveDate(List<ModelPortfolioAllocation> allocations) {
    return allocations.stream()
        .map(ModelPortfolioAllocation::getEffectiveDate)
        .filter(Objects::nonNull)
        .findFirst()
        .orElse(null);
  }

  private FundLimit getFundLimit(TulevaFund fund, LocalDate asOfDate) {
    return fundLimitRepository
        .findLatestByFundAsOf(fund, asOfDate)
        .orElseThrow(() -> new IllegalStateException("No fund limit found: fund=" + fund));
  }

  private static BigDecimal required(
      TulevaFund fund, @Nullable BigDecimal value, String fieldName) {
    if (value == null) {
      throw new IllegalStateException(
          "Fund limit field is missing: fund=" + fund + ", field=" + fieldName);
    }
    return value;
  }

  private Map<String, PositionLimitSnapshot> getPositionLimits(
      TulevaFund fund, LocalDate asOfDate) {
    return positionLimitRepository.findLatestByFundAsOf(fund, asOfDate).stream()
        .collect(
            Collectors.toMap(
                PositionLimit::getIsin,
                limit ->
                    new PositionLimitSnapshot(
                        weightOf(limit.getSoftLimitPercent()),
                        weightOf(limit.getHardLimitPercent())),
                (a, b) -> b));
  }

  private static BigDecimal weightOf(BigDecimal percent) {
    return percent.movePointLeft(2);
  }

  private static List<String> isinsOf(
      List<ModelPortfolioAllocation> current, List<ModelPortfolioAllocation> previous) {
    return Stream.concat(current.stream(), previous.stream())
        .map(ModelPortfolioAllocation::getIsin)
        .filter(Objects::nonNull)
        .distinct()
        .toList();
  }
}
