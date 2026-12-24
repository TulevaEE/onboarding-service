package ee.tuleva.onboarding.investment.kid;

import static ee.tuleva.onboarding.investment.kid.ScenarioKind.FAVOURABLE;
import static ee.tuleva.onboarding.investment.kid.ScenarioKind.MODERATE;
import static ee.tuleva.onboarding.investment.kid.ScenarioKind.STRESS;
import static ee.tuleva.onboarding.investment.kid.ScenarioKind.UNFAVOURABLE;
import static ee.tuleva.onboarding.investment.kid.TransactionCostSource.PUBLISHED_OCF;
import static ee.tuleva.onboarding.tulevafund.TulevaFund.TKF100;
import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.List;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;

class KidInForceCheckTest {

  private static final int HOLDING_PERIOD_YEARS = 5;
  private static final String DOCUMENT = "Pohiteave TKF100 18.09.2026";
  private static final StoredKidCalculation SEPTEMBER =
      new StoredKidCalculation(
          50,
          TKF100,
          YearMonth.of(2026, 9),
          1,
          List.of(),
          "MSCI_ACWI",
          LocalDate.of(2026, 9, 30),
          new OcfBasis(3, LocalDate.of(2026, 1, 12), new BigDecimal("0.00500000"), null),
          PUBLISHED_OCF,
          Instant.parse("2026-10-01T08:30:00Z"));
  private static final List<PrintedScenario> HOLDING_PERIOD_SCENARIOS =
      List.of(
          scenario(5, STRESS, "5290", "-0.1196"),
          scenario(5, UNFAVOURABLE, "8620", "-0.0293"),
          scenario(5, MODERATE, "11480", "0.0281"),
          scenario(5, FAVOURABLE, "19250", "0.1399"));
  private static final List<PrintedScenario> MONTHS_SCENARIOS =
      Stream.concat(
              Stream.of(
                  scenario(1, STRESS, "6620", "-0.3383"),
                  scenario(1, UNFAVOURABLE, "6940", "-0.3062"),
                  scenario(1, MODERATE, "11000", "0.1002"),
                  scenario(1, FAVOURABLE, "14540", "0.4540")),
              HOLDING_PERIOD_SCENARIOS.stream())
          .toList();
  private static final List<PrintedCost> MONTHS_COSTS =
      List.of(
          new PrintedCost(
              1,
              new BigDecimal("50"),
              new BigDecimal("0.0050"),
              new BigDecimal("0.0050"),
              new BigDecimal("0.0000")),
          new PrintedCost(
              5,
              new BigDecimal("273"),
              new BigDecimal("0.0052"),
              new BigDecimal("0.0332"),
              new BigDecimal("0.0281")));
  private static final List<DisclosedCost> PRINTED_COSTS =
      List.of(
          new DisclosedCost(1, new BigDecimal("50"), new BigDecimal("0.0050"), null, null),
          new DisclosedCost(5, new BigDecimal("273"), new BigDecimal("0.0052"), null, null));
  private static final String REVIEW_THE_KID =
      "Next: vaata põhiteave üle (2017/653 art 15); uue põhiteabe trükitud näitajad kanna"
          + " tabelisse investment_kid_disclosure";

  @Test
  void aKidTheMonthReproducesNeedsNoReviewAndNamesWhatWasChecked() {
    var check =
        compare(kid(HOLDING_PERIOD_SCENARIOS, PRINTED_COSTS), MONTHS_SCENARIOS, MONTHS_COSTS);

    assertThat(check.findings())
        .containsExactly(
            "✅ Põhiteave ei vaja ülevaatust (2017/653 art 15): Pohiteave TKF100 18.09.2026,"
                + " trükitud → 2026-09 (arvutus 50): 5 a Mõõdukas tootlus aastas 2,81% → 2,81%"
                + " (muutus 0,00 pp); 4 kulunäitajat samad");
    assertThat(check.nextSteps()).isEmpty();
    assertThat(check.needsAttention()).isFalse();
  }

  @Test
  void theModerateReturnRisingByMoreThanFivePointsFiresAReview() {
    var check =
        compare(
            kid(HOLDING_PERIOD_SCENARIOS, PRINTED_COSTS),
            withTheModerateReturn("0.0782"),
            MONTHS_COSTS);

    assertThat(check.findings())
        .containsExactly(
            "🔴 Põhiteave vajab ülevaatust (2017/653 art 15): Pohiteave TKF100 18.09.2026,"
                + " trükitud → 2026-09 (arvutus 50): 5 a Mõõdukas tootlus aastas 2,81% → 7,82%"
                + " (muutus +5,01 pp)");
    assertThat(check.nextSteps()).containsExactly(REVIEW_THE_KID);
    assertThat(check.needsAttention()).isTrue();
  }

