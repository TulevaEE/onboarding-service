package ee.tuleva.onboarding.investment.officialvalues;

import static ee.tuleva.onboarding.investment.officialvalues.OfficialValuesCheck.ReasonCode.DATABASE_HOLDS_ANOTHER_VALUE_FOR_THIS_DATE;
import static ee.tuleva.onboarding.investment.officialvalues.OfficialValuesCheck.ReasonCode.MONITORING_THRESHOLD_NOT_BELOW_LIMIT;
import static ee.tuleva.onboarding.investment.officialvalues.OfficialValuesCheck.ReasonCode.NEGATIVE_POSITION_LIMIT;
import static ee.tuleva.onboarding.investment.officialvalues.OfficialValuesCheck.ValueField.HARD_LIMIT_PERCENT;
import static ee.tuleva.onboarding.investment.officialvalues.OfficialValuesCheck.ValueField.SOFT_LIMIT_PERCENT;
import static ee.tuleva.onboarding.investment.officialvalues.ValueComparison.IN_FUND_ISIN_AND_FIELD_ORDER;
import static ee.tuleva.onboarding.investment.officialvalues.ValueComparison.difference;
import static java.util.function.Function.identity;
import static java.util.stream.Collectors.toMap;

import ee.tuleva.onboarding.instrument.InstrumentReferenceRepository;
import ee.tuleva.onboarding.investment.officialvalues.OfficialValuesCheck.Difference;
import ee.tuleva.onboarding.investment.officialvalues.OfficialValuesCheck.Outcome;
import ee.tuleva.onboarding.investment.officialvalues.OfficialValuesCheck.Reason;
import ee.tuleva.onboarding.investment.portfolio.PositionLimit;
import ee.tuleva.onboarding.investment.portfolio.PositionLimitRepository;
import ee.tuleva.onboarding.tulevafund.TulevaFund;
import java.time.LocalDate;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.TreeSet;
import java.util.stream.Stream;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
class PositionLimitValues {

  private final PositionLimitRepository positionLimits;
  private final InstrumentReferenceRepository instruments;

  Outcome check(OfficialValuesCheckRequest request) {
    var read = DocumentRows.read(request.rows(), DocumentLimit::of);
    if (!read.isReadable()) {
      return new Outcome(read.reasons(), List.of());
    }
    var limits = read.values();
    var comparisons =
        Arrays.stream(TulevaFund.values())
            .flatMap(fund -> compared(fund, limits, request.requireEffectiveFrom()))
            .toList();
    var reasons =
        Stream.of(
                DocumentRows.shapeReasons(limits),
                DocumentRows.isinsNotIn(instruments, limits),
                negativeLimits(limits),
                monitoringThresholdsNotBelowLimit(limits),
                comparisons.stream().flatMap(Comparison::overwrite))
            .flatMap(identity())
            .toList();
    var differences =
        comparisons.stream()
            .flatMap(Comparison::differences)
            .sorted(IN_FUND_ISIN_AND_FIELD_ORDER)
            .toList();
    return new Outcome(reasons, differences);
  }

  private Stream<Comparison> compared(
      TulevaFund fund, List<DocumentLimit> limits, LocalDate versionEffectiveFrom) {
    var inDocument =
        limits.stream()
            .filter(limit -> limit.fund() == fund)
            .collect(toMap(DocumentLimit::isin, identity(), (first, second) -> first));
    var asOf =
        inDocument.values().stream()
            .map(DocumentLimit::effectiveDate)
            .min(LocalDate::compareTo)
            .orElse(versionEffectiveFrom);
    var inForce =
        positionLimits.findLatestByFundAsOf(fund, asOf).stream()
            .collect(toMap(PositionLimit::getIsin, identity(), (first, second) -> second));
    var isins = new TreeSet<>(inDocument.keySet());
    isins.addAll(inForce.keySet());
    var documentDate = inDocument.isEmpty() ? null : asOf;
    return isins.stream()
        .map(
            isin ->
                new Comparison(fund, isin, documentDate, inDocument.get(isin), inForce.get(isin)));
  }

  private static Stream<Reason> negativeLimits(List<DocumentLimit> limits) {
    return limits.stream()
        .filter(limit -> limit.soft().signum() < 0 || limit.hard().signum() < 0)
        .map(
            limit ->
                new Reason(
                    NEGATIVE_POSITION_LIMIT,
                    limit.fund(),
                    limit.isin(),
                    "softLimitPercent=%s, hardLimitPercent=%s"
                        .formatted(limit.soft().toPlainString(), limit.hard().toPlainString())));
  }

  private static Stream<Reason> monitoringThresholdsNotBelowLimit(List<DocumentLimit> limits) {
    return limits.stream()
        .filter(limit -> limit.soft().compareTo(limit.hard()) >= 0)
        .map(limit -> new Reason(MONITORING_THRESHOLD_NOT_BELOW_LIMIT, limit.fund(), limit.isin()));
  }

  private record Comparison(
      TulevaFund fund,
      String isin,
      @Nullable LocalDate documentDate,
      @Nullable DocumentLimit inDocument,
      @Nullable PositionLimit inForce) {

    Stream<Difference> differences() {
      return Stream.of(
              difference(
                  fund,
                  isin,
                  SOFT_LIMIT_PERCENT,
                  inDocument == null ? null : inDocument.soft(),
                  inForce == null ? null : inForce.getSoftLimitPercent()),
              difference(
                  fund,
                  isin,
                  HARD_LIMIT_PERCENT,
                  inDocument == null ? null : inDocument.hard(),
                  inForce == null ? null : inForce.getHardLimitPercent()))
          .flatMap(Optional::stream);
    }

    Stream<Reason> overwrite() {
      if (inForce == null
          || !inForce.getEffectiveDate().equals(documentDate)
          || differences().findAny().isEmpty()) {
        return Stream.empty();
      }
      return Stream.of(new Reason(DATABASE_HOLDS_ANOTHER_VALUE_FOR_THIS_DATE, fund, isin));
    }
  }
}
