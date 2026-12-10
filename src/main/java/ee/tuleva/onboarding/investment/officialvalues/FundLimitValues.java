package ee.tuleva.onboarding.investment.officialvalues;

import static ee.tuleva.onboarding.investment.officialvalues.OfficialValuesCheck.ReasonCode.DATABASE_HOLDS_ANOTHER_VALUE_FOR_THIS_DATE;
import static ee.tuleva.onboarding.investment.officialvalues.OfficialValuesCheck.ReasonCode.NEGATIVE_FUND_LIMIT;
import static ee.tuleva.onboarding.investment.officialvalues.OfficialValuesCheck.ReasonCode.OPTIMAL_RESERVE_NOT_ABOVE_MINIMUM;
import static ee.tuleva.onboarding.investment.officialvalues.OfficialValuesCheck.ValueField.MIN_TRANSACTION;
import static ee.tuleva.onboarding.investment.officialvalues.OfficialValuesCheck.ValueField.RESERVE_HARD;
import static ee.tuleva.onboarding.investment.officialvalues.OfficialValuesCheck.ValueField.RESERVE_SOFT;
import static ee.tuleva.onboarding.investment.officialvalues.ValueComparison.IN_FUND_ISIN_AND_FIELD_ORDER;
import static ee.tuleva.onboarding.investment.officialvalues.ValueComparison.difference;
import static java.util.function.Function.identity;

import ee.tuleva.onboarding.investment.officialvalues.OfficialValuesCheck.Difference;
import ee.tuleva.onboarding.investment.officialvalues.OfficialValuesCheck.Outcome;
import ee.tuleva.onboarding.investment.officialvalues.OfficialValuesCheck.Reason;
import ee.tuleva.onboarding.investment.portfolio.FundLimit;
import ee.tuleva.onboarding.investment.portfolio.FundLimitRepository;
import ee.tuleva.onboarding.tulevafund.TulevaFund;
import java.time.LocalDate;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Stream;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
class FundLimitValues {

  private final FundLimitRepository fundLimits;

  Outcome check(OfficialValuesCheckRequest request) {
    var read = DocumentRows.read(request.rows(), DocumentFundLimit::of);
    if (!read.isReadable()) {
      return new Outcome(read.reasons(), List.of());
    }
    var limits = read.values();
    var comparisons =
        Arrays.stream(TulevaFund.values())
            .map(fund -> compared(fund, limits, request.requireEffectiveFrom()))
            .toList();
    var reasons =
        Stream.of(
                DocumentRows.shapeReasons(limits),
                negativeLimits(limits),
                optimalReservesNotAboveMinimum(limits),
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

  private Comparison compared(
      TulevaFund fund, List<DocumentFundLimit> limits, LocalDate versionEffectiveFrom) {
    var inDocument = limits.stream().filter(limit -> limit.fund() == fund).findFirst();
    var asOf = inDocument.map(DocumentFundLimit::effectiveDate).orElse(versionEffectiveFrom);
    return new Comparison(
        fund, inDocument.orElse(null), fundLimits.findLatestByFundAsOf(fund, asOf).orElse(null));
  }

  private static Stream<Reason> negativeLimits(List<DocumentFundLimit> limits) {
    return limits.stream()
        .flatMap(
            limit ->
                Stream.of(
                        Map.entry(RESERVE_SOFT, limit.reserveSoft()),
                        Map.entry(RESERVE_HARD, limit.reserveHard()),
                        Map.entry(MIN_TRANSACTION, limit.minTransaction()))
                    .filter(value -> value.getValue().signum() < 0)
                    .map(
                        value ->
                            new Reason(
                                NEGATIVE_FUND_LIMIT,
                                limit.fund(),
                                null,
                                "%s=%s"
                                    .formatted(value.getKey(), value.getValue().toPlainString()))));
  }

  private static Stream<Reason> optimalReservesNotAboveMinimum(List<DocumentFundLimit> limits) {
    return limits.stream()
        .filter(limit -> limit.reserveSoft().compareTo(limit.reserveHard()) <= 0)
        .map(limit -> new Reason(OPTIMAL_RESERVE_NOT_ABOVE_MINIMUM, limit.fund(), null));
  }

  private record Comparison(
      TulevaFund fund, @Nullable DocumentFundLimit inDocument, @Nullable FundLimit inForce) {

    Stream<Difference> differences() {
      return Stream.of(
              difference(
                  fund,
                  null,
                  RESERVE_SOFT,
                  inDocument == null ? null : inDocument.reserveSoft(),
                  inForce == null ? null : inForce.getReserveSoft()),
              difference(
                  fund,
                  null,
                  RESERVE_HARD,
                  inDocument == null ? null : inDocument.reserveHard(),
                  inForce == null ? null : inForce.getReserveHard()),
              difference(
                  fund,
                  null,
                  MIN_TRANSACTION,
                  inDocument == null ? null : inDocument.minTransaction(),
                  inForce == null ? null : inForce.getMinTransaction()))
          .flatMap(Optional::stream);
    }

    Stream<Reason> overwrite() {
      if (inDocument == null
          || inForce == null
          || !inDocument.effectiveDate().equals(inForce.getEffectiveDate())
          || differences().findAny().isEmpty()) {
        return Stream.empty();
      }
      return Stream.of(new Reason(DATABASE_HOLDS_ANOTHER_VALUE_FOR_THIS_DATE, fund, null));
    }
  }
}
