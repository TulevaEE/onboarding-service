package ee.tuleva.onboarding.investment.officialvalues;

import static ee.tuleva.onboarding.investment.officialvalues.OfficialValuesCheck.ReasonCode.DATABASE_HOLDS_ANOTHER_VALUE_FOR_THIS_DATE;
import static ee.tuleva.onboarding.investment.officialvalues.OfficialValuesCheck.ReasonCode.INSTRUMENT_WITHOUT_TRADING_TYPE;
import static ee.tuleva.onboarding.investment.officialvalues.OfficialValuesCheck.ReasonCode.NEGATIVE_MODEL_WEIGHT;
import static ee.tuleva.onboarding.investment.officialvalues.OfficialValuesCheck.ReasonCode.WEIGHTS_DO_NOT_SUM_TO_ONE;
import static ee.tuleva.onboarding.investment.officialvalues.OfficialValuesCheck.ValueField.EFFECTIVE_DATE;
import static ee.tuleva.onboarding.investment.officialvalues.OfficialValuesCheck.ValueField.WEIGHT_PERCENT;
import static ee.tuleva.onboarding.investment.officialvalues.ValueComparison.IN_FUND_ISIN_AND_FIELD_ORDER;
import static ee.tuleva.onboarding.investment.officialvalues.ValueComparison.asStored;
import static ee.tuleva.onboarding.investment.officialvalues.ValueComparison.asWritten;
import static java.math.BigDecimal.ZERO;
import static java.util.function.Function.identity;
import static java.util.stream.Collectors.toMap;

import ee.tuleva.onboarding.instrument.InstrumentReferenceRepository;
import ee.tuleva.onboarding.investment.officialvalues.OfficialValuesCheck.Difference;
import ee.tuleva.onboarding.investment.officialvalues.OfficialValuesCheck.Outcome;
import ee.tuleva.onboarding.investment.officialvalues.OfficialValuesCheck.Reason;
import ee.tuleva.onboarding.investment.portfolio.ModelPortfolioAllocation;
import ee.tuleva.onboarding.investment.portfolio.ModelPortfolioAllocationRepository;
import ee.tuleva.onboarding.investment.transaction.InstrumentTradingSettings;
import ee.tuleva.onboarding.tulevafund.TulevaFund;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.TreeSet;
import java.util.stream.Stream;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
class ModelPortfolioValues {

  static final BigDecimal WHOLE_PORTFOLIO_PERCENT = new BigDecimal("100");
  static final BigDecimal TRADE_PREP_WEIGHT_SUM_TOLERANCE_PERCENT = new BigDecimal("0.01");

  private final ModelPortfolioAllocationRepository allocations;
  private final InstrumentReferenceRepository instruments;
  private final HardLimitGate hardLimitGate;
  private final InstrumentTradingSettings tradingSettings;

  Outcome check(OfficialValuesCheckRequest request, CheckMoment moment) {
    var read = DocumentRows.read(request.rows(), DocumentAllocation::of);
    if (!read.isReadable()) {
      return new Outcome(read.reasons(), List.of());
    }
    var rows = read.values();
    var comparisons =
        Arrays.stream(TulevaFund.values())
            .map(fund -> compared(fund, rows, request.requireEffectiveFrom()))
            .toList();
    var gate = hardLimitGate.check(rows, moment);
    var reasons =
        Stream.of(
                DocumentRows.shapeReasons(rows),
                DocumentRows.isinsNotIn(instruments, rows),
                instrumentsWithoutATradingType(rows),
                negativeWeights(rows),
                weightsNotSummingToOne(rows),
                comparisons.stream().flatMap(Comparison::overwrite),
                gate.reasons().stream())
            .flatMap(identity())
            .toList();
    var differences =
        Stream.concat(
                comparisons.stream().flatMap(Comparison::differences), gate.differences().stream())
            .sorted(IN_FUND_ISIN_AND_FIELD_ORDER)
            .toList();
    return new Outcome(reasons, differences);
  }

  private Comparison compared(
      TulevaFund fund, List<DocumentAllocation> rows, LocalDate versionEffectiveFrom) {
    var inDocument = rows.stream().filter(row -> row.fund() == fund).toList();
    var documentDate =
        inDocument.stream().map(DocumentAllocation::effectiveDate).min(LocalDate::compareTo);
    var inForce = allocations.findLatestByFundAsOf(fund, documentDate.orElse(versionEffectiveFrom));
    return new Comparison(fund, documentDate.orElse(null), inDocument, inForce);
  }

  private Stream<Reason> instrumentsWithoutATradingType(List<DocumentAllocation> rows) {
    return rows.stream()
        .filter(row -> instruments.findByIsin(row.isin()).isPresent())
        .filter(row -> tradingSettings.knownTypeOf(row.isin()).isEmpty())
        .map(row -> new Reason(INSTRUMENT_WITHOUT_TRADING_TYPE, row.fund(), row.isin()));
  }

