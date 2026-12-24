package ee.tuleva.onboarding.investment.kid;

import static ee.tuleva.onboarding.investment.kid.FigureUnit.EUR;
import static ee.tuleva.onboarding.investment.kid.FigureUnit.PERCENT;
import static ee.tuleva.onboarding.investment.kid.FigureWeight.ART_15_2_C_MODERATE_RETURN_AT_THE_HOLDING_PERIOD;
import static ee.tuleva.onboarding.investment.kid.FigureWeight.COST_DIFFERING_AT_PRINTED_PRECISION;
import static ee.tuleva.onboarding.investment.kid.FigureWeight.INFORMATION;
import static ee.tuleva.onboarding.investment.kid.ScenarioKind.MODERATE;
import static java.util.stream.Collectors.joining;

import java.math.BigDecimal;
import java.util.List;
import java.util.function.Predicate;
import java.util.stream.Stream;
import org.jspecify.annotations.Nullable;

record KidInForceCheck(
    StoredKidCalculation calculation,
    @Nullable KidDisclosure kid,
    List<ComparedFigure> figures,
    List<String> uncheckedRules) {

  private static final int ANNEX_VII_TABLE_1_FIRST_YEAR = 1;

  private static final String RECORD_THE_KID_IN_FORCE =
      "Next: kanna kehtiva põhiteabe trükitud näitajad tabelisse investment_kid_disclosure";
  private static final String REVIEW_THE_KID_AND_RECORD_A_NEW_ONE =
      "Next: vaata põhiteave üle (2017/653 art 15); uue põhiteabe trükitud näitajad kanna"
          + " tabelisse investment_kid_disclosure";

  KidInForceCheck {
    figures = List.copyOf(figures);
    uncheckedRules = List.copyOf(uncheckedRules);
  }

  static KidInForceCheck noKidInForceRecorded(StoredKidCalculation calculation) {
    return new KidInForceCheck(calculation, null, List.of(), List.of());
  }

  static KidInForceCheck compare(
      StoredKidCalculation calculation,
      int holdingPeriodYears,
      KidDisclosure kid,
      List<PrintedScenario> monthsScenarios,
      List<PrintedCost> monthsCosts) {
    var figures =
        Stream.concat(
                kid.scenarios().stream()
                    .flatMap(
                        printed ->
                            scenarioFigures(
                                printed,
                                holdingPeriodYears,
                                monthsScenario(monthsScenarios, printed))),
                kid.costs().stream()
                    .flatMap(printed -> costFigures(printed, monthsCost(monthsCosts, printed))))
            .toList();
    return new KidInForceCheck(
        calculation,
        kid,
        figures,
        rulesTheKidCannotBeCheckedAgainst(holdingPeriodYears, kid, figures));
  }

  private static List<String> rulesTheKidCannotBeCheckedAgainst(
      int holdingPeriodYears, KidDisclosure kid, List<ComparedFigure> figures) {
    var moderateReturn =
        figures.stream().anyMatch(ComparedFigure::isTheModerateReturnAtTheHoldingPeriod)
            ? Stream.<String>empty()
            : Stream.of(
                "põhiteabes ei ole %d a mõõduka stsenaariumi tootlust, art 15 lg 2 p c jäi"
                        .formatted(holdingPeriodYears)
                    + " kontrollimata");
    var costs =
        Stream.of(ANNEX_VII_TABLE_1_FIRST_YEAR, holdingPeriodYears)
            .filter(
                horizon -> kid.costs().stream().noneMatch(cost -> cost.horizonYears() == horizon))
            .map(
                horizon ->
                    "põhiteabes ei ole %d a kulunäitajaid, nende võrdlus jäi tegemata"
                        .formatted(horizon));
    return Stream.concat(moderateReturn, costs).toList();
  }

  boolean needsAttention() {
    return kid == null || !reasonsForAReview().isEmpty();
  }

  Stream<String> findings() {
    var kidInForce = kid;
    if (kidInForce == null) {
      return Stream.of(
          "🟡 Kehtiva põhiteabe trükitud näitajad puuduvad: %s jäi põhiteabega võrdlemata"
                  .formatted(monthsCalculation())
              + " (2017/653 art 15)");
    }
    var reasons = reasonsForAReview();
    var headline =
        reasons.isEmpty()
            ? "✅ Põhiteave ei vaja ülevaatust (2017/653 art 15): %s, trükitud → %s: %s"
                .formatted(kidInForce.document(), monthsCalculation(), unchangedHeadline())
            : "🔴 Põhiteave vajab ülevaatust (2017/653 art 15): %s, trükitud → %s: %s"
                .formatted(kidInForce.document(), monthsCalculation(), String.join("; ", reasons));
    Predicate<ComparedFigure> shownInTheHeadline =
        reasons.isEmpty()
            ? ComparedFigure::isTheModerateReturnAtTheHoldingPeriod
            : ComparedFigure::needsReview;
    var otherChanges =
        figures.stream()
            .filter(ComparedFigure::changed)
            .filter(shownInTheHeadline.negate())
            .map(ComparedFigure::describe)
            .toList();
    return otherChanges.isEmpty()
        ? Stream.of(headline)
        : Stream.of(headline, "Muud muutunud näitajad: " + String.join("; ", otherChanges));
  }

  Stream<String> nextSteps() {
    if (kid == null) {
      return Stream.of(RECORD_THE_KID_IN_FORCE);
    }
    return needsAttention() ? Stream.of(REVIEW_THE_KID_AND_RECORD_A_NEW_ONE) : Stream.empty();
  }

  private List<String> reasonsForAReview() {
    return Stream.concat(
            uncheckedRules.stream(),
            figures.stream().filter(ComparedFigure::needsReview).map(ComparedFigure::describe))
        .toList();
  }

  private String unchangedHeadline() {
    var costFigures = figures.stream().filter(ComparedFigure::isACostFigure).count();
    return Stream.concat(
            figures.stream()
                .filter(ComparedFigure::isTheModerateReturnAtTheHoldingPeriod)
                .map(ComparedFigure::describe),
            Stream.of("%d kulunäitajat samad".formatted(costFigures)))
        .collect(joining("; "));
  }

  private String monthsCalculation() {
    return "%s (arvutus %d)".formatted(calculation.month(), calculation.id());
  }

  private static @Nullable PrintedScenario monthsScenario(
      List<PrintedScenario> monthsScenarios, PrintedScenario printed) {
    return monthsScenarios.stream()
        .filter(
            scenario ->
                scenario.horizonYears() == printed.horizonYears()
                    && scenario.scenario() == printed.scenario())
        .findFirst()
        .orElse(null);
  }

  private static @Nullable PrintedCost monthsCost(
      List<PrintedCost> monthsCosts, DisclosedCost printed) {
    return monthsCosts.stream()
        .filter(cost -> cost.horizonYears() == printed.horizonYears())
        .findFirst()
        .orElse(null);
  }

  private static Stream<ComparedFigure> scenarioFigures(
      PrintedScenario printed, int holdingPeriodYears, @Nullable PrintedScenario month) {
    var label = "%d a %s".formatted(printed.horizonYears(), printed.scenario().asTheKidNamesIt());
    var returnWeight =
        printed.horizonYears() == holdingPeriodYears && printed.scenario() == MODERATE
            ? ART_15_2_C_MODERATE_RETURN_AT_THE_HOLDING_PERIOD
            : INFORMATION;
    return Stream.of(
        new ComparedFigure(
            label, EUR, INFORMATION, printed.amountEur(), month == null ? null : month.amountEur()),
        new ComparedFigure(
            label + " tootlus aastas",
            PERCENT,
            returnWeight,
            printed.averageReturnPerYear(),
            month == null ? null : month.averageReturnPerYear()));
  }

  private static Stream<ComparedFigure> costFigures(
      DisclosedCost printed, @Nullable PrintedCost month) {
    var horizon = "%d a ".formatted(printed.horizonYears());
    return Stream.of(
            new ComparedFigure(
                horizon + "kulud kokku",
                EUR,
                COST_DIFFERING_AT_PRINTED_PRECISION,
                printed.totalCostsEur(),
                month == null ? null : month.totalCostsEur()),
            new ComparedFigure(
                horizon + "kulude mõju aastas",
                PERCENT,
                COST_DIFFERING_AT_PRINTED_PRECISION,
                printed.annualCostImpact(),
                month == null ? null : month.annualCostImpact()),
            informationIfPrinted(
                horizon + "tootlus enne kulusid",
                printed.returnPerYearBeforeCosts(),
                month == null ? null : month.returnPerYearBeforeCosts()),
            informationIfPrinted(
                horizon + "tootlus pärast kulusid",
                printed.returnPerYearAfterCosts(),
                month == null ? null : month.returnPerYearAfterCosts()))
        .flatMap(Stream::ofNullable);
  }

  private static @Nullable ComparedFigure informationIfPrinted(
      String label, @Nullable BigDecimal printed, @Nullable BigDecimal month) {
    return printed == null ? null : new ComparedFigure(label, PERCENT, INFORMATION, printed, month);
  }
}
