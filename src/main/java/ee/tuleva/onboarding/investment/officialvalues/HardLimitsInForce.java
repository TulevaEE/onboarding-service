package ee.tuleva.onboarding.investment.officialvalues;

import static ee.tuleva.onboarding.investment.officialvalues.OfficialValueKind.POSITION_LIMIT;
import static java.util.Comparator.comparing;
import static java.util.stream.Collectors.toMap;

import ee.tuleva.onboarding.investment.portfolio.PositionLimit;
import ee.tuleva.onboarding.investment.portfolio.PositionLimitRepository;
import ee.tuleva.onboarding.tulevafund.TulevaFund;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
class HardLimitsInForce {

  private final PositionLimitRepository positionLimits;
  private final OfficialValuesCheckRepository checks;

  Map<String, BigDecimal> on(TulevaFund fund, LocalDate date, CheckMoment moment) {
    List<PositionLimit> stored = positionLimits.findLatestByFundAsOf(fund, date);
    Map<String, BigDecimal> storedLimits = byIsinOf(stored);
    Optional<LocalDate> storedDate =
        stored.stream().map(PositionLimit::getEffectiveDate).findFirst();
    return adoptedInForce(fund, date)
        .filter(adopted -> storedDate.filter(adoptedDateOf(adopted)::isBefore).isEmpty())
        .map(
            adopted ->
                replacesTheStoredVersion(moment, adoptedDateOf(adopted), storedDate)
                    ? byIsin(adopted)
                    : stricterOf(storedLimits, byIsin(adopted)))
        .orElse(storedLimits);
  }

  private static boolean replacesTheStoredVersion(
      CheckMoment moment, LocalDate adoptedDate, Optional<LocalDate> storedDate) {
    return switch (moment) {
      case WHEN_CHECKED -> storedDate.filter(adoptedDate::equals).isEmpty();
      case WHEN_APPLIED -> storedDate.isEmpty();
    };
  }

  Map<String, BigDecimal> storedOn(TulevaFund fund, LocalDate date) {
    return byIsinOf(positionLimits.findLatestByFundAsOf(fund, date));
  }

  private static LocalDate adoptedDateOf(List<DocumentLimit> adopted) {
    return adopted.getFirst().effectiveDate();
  }

  private static Map<String, BigDecimal> byIsinOf(List<PositionLimit> stored) {
    return stored.stream()
        .collect(
            toMap(
                PositionLimit::getIsin,
                PositionLimit::getHardLimitPercent,
                (first, second) -> second));
  }

  private Optional<List<DocumentLimit>> adoptedInForce(TulevaFund fund, LocalDate date) {
    return checks.findLatestApplicableOfEachVersion(POSITION_LIMIT).stream()
        .map(OfficialValuesCheck::stored)
        .map(check -> rowsInForce(check, fund, date))
        .filter(rows -> !rows.isEmpty())
        .max(comparing(rows -> rows.getFirst().effectiveDate()));
  }

  private static Map<String, BigDecimal> stricterOf(
      Map<String, BigDecimal> stored, Map<String, BigDecimal> adopted) {
    Map<String, BigDecimal> stricter = new HashMap<>(stored);
    adopted.forEach((isin, limit) -> stricter.merge(isin, limit, BigDecimal::min));
    return stricter;
  }

  private static List<DocumentLimit> rowsInForce(
      StoredCheck check, TulevaFund fund, LocalDate date) {
    return DocumentRows.read(check.documentRows(), DocumentLimit::of).values().stream()
        .filter(limit -> limit.fund() == fund && !limit.effectiveDate().isAfter(date))
        .toList();
  }

  private static Map<String, BigDecimal> byIsin(List<DocumentLimit> limits) {
    return limits.stream()
        .collect(toMap(DocumentLimit::isin, DocumentLimit::hard, (first, second) -> first));
  }
}
