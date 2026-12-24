package ee.tuleva.onboarding.investment.kid;

import static ee.tuleva.onboarding.investment.kid.ScenarioKind.MODERATE;
import static ee.tuleva.onboarding.notification.OperationsNotificationService.Channel.INVESTMENT;
import static ee.tuleva.onboarding.notification.OperationsNotificationService.Severity.INFO;
import static ee.tuleva.onboarding.notification.OperationsNotificationService.Severity.WARNING;
import static ee.tuleva.onboarding.tulevafund.TulevaFund.TKF100;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.verify;

import ee.tuleva.onboarding.comparisons.fundvalue.persistence.JdbcFundValueRepository;
import ee.tuleva.onboarding.investment.MarketDataStackConfiguration;
import ee.tuleva.onboarding.investment.SettableClock;
import ee.tuleva.onboarding.notification.OperationsNotificationService;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.ZoneId;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.TestPropertySource;

@DataJpaTest
@TestPropertySource(properties = "investment.kid.digest.enabled=true")
@Import(MarketDataStackConfiguration.class)
class KidInForceReviewIT {

  private static final Instant NOW = Instant.parse("2026-10-22T09:00:00Z");
  private static final BigDecimal MORE_THAN_FIVE_PERCENTAGE_POINTS = new BigDecimal("0.0501");

  @Autowired private KidCalculationService service;
  @Autowired private KidCalculationNotifier notifier;
  @Autowired private KidPrintedFiguresRepository printedFigures;
  @Autowired private KidCalculationRepository calculations;
  @Autowired private JdbcFundValueRepository fundValues;
  @Autowired private JdbcClient jdbcClient;

  @Autowired private OperationsNotificationService notificationService;
  @Autowired private SettableClock clock;

  @BeforeEach
  void everyMonthHasPricesAndAnOcfInForce() {
    clock.fixAt(NOW, ZoneId.of("Europe/Tallinn"));
    fundValues.saveAll(SyntheticIndexSeries.weekdayCloses("MSCI_ACWI"));
    KidOcfFigures.inForceFrom(jdbcClient, LocalDate.of(2025, 12, 1), "0.00500000");
  }

  @AfterEach
  void resetTheClock() {
    clock.reset();
  }

  @Test
  void
      aKidWhoseModerateReturnTheMonthMissesByMoreThanFivePointsTurnsTheDigestRedUntilANewKidMatches() {
    var runs = service.calculateTheMissingMonths();
    var september = calculationIdOfSeptember();
    KidDisclosures.record(
        jdbcClient,
        TKF100,
        LocalDate.of(2026, 9, 18),
        "Pohiteave TKF100 18.09.2026",
        holdingPeriodScenariosWithTheModerateReturnMovedBy(
            september, MORE_THAN_FIVE_PERCENTAGE_POINTS),
        printedCostsOf(september));

    notifier.notifyRuns(runs);

    verify(notificationService)
        .sendMessage(
            argThat(
                text ->
                    text.contains(
                            "🔴 Põhiteave vajab ülevaatust (2017/653 art 15): Pohiteave TKF100"
                                + " 18.09.2026, trükitud → 2026-09 (arvutus %d): 5 a Mõõdukas"
                                    .formatted(september))
                        && text.contains("(muutus -5,01 pp)")
                        && text.endsWith(
                            "Next: vaata põhiteave üle (2017/653 art 15); uue põhiteabe trükitud"
                                + " näitajad kanna tabelisse investment_kid_disclosure")),
            eq(INVESTMENT),
            eq(WARNING));

    clearInvocations(notificationService);
    KidDisclosures.record(
        jdbcClient,
        TKF100,
        LocalDate.of(2026, 10, 20),
        "Pohiteave TKF100 20.10.2026",
        holdingPeriodScenariosWithTheModerateReturnMovedBy(september, BigDecimal.ZERO),
        printedCostsOf(september));

    notifier.notifyRuns(runs);

    verify(notificationService)
        .sendMessage(
            argThat(
                text ->
                    text.contains(
                        "✅ Põhiteave ei vaja ülevaatust (2017/653 art 15): Pohiteave TKF100"
                            + " 20.10.2026, trükitud → 2026-09 (arvutus %d)".formatted(september))),
            eq(INVESTMENT),
            eq(INFO));
  }

