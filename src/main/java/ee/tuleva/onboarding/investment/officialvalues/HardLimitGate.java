package ee.tuleva.onboarding.investment.officialvalues;

import static ee.tuleva.onboarding.investment.officialvalues.OfficialValuesCheck.ReasonCode.MODEL_WEIGHT_ABOVE_HARD_LIMIT;
import static ee.tuleva.onboarding.investment.officialvalues.OfficialValuesCheck.ReasonCode.MODEL_WEIGHT_ON_AN_INACTIVE_INSTRUMENT;
import static ee.tuleva.onboarding.investment.officialvalues.OfficialValuesCheck.ReasonCode.MODEL_WEIGHT_WITHOUT_A_STORED_HARD_LIMIT;
import static ee.tuleva.onboarding.investment.officialvalues.OfficialValuesCheck.ValueField.WEIGHT_PERCENT_ABOVE_HARD_LIMIT;

import ee.tuleva.onboarding.instrument.InstrumentReferenceRepository;
import ee.tuleva.onboarding.investment.officialvalues.OfficialValuesCheck.Difference;
import ee.tuleva.onboarding.investment.officialvalues.OfficialValuesCheck.Outcome;
import ee.tuleva.onboarding.investment.officialvalues.OfficialValuesCheck.Reason;
import ee.tuleva.onboarding.investment.portfolio.ModelPortfolioAllocation;
import ee.tuleva.onboarding.investment.portfolio.ModelPortfolioAllocationRepository;
import ee.tuleva.onboarding.tulevafund.TulevaFund;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Stream;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
class HardLimitGate {

  private static final ZoneId TALLINN = ZoneId.of("Europe/Tallinn");

  private final HardLimitsInForce hardLimits;
  private final ModelPortfolioAllocationRepository allocations;
  private final InstrumentReferenceRepository instruments;
  private final Clock clock;

  Outcome check(List<DocumentAllocation> rows, CheckMoment moment) {
    var funds =
        DocumentRows.byFund(rows).entrySet().stream()
            .map(fund -> breachesOf(fund.getKey(), fund.getValue(), moment))
            .toList();
    return new Outcome(
        funds.stream().flatMap(FundBreaches::reasons).toList(),
        funds.stream().flatMap(FundBreaches::warnings).toList());
  }

  private FundBreaches breachesOf(
      TulevaFund fund, List<DocumentAllocation> rows, CheckMoment moment) {
    LocalDate versionDate = rows.getFirst().effectiveDate();
    Standing standing = standingOf(fund, versionDate);
    LocalDate measuredOn = standing.measuredOn(versionDate, today());
    Map<String, BigDecimal> limits = hardLimits.on(fund, measuredOn, moment);
    return new FundBreaches(
        standing,
        Stream.concat(
                withoutAStoredLimit(fund, rows, measuredOn, moment).stream(),
                inactiveInstruments(fund, rows))
            .toList(),
        rows.stream()
            .flatMap(
                row ->
                    Optional.ofNullable(limits.get(row.isin()))
                        .filter(limit -> row.weightPercent().compareTo(limit) > 0)
                        .map(limit -> new Breach(row, limit))
                        .stream())
            .toList());
  }

  private List<Reason> withoutAStoredLimit(
      TulevaFund fund, List<DocumentAllocation> rows, LocalDate measuredOn, CheckMoment moment) {
    if (moment != CheckMoment.WHEN_APPLIED) {
      return List.of();
    }
    Set<String> stored = hardLimits.storedOn(fund, measuredOn).keySet();
    return rows.stream()
        .filter(row -> row.weightPercent().signum() > 0 && !stored.contains(row.isin()))
        .map(row -> new Reason(MODEL_WEIGHT_WITHOUT_A_STORED_HARD_LIMIT, fund, row.isin()))
        .toList();
  }

  private Stream<Reason> inactiveInstruments(TulevaFund fund, List<DocumentAllocation> rows) {
    return rows.stream()
        .filter(row -> row.weightPercent().signum() > 0)
        .filter(
            row ->
                instruments
                    .findByIsin(row.isin())
                    .filter(instrument -> !instrument.isActive())
                    .isPresent())
        .map(row -> new Reason(MODEL_WEIGHT_ON_AN_INACTIVE_INSTRUMENT, fund, row.isin()));
  }

  private Standing standingOf(TulevaFund fund, LocalDate versionDate) {
    return allocations.findLatestByFundAsOf(fund, today()).stream()
            .map(ModelPortfolioAllocation::getEffectiveDate)
            .anyMatch(versionDate::isBefore)
        ? Standing.REPLACED_BY_A_NEWER_VERSION_IN_FORCE
        : Standing.IN_FORCE_TODAY_OR_LATER;
  }

  private LocalDate today() {
    return LocalDate.now(clock.withZone(TALLINN));
  }

  private enum Standing {
    IN_FORCE_TODAY_OR_LATER {
      @Override
      LocalDate measuredOn(LocalDate versionDate, LocalDate today) {
        return versionDate.isAfter(today) ? versionDate : today;
      }
    },
    REPLACED_BY_A_NEWER_VERSION_IN_FORCE {
      @Override
      LocalDate measuredOn(LocalDate versionDate, LocalDate today) {
        return versionDate;
      }
    };

    abstract LocalDate measuredOn(LocalDate versionDate, LocalDate today);
  }

  private record FundBreaches(
      Standing standing, List<Reason> unfitToBeInForce, List<Breach> breaches) {

    Stream<Reason> reasons() {
      return standing == Standing.IN_FORCE_TODAY_OR_LATER
          ? Stream.concat(unfitToBeInForce.stream(), breaches.stream().map(Breach::reason))
          : Stream.empty();
    }

    Stream<Difference> warnings() {
      return standing == Standing.IN_FORCE_TODAY_OR_LATER
          ? Stream.empty()
          : breaches.stream().map(Breach::warning);
    }
  }

  private record Breach(DocumentAllocation row, BigDecimal hardLimit) {

    Reason reason() {
      return new Reason(
          MODEL_WEIGHT_ABOVE_HARD_LIMIT,
          row.fund(),
          row.isin(),
          "weightPercent=%s, hardLimitPercent=%s"
              .formatted(
                  row.weightPercent().toPlainString(),
                  hardLimit.stripTrailingZeros().toPlainString()));
    }

    Difference warning() {
      return new Difference(
          row.fund(),
          row.isin(),
          WEIGHT_PERCENT_ABOVE_HARD_LIMIT,
          row.weightPercent().toPlainString(),
          hardLimit.stripTrailingZeros().toPlainString());
    }
  }
}
