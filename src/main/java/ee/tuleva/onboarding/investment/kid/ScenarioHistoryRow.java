package ee.tuleva.onboarding.investment.kid;

import static ee.tuleva.onboarding.investment.kid.ScenarioHistorySource.KID;
import static ee.tuleva.onboarding.investment.kid.ScenarioHistorySource.MONTHLY_CALCULATION;
import static java.util.Comparator.comparing;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Comparator;

record ScenarioHistoryRow(
    LocalDate asOf,
    ScenarioHistorySource source,
    int horizonYears,
    ScenarioKind scenario,
    BigDecimal amountEur,
    BigDecimal averageReturnPerYear) {

  static final Comparator<ScenarioHistoryRow> NEWEST_FIRST_THEN_AS_THE_KID_PRINTS_THEM =
      comparing(ScenarioHistoryRow::asOf)
          .reversed()
          .thenComparing(ScenarioHistoryRow::source)
          .thenComparing(ScenarioHistoryRow::printed, PrintedScenario.AS_THE_KID_PRINTS_THEM);

  static ScenarioHistoryRow ofMonth(PublishedScenario published) {
    return of(published.month().atEndOfMonth(), MONTHLY_CALCULATION, published.printed());
  }

  static ScenarioHistoryRow ofKid(LocalDate disclosedFrom, PrintedScenario printed) {
    return of(disclosedFrom, KID, printed);
  }

  private static ScenarioHistoryRow of(
      LocalDate asOf, ScenarioHistorySource source, PrintedScenario printed) {
    return new ScenarioHistoryRow(
        asOf,
        source,
        printed.horizonYears(),
        printed.scenario(),
        printed.amountEur(),
        printed.averageReturnPerYear());
  }

  private PrintedScenario printed() {
    return new PrintedScenario(horizonYears, scenario, amountEur, averageReturnPerYear);
  }
}