  @Test
  void theModerateReturnFallingByMoreThanFivePointsFiresAReview() {
    var check =
        compare(
            kid(HOLDING_PERIOD_SCENARIOS, PRINTED_COSTS),
            withTheModerateReturn("-0.0220"),
            MONTHS_COSTS);

    assertThat(check.findings())
        .containsExactly(
            "🔴 Põhiteave vajab ülevaatust (2017/653 art 15): Pohiteave TKF100 18.09.2026,"
                + " trükitud → 2026-09 (arvutus 50): 5 a Mõõdukas tootlus aastas 2,81% → -2,20%"
                + " (muutus -5,01 pp)");
    assertThat(check.needsAttention()).isTrue();
  }

  @Test
  void theModerateReturnMovingByExactlyFivePointsDoesNotFireAReview() {
    var check =
        compare(
            kid(HOLDING_PERIOD_SCENARIOS, PRINTED_COSTS),
            withTheModerateReturn("0.0781"),
            MONTHS_COSTS);

    assertThat(check.findings())
        .containsExactly(
            "✅ Põhiteave ei vaja ülevaatust (2017/653 art 15): Pohiteave TKF100 18.09.2026,"
                + " trükitud → 2026-09 (arvutus 50): 5 a Mõõdukas tootlus aastas 2,81% → 7,81%"
                + " (muutus +5,00 pp); 4 kulunäitajat samad");
    assertThat(check.needsAttention()).isFalse();
  }

  @Test
  void aCostFigureDifferingAtPrintedPrecisionFiresAReviewAndOtherChangesStayInformation() {
    var check =
        compare(
            kid(HOLDING_PERIOD_SCENARIOS, PRINTED_COSTS),
            replace(MONTHS_SCENARIOS, scenario(5, UNFAVOURABLE, "8700", "-0.0293")),
            List.of(
                new PrintedCost(
                    1,
                    new BigDecimal("50"),
                    new BigDecimal("0.0051"),
                    new BigDecimal("0.0050"),
                    new BigDecimal("0.0000")),
                new PrintedCost(
                    5,
                    new BigDecimal("274"),
                    new BigDecimal("0.0052"),
                    new BigDecimal("0.0332"),
                    new BigDecimal("0.0281"))));

    assertThat(check.findings())
        .containsExactly(
            "🔴 Põhiteave vajab ülevaatust (2017/653 art 15): Pohiteave TKF100 18.09.2026,"
                + " trükitud → 2026-09 (arvutus 50): 1 a kulude mõju aastas 0,50% → 0,51%;"
                + " 5 a kulud kokku 273 € → 274 €",
            "Muud muutunud näitajad: 5 a Ebasoodne 8620 € → 8700 €");
    assertThat(check.nextSteps()).containsExactly(REVIEW_THE_KID);
    assertThat(check.needsAttention()).isTrue();
  }

  @Test
  void scenarioFiguresAndReturnsAroundCostsThatChangedAreReportedAsInformationOnly() {
    var check =
        compare(
            kid(
                HOLDING_PERIOD_SCENARIOS,
                List.of(
                    PRINTED_COSTS.getFirst(),
                    new DisclosedCost(
                        5,
                        new BigDecimal("273"),
                        new BigDecimal("0.0052"),
                        new BigDecimal("0.0320"),
                        new BigDecimal("0.0281")))),
            replace(withTheModerateReturn("0.0300"), scenario(5, UNFAVOURABLE, "8700", "-0.0270")),
            MONTHS_COSTS);

    assertThat(check.findings())
        .containsExactly(
            "✅ Põhiteave ei vaja ülevaatust (2017/653 art 15): Pohiteave TKF100 18.09.2026,"
                + " trükitud → 2026-09 (arvutus 50): 5 a Mõõdukas tootlus aastas 2,81% → 3,00%"
                + " (muutus +0,19 pp); 4 kulunäitajat samad",
            "Muud muutunud näitajad: 5 a Ebasoodne 8620 € → 8700 €; 5 a Ebasoodne tootlus"
                + " aastas -2,93% → -2,70%; 5 a tootlus enne kulusid 3,20% → 3,32%");
    assertThat(check.nextSteps()).isEmpty();
    assertThat(check.needsAttention()).isFalse();
  }

  @Test
  void aFigureTheKidPrintsThatTheMonthDoesNotHaveFiresAReview() {
    var check =
        compare(
            kid(
                Stream.concat(
                        HOLDING_PERIOD_SCENARIOS.stream(),
                        Stream.of(scenario(3, MODERATE, "10500", "0.0164")))
                    .toList(),
                Stream.concat(
                        PRINTED_COSTS.stream(),
                        Stream.of(
                            new DisclosedCost(
                                3,
                                new BigDecimal("160"),
                                new BigDecimal("0.0051"),
                                new BigDecimal("0.0215"),
                                new BigDecimal("0.0164"))))
                    .toList()),
            MONTHS_SCENARIOS,
            MONTHS_COSTS);

    assertThat(check.findings())
        .containsExactly(
            "🔴 Põhiteave vajab ülevaatust (2017/653 art 15): Pohiteave TKF100 18.09.2026,"
                + " trükitud → 2026-09 (arvutus 50): 3 a Mõõdukas 10500 € → kuu arvutuses puudub;"
                + " 3 a Mõõdukas tootlus aastas 1,64% → kuu arvutuses puudub; 3 a kulud kokku"
                + " 160 € → kuu arvutuses puudub; 3 a kulude mõju aastas 0,51% → kuu arvutuses"
                + " puudub; 3 a tootlus enne kulusid 2,15% → kuu arvutuses puudub; 3 a tootlus"
                + " pärast kulusid 1,64% → kuu arvutuses puudub");
    assertThat(check.needsAttention()).isTrue();
  }

