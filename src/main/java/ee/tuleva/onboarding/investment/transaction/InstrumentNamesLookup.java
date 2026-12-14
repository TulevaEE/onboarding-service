package ee.tuleva.onboarding.investment.transaction;

import static java.util.Comparator.comparing;
import static java.util.stream.Collectors.toMap;

import ee.tuleva.onboarding.instrument.InstrumentReference;
import ee.tuleva.onboarding.instrument.InstrumentReferenceRepository;
import ee.tuleva.onboarding.investment.portfolio.ModelPortfolioAllocation;
import ee.tuleva.onboarding.investment.portfolio.ModelPortfolioAllocationRepository;
import ee.tuleva.onboarding.tulevafund.TulevaFund;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Function;
import java.util.stream.Stream;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
class InstrumentNamesLookup {

  private static final Comparator<ModelPortfolioAllocation> NEWEST_FIRST =
      comparing(ModelPortfolioAllocation::getEffectiveDate)
          .thenComparing(ModelPortfolioAllocation::getId)
          .reversed();

  private final ModelPortfolioAllocationRepository modelPortfolioAllocationRepository;
  private final InstrumentReferenceRepository instruments;

  InstrumentNames theDaysNames(
      List<TransactionBatch> batches, List<String> tradedIsins, LocalDate tradeDate) {
    return batches.stream()
        .map(batch -> instrumentNamesOf(batch.getFund(), tradedIsins, tradeDate))
        .reduce(InstrumentNames.NONE, InstrumentNames::orElse);
  }

  private InstrumentNames instrumentNamesOf(
      TulevaFund fund, List<String> tradedIsins, LocalDate tradeDate) {
    List<ModelPortfolioAllocation> currentAllocations =
        modelPortfolioAllocationRepository.findLatestByFundAsOf(fund, tradeDate);
    List<ModelPortfolioAllocation> previousAllocations =
        modelPortfolioAllocationRepository.findPreviousByFundAsOf(fund, tradeDate);
    var mergedAllocations = new ArrayList<>(previousAllocations);
    mergedAllocations.addAll(currentAllocations);
    List<String> isins =
        Stream.concat(
                mergedAllocations.stream().map(ModelPortfolioAllocation::getIsin),
                tradedIsins.stream())
            .filter(Objects::nonNull)
            .distinct()
            .toList();
    List<ModelPortfolioAllocation> newestFirst =
        isins.isEmpty()
            ? List.of()
            : modelPortfolioAllocationRepository
                .findByIsinInAndEffectiveDateLessThanEqual(isins, tradeDate)
                .stream()
                .sorted(NEWEST_FIRST)
                .toList();
    return new InstrumentNames(
        displayNames(isins),
        named(
            isins,
            lookupMap(mergedAllocations, ModelPortfolioAllocation::getTicker),
            newestFirst,
            ModelPortfolioAllocation::getTicker,
            InstrumentReference::getRic),
        named(
            isins,
            lookupMap(mergedAllocations, ModelPortfolioAllocation::getBbgTicker),
            newestFirst,
            ModelPortfolioAllocation::getBbgTicker,
            InstrumentReference::getBloombergTicker));
  }

  private Map<String, String> displayNames(List<String> isins) {
    Map<String, String> names = new LinkedHashMap<>();
    isins.forEach(
        isin ->
            instruments
                .findByIsin(isin)
                .map(InstrumentReference::getDisplayName)
                .ifPresent(name -> names.put(isin, name)));
    return Map.copyOf(names);
  }

  private Map<String, String> named(
      List<String> isins,
      Map<String, String> fromTheseVersions,
      List<ModelPortfolioAllocation> newestFirst,
      Function<ModelPortfolioAllocation, @Nullable String> fromAModelRow,
      Function<InstrumentReference, @Nullable String> fromTheInstrument) {
    Map<String, String> names = new LinkedHashMap<>();
    isins.forEach(
        isin ->
            Optional.ofNullable(fromTheseVersions.get(isin))
                .or(() -> newestStoredOn(newestFirst, isin, fromAModelRow))
                .or(() -> instruments.findByIsin(isin).map(fromTheInstrument))
                .ifPresent(name -> names.put(isin, name)));
    return Map.copyOf(names);
  }

  private static Optional<String> newestStoredOn(
      List<ModelPortfolioAllocation> newestFirst,
      String isin,
      Function<ModelPortfolioAllocation, @Nullable String> value) {
    return newestFirst.stream()
        .filter(allocation -> isin.equals(allocation.getIsin()))
        .map(value)
        .filter(Objects::nonNull)
        .findFirst();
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
      Map<String, String> displayNames, Map<String, String> rics, Map<String, String> bbgTickers) {

    static final InstrumentNames NONE = new InstrumentNames(Map.of(), Map.of(), Map.of());

    InstrumentNames orElse(InstrumentNames other) {
      return new InstrumentNames(
          firstWins(displayNames, other.displayNames),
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
