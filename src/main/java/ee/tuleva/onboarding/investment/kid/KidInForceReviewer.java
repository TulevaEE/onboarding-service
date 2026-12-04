package ee.tuleva.onboarding.investment.kid;

import static java.util.Comparator.comparing;

import java.time.Clock;
import java.util.List;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
class KidInForceReviewer {

  private final KidFunds kidFunds;
  private final KidDisclosureRepository disclosures;
  private final KidPrintedFiguresRepository printedFigures;
  private final Clock clock;

  Optional<KidInForceCheck> reviewTheNewestCompleteMonth(List<StoredKidCalculation> stored) {
    return stored.stream()
        .filter(StoredKidCalculation::complete)
        .max(comparing(StoredKidCalculation::month))
        .map(this::review);
  }

  private KidInForceCheck review(StoredKidCalculation calculation) {
    var ids = List.of(calculation.id());
    return disclosures
        .findInForceOn(calculation.fund(), KidCalendar.today(clock))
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