  @Test
  void aKidWhoseCostTheMonthPrintsOneEuroDifferentlyTurnsTheDigestRed() {
    var runs = service.calculateTheMissingMonths();
    var september = calculationIdOfSeptember();
    var costs = printedCostsOf(september);
    var holdingPeriodCost = costs.getLast();
    KidDisclosures.record(
        jdbcClient,
        TKF100,
        LocalDate.of(2026, 9, 18),
        "Pohiteave TKF100 18.09.2026",
        holdingPeriodScenariosWithTheModerateReturnMovedBy(september, BigDecimal.ZERO),
        List.of(
            costs.getFirst(),
            new DisclosedCost(
                holdingPeriodCost.horizonYears(),
                holdingPeriodCost.totalCostsEur().add(BigDecimal.ONE),
                holdingPeriodCost.annualCostImpact(),
                null,
                null)));

    notifier.notifyRuns(runs);

    verify(notificationService)
        .sendMessage(
            argThat(
                text ->
                    text.contains(
                        "(arvutus %d): 5 a kulud kokku %s € → %s €"
                            .formatted(
                                september,
                                holdingPeriodCost.totalCostsEur().add(BigDecimal.ONE),
                                holdingPeriodCost.totalCostsEur()))),
            eq(INVESTMENT),
            eq(WARNING));
  }

  @Test
  void aRunThatStoredOnlyAnOlderMonthComparesTheFundsNewestCompleteMonth() {
    service.calculateTheMissingMonths();
    var september = calculationIdOfSeptember();
    KidDisclosures.record(
        jdbcClient,
        TKF100,
        LocalDate.of(2026, 9, 18),
        "Pohiteave TKF100 18.09.2026",
        holdingPeriodScenariosWithTheModerateReturnMovedBy(september, BigDecimal.ZERO),
        printedCostsOf(september));

    notifier.notifyRuns(List.of(KidFundRun.ran(TKF100, List.of(storedJanuary()))));

    verify(notificationService)
        .sendMessage(
            argThat(
                text ->
                    text.contains(
                        "✅ Põhiteave ei vaja ülevaatust (2017/653 art 15): Pohiteave TKF100"
                            + " 18.09.2026, trükitud → 2026-09 (arvutus %d)".formatted(september))),
            eq(INVESTMENT),
            eq(INFO));
  }

  @Test
  void aRefusedNewestMonthIsPassedOverForTheFundsNewestCompleteMonth() {
    jdbcClient
        .sql("DELETE FROM index_values WHERE key = 'MSCI_ACWI' AND date >= DATE '2026-10-09'")
        .update();
    clock.fixAt(Instant.parse("2026-11-03T09:00:00Z"), ZoneId.of("Europe/Tallinn"));
    var runs = service.calculateTheMissingMonths();
    var september = calculationIdOfSeptember();
    KidDisclosures.record(
        jdbcClient,
        TKF100,
        LocalDate.of(2026, 9, 18),
        "Pohiteave TKF100 18.09.2026",
        holdingPeriodScenariosWithTheModerateReturnMovedBy(september, BigDecimal.ZERO),
        printedCostsOf(september));

    notifier.notifyRuns(runs);

    verify(notificationService)
        .sendMessage(
            argThat(
                text ->
                    text.contains(
                        "✅ Põhiteave ei vaja ülevaatust (2017/653 art 15): Pohiteave TKF100"
                            + " 18.09.2026, trükitud → 2026-09 (arvutus %d)".formatted(september))),
            eq(INVESTMENT),
            eq(WARNING));
  }

  @Test
  void aMonthWithNoKidInForceRecordedSaysTheComparisonWasNotMade() {
    notifier.notifyRuns(service.calculateTheMissingMonths());

    verify(notificationService)
        .sendMessage(
            argThat(
                text ->
                    text.contains(
                            "🟡 Kehtiva põhiteabe trükitud näitajad puuduvad: 2026-09 (arvutus %d)"
                                .formatted(calculationIdOfSeptember()))
                        && text.endsWith(
                            "Next: kanna kehtiva põhiteabe trükitud näitajad tabelisse"
                                + " investment_kid_disclosure")),
            eq(INVESTMENT),
            eq(WARNING));
  }

  private List<PrintedScenario> holdingPeriodScenariosWithTheModerateReturnMovedBy(
      long calculationId, BigDecimal move) {
    return printedFigures.findPrintedScenarios(List.of(calculationId)).get(calculationId).stream()
        .filter(scenario -> scenario.horizonYears() == 5)
        .map(
            scenario ->
                scenario.scenario() == MODERATE
                    ? new PrintedScenario(
                        scenario.horizonYears(),
                        scenario.scenario(),
                        scenario.amountEur(),
                        scenario.averageReturnPerYear().add(move))
                    : scenario)
        .toList();
  }

  private List<DisclosedCost> printedCostsOf(long calculationId) {
    return printedFigures.findPrintedCosts(List.of(calculationId)).get(calculationId).stream()
        .map(
            cost ->
                new DisclosedCost(
                    cost.horizonYears(), cost.totalCostsEur(), cost.annualCostImpact(), null, null))
        .toList();
  }

  private StoredKidCalculation storedJanuary() {
    return calculations.findLatest(TKF100, YearMonth.of(2026, 1)).orElseThrow();
  }

  private long calculationIdOfSeptember() {
    return jdbcClient
        .sql(
            "SELECT id FROM investment_kid_calculation"
                + " WHERE calculation_month = DATE '2026-09-01'")
        .query(Long.class)
        .single();
  }
}
