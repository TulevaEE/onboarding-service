package ee.tuleva.onboarding.investment.kid;

import static ee.tuleva.onboarding.investment.kid.KidCalendar.ART_8_3_SCENARIO_HISTORY_STARTS_WITH_THE_MONTH;
import static java.util.Comparator.comparing;

import ee.tuleva.onboarding.tulevafund.TulevaFund;
import java.time.Clock;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
class KidInForceReviewer {

  private final KidFunds kidFunds;
  private final KidCalculationRepository calculations;
  private final KidDisclosureRepository disclosures;
  private final KidPrintedFiguresRepository printedFigures;
  private final Clock clock;

  Optional<KidInForceCheck> reviewTheNewestCompleteMonth(TulevaFund fund) {
    var today = KidCalendar.today(clock);
    return calculations
        .findLatestVersions(
            fund, ART_8_3_SCENARIO_HISTORY_STARTS_WITH_THE_MONTH, KidCalendar.lastMonthEnded(today))
        .stream()
        .filter(StoredKidCalculation::complete)
        .max(comparing(StoredKidCalculation::month))
        .map(calculation -> review(calculation, today));
  }

  private KidInForceCheck review(StoredKidCalculation calculation, LocalDate today) {
    var ids = List.of(calculation.id());
    return disclosures
        .findInForceOn(calculation.fund(), today)
        .map(
            kid ->
                KidInForceCheck.compare(
                    calculation,
                    kidFunds.settingsFor(calculation.fund()).recommendedHoldingPeriodYears(),
                    kid,
                    printedFigures
                        .findPrintedScenarios(ids)
                        .getOrDefault(calculation.id(), List.of()),
                    printedFigures.findPrintedCosts(ids).getOrDefault(calculation.id(), List.of())))
        .orElseGet(() -> KidInForceCheck.noKidInForceRecorded(calculation));
  }
}
