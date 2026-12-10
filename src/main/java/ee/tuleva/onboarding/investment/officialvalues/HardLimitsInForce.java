package ee.tuleva.onboarding.investment.officialvalues;

import static ee.tuleva.onboarding.investment.officialvalues.OfficialValueKind.POSITION_LIMIT;
import static java.util.Comparator.comparing;
import static java.util.stream.Collectors.toMap;

import ee.tuleva.onboarding.investment.portfolio.PositionLimit;
import ee.tuleva.onboarding.investment.portfolio.PositionLimitRepository;
import ee.tuleva.onboarding.tulevafund.TulevaFund;
import java.math.BigDecimal;
import java.time.LocalDate;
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

  Map<String, BigDecimal> on(TulevaFund fund, LocalDate date) {
    var stored = positionLimits.findLatestByFundAsOf(fund, date);
    Optional<LocalDate> storedDate =
        stored.stream().map(PositionLimit::getEffectiveDate).findFirst();
    return adoptedButNotYetStored(fund, date, storedDate)
        .map(HardLimitsInForce::byIsin)
        .orElseGet(
            () ->
                stored.stream()
                    .collect(
                        toMap(
                            PositionLimit::getIsin,
                            PositionLimit::getHardLimitPercent,
                            (first, second) -> second)));
  }

  private Optional<List<DocumentLimit>> adoptedButNotYetStored(
      TulevaFund fund, LocalDate date, Optional<LocalDate> storedDate) {
    return checks.findApplicableNotSetAside(POSITION_LIMIT).stream()
        .map(OfficialValuesCheck::stored)
        .map(check -> rowsInForce(check, fund, date))
        .filter(rows -> !rows.isEmpty())
        .filter(rows -> storedDate.map(rows.getFirst().effectiveDate()::isAfter).orElse(true))
        .max(comparing(rows -> rows.getFirst().effectiveDate()));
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
