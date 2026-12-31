package ee.tuleva.onboarding.investment.kid;

import static ee.tuleva.onboarding.investment.kid.ScenarioKind.FAVOURABLE;
import static ee.tuleva.onboarding.investment.kid.ScenarioKind.MODERATE;
import static ee.tuleva.onboarding.investment.kid.ScenarioKind.STRESS;
import static ee.tuleva.onboarding.investment.kid.ScenarioKind.UNFAVOURABLE;
import static ee.tuleva.onboarding.tulevafund.TulevaFund.TKF100;
import static ee.tuleva.onboarding.tulevafund.TulevaFund.TUK75;
import static org.assertj.core.api.Assertions.assertThat;

import ee.tuleva.onboarding.investment.MarketDataStackConfiguration;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;

@DataJpaTest
@Import(MarketDataStackConfiguration.class)
class KidDisclosureRepositoryIT {

  private static final List<DisclosedCost> COSTS =
      List.of(
          new DisclosedCost(1, new BigDecimal("50"), new BigDecimal("0.0050"), null, null),
          new DisclosedCost(
              5,
              new BigDecimal("273"),
              new BigDecimal("0.0052"),
              new BigDecimal("0.0332"),
              new BigDecimal("0.0281")));

  @Autowired private KidDisclosureRepository disclosures;
  @Autowired private JdbcClient jdbcClient;

  @Test
  void theKidInForceOnADayIsTheFundsLatestDisclosedByThenWithItsPrintedFigures() {
    KidDisclosures.record(
        jdbcClient,
        TKF100,
        LocalDate.of(2026, 2, 27),
        "Pohiteave TKF100 27.02.2026",
        List.of(scenario(MODERATE, "10900", "0.0174")),
        COSTS);
    KidDisclosures.record(
        jdbcClient,
        TKF100,
        LocalDate.of(2026, 9, 18),
        "Pohiteave TKF100 18.09.2026",
        List.of(
            scenario(FAVOURABLE, "19250", "0.1399"),
            scenario(STRESS, "5290", "-0.1196"),
            scenario(MODERATE, "11480", "0.0281"),
            scenario(UNFAVOURABLE, "8620", "-0.0293")),
        COSTS);
    KidDisclosures.record(
        jdbcClient,
        TKF100,
        LocalDate.of(2026, 10, 23),
        "Pohiteave TKF100 23.10.2026",
        List.of(scenario(MODERATE, "11600", "0.0302")),
        COSTS);
    KidDisclosures.record(
        jdbcClient,
        TUK75,
        LocalDate.of(2026, 10, 1),
        "Pohiteave TUK75 01.10.2026",
        List.of(scenario(MODERATE, "12000", "0.0371")),
        COSTS);

    assertThat(disclosures.findInForceOn(TKF100, LocalDate.of(2026, 10, 22)))
        .contains(
            new KidDisclosure(
                "Pohiteave TKF100 18.09.2026",
                LocalDate.of(2026, 9, 18),
                List.of(
                    scenario(STRESS, "5290", "-0.1196"),
                    scenario(UNFAVOURABLE, "8620", "-0.0293"),
                    scenario(MODERATE, "11480", "0.0281"),
                    scenario(FAVOURABLE, "19250", "0.1399")),
                COSTS));
  }

  @Test
  void aCorrectionRecordedForTheSameDayReplacesTheRowEnteredBeforeIt() {
    KidDisclosures.record(
        jdbcClient,
        TKF100,
        LocalDate.of(2026, 9, 18),
        "Pohiteave TKF100 18.09.2026",
        List.of(scenario(MODERATE, "11840", "0.0281")),
        COSTS);
    KidDisclosures.record(
        jdbcClient,
        TKF100,
        LocalDate.of(2026, 9, 18),
        "Pohiteave TKF100 18.09.2026",
        List.of(scenario(MODERATE, "11480", "0.0281")),
        COSTS);

    assertThat(disclosures.findInForceOn(TKF100, LocalDate.of(2026, 10, 22)))
        .map(KidDisclosure::scenarios)
        .contains(List.of(scenario(MODERATE, "11480", "0.0281")));
  }