  @Test
  void aKidWithoutTheModerateReturnAtTheHoldingPeriodCannotBeCheckedAndSaysSo() {
    var check =
        compare(
            kid(
                MONTHS_SCENARIOS.stream().filter(scenario -> scenario.horizonYears() == 1).toList(),
                PRINTED_COSTS),
            MONTHS_SCENARIOS,
            MONTHS_COSTS);

    assertThat(check.findings())
        .containsExactly(
            "🔴 Põhiteave vajab ülevaatust (2017/653 art 15): Pohiteave TKF100 18.09.2026,"
                + " trükitud → 2026-09 (arvutus 50): põhiteabes ei ole 5 a mõõduka stsenaariumi"
                + " tootlust, art 15 lg 2 p c jäi kontrollimata");
    assertThat(check.nextSteps()).containsExactly(REVIEW_THE_KID);
    assertThat(check.needsAttention()).isTrue();
  }

  @Test
  void aKidWithoutTheHoldingPeriodCostsCannotBeCheckedAndSaysSoInsteadOfCountingThemSame() {
    var check =
        compare(
            kid(HOLDING_PERIOD_SCENARIOS, List.of(PRINTED_COSTS.getFirst())),
            MONTHS_SCENARIOS,
            MONTHS_COSTS);

    assertThat(check.findings())
        .containsExactly(
            "🔴 Põhiteave vajab ülevaatust (2017/653 art 15): Pohiteave TKF100 18.09.2026,"
                + " trükitud → 2026-09 (arvutus 50): põhiteabes ei ole 5 a kulunäitajaid, nende"
                + " võrdlus jäi tegemata");
    assertThat(check.nextSteps()).containsExactly(REVIEW_THE_KID);
    assertThat(check.needsAttention()).isTrue();
  }

  @Test
  void aKidWithoutAnyCostsNamesBothMissingPeriods() {
    var check = compare(kid(HOLDING_PERIOD_SCENARIOS, List.of()), MONTHS_SCENARIOS, MONTHS_COSTS);

    assertThat(check.findings())
        .containsExactly(
            "🔴 Põhiteave vajab ülevaatust (2017/653 art 15): Pohiteave TKF100 18.09.2026,"
                + " trükitud → 2026-09 (arvutus 50): põhiteabes ei ole 1 a kulunäitajaid, nende"
                + " võrdlus jäi tegemata; põhiteabes ei ole 5 a kulunäitajaid, nende võrdlus jäi"
                + " tegemata");
    assertThat(check.needsAttention()).isTrue();
  }

  @Test
  void noKidInForceRecordedAsksForItsPrintedFiguresUntilTheyAreRecorded() {
    var check = KidInForceCheck.noKidInForceRecorded(SEPTEMBER);

    assertThat(check.findings())
        .containsExactly(
            "🟡 Kehtiva põhiteabe trükitud näitajad puuduvad: 2026-09 (arvutus 50) jäi"
                + " põhiteabega võrdlemata (2017/653 art 15)");
    assertThat(check.nextSteps())
        .containsExactly(
            "Next: kanna kehtiva põhiteabe trükitud näitajad tabelisse"
                + " investment_kid_disclosure");
    assertThat(check.needsAttention()).isTrue();
  }

  private static KidInForceCheck compare(
      KidDisclosure kid, List<PrintedScenario> monthsScenarios, List<PrintedCost> monthsCosts) {
    return KidInForceCheck.compare(
        SEPTEMBER, HOLDING_PERIOD_YEARS, kid, monthsScenarios, monthsCosts);
  }

  private static KidDisclosure kid(List<PrintedScenario> scenarios, List<DisclosedCost> costs) {
    return new KidDisclosure(DOCUMENT, LocalDate.of(2026, 9, 18), scenarios, costs);
  }

  private static List<PrintedScenario> withTheModerateReturn(String averageReturnPerYear) {
    return replace(MONTHS_SCENARIOS, scenario(5, MODERATE, "11480", averageReturnPerYear));
  }

  private static List<PrintedScenario> replace(
      List<PrintedScenario> scenarios, PrintedScenario replacement) {
    return scenarios.stream()
        .map(
            scenario ->
                scenario.horizonYears() == replacement.horizonYears()
                        && scenario.scenario() == replacement.scenario()
                    ? replacement
                    : scenario)
        .toList();
  }

  private static PrintedScenario scenario(
      int horizonYears, ScenarioKind kind, String amountEur, String averageReturnPerYear) {
    return new PrintedScenario(
        horizonYears, kind, new BigDecimal(amountEur), new BigDecimal(averageReturnPerYear));
  }
}