  private static Stream<Reason> negativeWeights(List<DocumentAllocation> rows) {
    return rows.stream()
        .filter(row -> row.weightPercent().signum() < 0)
        .map(
            row ->
                new Reason(
                    NEGATIVE_MODEL_WEIGHT,
                    row.fund(),
                    row.isin(),
                    row.weightPercent().toPlainString()));
  }

  private static Stream<Reason> weightsNotSummingToOne(List<DocumentAllocation> rows) {
    return DocumentRows.byFund(rows).entrySet().stream()
        .map(
            entry ->
                Map.entry(
                    entry.getKey(),
                    entry.getValue().stream()
                        .map(DocumentAllocation::weightPercent)
                        .reduce(ZERO, BigDecimal::add)))
        .filter(
            sum ->
                sum.getValue()
                        .subtract(WHOLE_PORTFOLIO_PERCENT)
                        .abs()
                        .compareTo(TRADE_PREP_WEIGHT_SUM_TOLERANCE_PERCENT)
                    > 0)
        .map(
            sum ->
                new Reason(
                    WEIGHTS_DO_NOT_SUM_TO_ONE, sum.getKey(), null, sum.getValue().toPlainString()));
  }

  private record Comparison(
      TulevaFund fund,
      @Nullable LocalDate documentDate,
      List<DocumentAllocation> inDocument,
      List<ModelPortfolioAllocation> inForce) {

    Stream<Difference> differences() {
      return Stream.concat(effectiveDateDifference().stream(), weightDifferences());
    }

    private Optional<Difference> effectiveDateDifference() {
      if (documentDate == null || inForce.isEmpty()) {
        return Optional.empty();
      }
      var inForceDate = inForce.getFirst().getEffectiveDate();
      return documentDate.equals(inForceDate)
          ? Optional.empty()
          : Optional.of(
              new Difference(
                  fund, null, EFFECTIVE_DATE, documentDate.toString(), inForceDate.toString()));
    }

    private Stream<Difference> weightDifferences() {
      var documentWeights =
          inDocument.stream()
              .filter(row -> row.weightPercent().signum() != 0)
              .collect(
                  toMap(
                      DocumentAllocation::isin,
                      DocumentAllocation::weightPercent,
                      (first, second) -> first));
      var inForceWeights =
          inForce.stream()
              .filter(allocation -> allocation.getIsin() != null)
              .filter(allocation -> allocation.getWeight().signum() != 0)
              .collect(
                  toMap(
                      allocation -> requireIsin(allocation),
                      allocation -> allocation.getWeight().movePointRight(2),
                      BigDecimal::add));
      var isins = new TreeSet<>(documentWeights.keySet());
      isins.addAll(inForceWeights.keySet());
      return isins.stream()
          .flatMap(
              isin ->
                  weightDifference(isin, documentWeights.get(isin), inForceWeights.get(isin))
                      .stream());
    }

    private Optional<Difference> weightDifference(
        String isin, @Nullable BigDecimal inDocument, @Nullable BigDecimal inDatabase) {
      if (inDocument != null
          && inDatabase != null
          && inDatabase.subtract(inDocument).abs().compareTo(roundingOf(inDocument)) <= 0) {
        return Optional.empty();
      }
      return Optional.of(
          new Difference(fund, isin, WEIGHT_PERCENT, asWritten(inDocument), asStored(inDatabase)));
    }

    private static BigDecimal roundingOf(BigDecimal asWritten) {
      return new BigDecimal("0.5").movePointLeft(asWritten.scale());
    }

    private static String requireIsin(ModelPortfolioAllocation allocation) {
      String isin = allocation.getIsin();
      if (isin == null) {
        throw new IllegalStateException("Allocation without an ISIN: id=" + allocation.getId());
      }
      return isin;
    }

    Stream<Reason> overwrite() {
      if (documentDate == null
          || inForce.isEmpty()
          || !documentDate.equals(inForce.getFirst().getEffectiveDate())
          || nonZeroWeightsOf(inDocument.stream().map(row -> Map.entry(row.isin(), row.weight())))
              .equals(
                  nonZeroWeightsOf(
                      inForce.stream()
                          .filter(stored -> stored.getIsin() != null)
                          .map(stored -> Map.entry(requireIsin(stored), stored.getWeight()))))) {
        return Stream.empty();
      }
      return Stream.of(new Reason(DATABASE_HOLDS_ANOTHER_VALUE_FOR_THIS_DATE, fund, null));
    }

    private static Map<String, BigDecimal> nonZeroWeightsOf(
        Stream<Map.Entry<String, BigDecimal>> weights) {
      Map<String, BigDecimal> nonZero =
          weights
              .filter(weight -> weight.getValue().signum() != 0)
              .collect(toMap(Map.Entry::getKey, Map.Entry::getValue, BigDecimal::add));
      nonZero.replaceAll((isin, weight) -> weight.stripTrailingZeros());
      return nonZero;
    }
  }
}