  @Test
  void theFundsPrintedScenarioHistoryIsEveryKidsScenariosAtItsDateWithTheCorrectionEnteredLast() {
    KidDisclosures.record(
        jdbcClient,
        TKF100,
        LocalDate.of(2026, 2, 27),
        "Pohiteave TKF100 27.02.2026",
        List.of(scenario(MODERATE, "10900", "0.0174")),
        COSTS);
    KidDisclosures.record(
        jdbcClient,
        TKF100,
        LocalDate.of(2026, 9, 18),
        "Pohiteave TKF100 18.09.2026",
        List.of(scenario(MODERATE, "11840", "0.0281")),
        COSTS);
    KidDisclosures.record(
        jdbcClient,
        TKF100,
        LocalDate.of(2026, 9, 18),
        "Pohiteave TKF100 18.09.2026",
        List.of(scenario(STRESS, "5290", "-0.1196"), scenario(MODERATE, "11480", "0.0281")),
        COSTS);
    KidDisclosures.record(
        jdbcClient,
        TUK75,
        LocalDate.of(2026, 10, 1),
        "Pohiteave TUK75 01.10.2026",
        List.of(scenario(MODERATE, "12000", "0.0371")),
        COSTS);

    assertThat(disclosures.findPrintedScenarioHistory(TKF100, LocalDate.of(2026, 12, 22)))
        .containsExactlyInAnyOrder(
            ScenarioHistoryRow.ofKid(
                LocalDate.of(2026, 2, 27), scenario(MODERATE, "10900", "0.0174")),
            ScenarioHistoryRow.ofKid(
                LocalDate.of(2026, 9, 18), scenario(STRESS, "5290", "-0.1196")),
            ScenarioHistoryRow.ofKid(
                LocalDate.of(2026, 9, 18), scenario(MODERATE, "11480", "0.0281")));
  }

  @Test
  void aKidRecordedAheadOfItsDateJoinsThePrintedScenarioHistoryOnThatDate() {
    KidDisclosures.record(
        jdbcClient,
        TKF100,
        LocalDate.of(2027, 1, 12),
        "Pohiteave TKF100 12.01.2027",
        List.of(scenario(MODERATE, "17120", "0.1135")),
        COSTS);

    assertThat(disclosures.findPrintedScenarioHistory(TKF100, LocalDate.of(2027, 1, 11))).isEmpty();
    assertThat(disclosures.findPrintedScenarioHistory(TKF100, LocalDate.of(2027, 1, 12)))
        .containsExactly(
            ScenarioHistoryRow.ofKid(
                LocalDate.of(2027, 1, 12), scenario(MODERATE, "17120", "0.1135")));
  }

  @Test
  void aFundWithNoRecordedKidHasNoPrintedScenarioHistory() {
    assertThat(disclosures.findPrintedScenarioHistory(TKF100, LocalDate.of(2026, 12, 22)))
        .isEmpty();
  }

  @Test
  void beforeTheFundsFirstRecordedKidNoneIsInForce() {
    KidDisclosures.record(
        jdbcClient,
        TKF100,
        LocalDate.of(2026, 9, 18),
        "Pohiteave TKF100 18.09.2026",
        List.of(scenario(MODERATE, "11480", "0.0281")),
        COSTS);

    assertThat(disclosures.findInForceOn(TKF100, LocalDate.of(2026, 9, 17))).isEmpty();
  }

  private static PrintedScenario scenario(
      ScenarioKind kind, String amountEur, String averageReturnPerYear) {
    return new PrintedScenario(
        5, kind, new BigDecimal(amountEur), new BigDecimal(averageReturnPerYear));
  }
}
