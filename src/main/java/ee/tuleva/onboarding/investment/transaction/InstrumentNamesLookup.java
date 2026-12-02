package ee.tuleva.onboarding.investment.transaction;

import static java.util.stream.Collectors.toMap;

import ee.tuleva.onboarding.investment.portfolio.ModelPortfolioAllocation;
import ee.tuleva.onboarding.investment.portfolio.ModelPortfolioAllocationRepository;
import ee.tuleva.onboarding.tulevafund.TulevaFund;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
class InstrumentNamesLookup {

  private final ModelPortfolioAllocationRepository modelPortfolioAllocationRepository;

  InstrumentNames theDaysNames(List<TransactionBatch> batches, LocalDate tradeDate) {
    return batches.stream()
        .map(batch -> instrumentNamesOf(batch.getFund(), tradeDate))
        .reduce(InstrumentNames.NONE, InstrumentNames::orElse);
  }

  private InstrumentNames instrumentNamesOf(TulevaFund fund, LocalDate tradeDate) {
    List<ModelPortfolioAllocation> currentAllocations =
        modelPortfolioAllocationRepository.findLatestByFundAsOf(fund, tradeDate);
    List<ModelPortfolioAllocation> previousAllocations =
        modelPortfolioAllocationRepository.findPreviousByFundAsOf(fund, tradeDate);
    var mergedAllocations = new ArrayList<>(previousAllocations);
    mergedAllocations.addAll(currentAllocations);
    return new InstrumentNames(
        lookupMap(mergedAllocations, ModelPortfolioAllocation::getLabel),
        lookupMap(mergedAllocations, ModelPortfolioAllocation::getTicker),
        lookupMap(mergedAllocations, ModelPortfolioAllocation::getBbgTicker));
  }

  private static Map<String, String> lookupMap(
      List<ModelPortfolioAllocation> allocations,
      Function<ModelPortfolioAllocation, @Nullable String> valueExtractor) {
    return allocations.stream()
        .filter(
            allocation -> allocation.getIsin() != null && valueExtractor.apply(allocation) != null)
        .collect(toMap(ModelPortfolioAllocation::getIsin, valueExtractor, (a, b) -> b));
  }

  record InstrumentNames(
      Map<String, String> labels, Map<String, String> rics, Map<String, String> bbgTickers) {

    static final InstrumentNames NONE = new InstrumentNames(Map.of(), Map.of(), Map.of());

    InstrumentNames orElse(InstrumentNames other) {
      return new InstrumentNames(
          firstWins(labels, other.labels),
          firstWins(rics, other.rics),
          firstWins(bbgTickers, other.bbgTickers));
    }

    private static Map<String, String> firstWins(
        Map<String, String> first, Map<String, String> second) {
      Map<String, String> merged = new LinkedHashMap<>(second);
      merged.putAll(first);
      return Map.copyOf(merged);
    }
  }
}
