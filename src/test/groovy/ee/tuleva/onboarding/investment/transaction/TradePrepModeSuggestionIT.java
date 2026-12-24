package ee.tuleva.onboarding.investment.transaction;

import static ee.tuleva.onboarding.investment.transaction.InstrumentType.ETF;
import static ee.tuleva.onboarding.investment.transaction.OrderStatus.SENT;
import static ee.tuleva.onboarding.investment.transaction.OrderVenue.SEB;
import static ee.tuleva.onboarding.investment.transaction.TransactionMode.BUY;
import static ee.tuleva.onboarding.investment.transaction.TransactionMode.REBALANCE;
import static ee.tuleva.onboarding.notification.OperationsNotificationService.Channel.INVESTMENT;
import static ee.tuleva.onboarding.tulevafund.TulevaFund.TUK00;
import static ee.tuleva.onboarding.tulevafund.TulevaFund.TUV100;
import static java.math.BigDecimal.ZERO;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.BDDMockito.then;

import ee.tuleva.onboarding.investment.InvestmentStackConfiguration;
import ee.tuleva.onboarding.investment.config.InstrumentTradingExceptions;
import ee.tuleva.onboarding.investment.epis.SettlementTimingWarningService;
import ee.tuleva.onboarding.investment.portfolio.FundLimit;
import ee.tuleva.onboarding.investment.portfolio.FundLimitRepository;
import ee.tuleva.onboarding.investment.portfolio.ModelPortfolioAllocation;
import ee.tuleva.onboarding.investment.portfolio.ModelPortfolioAllocationRepository;
import ee.tuleva.onboarding.investment.portfolio.PositionLimit;
import ee.tuleva.onboarding.investment.portfolio.PositionLimitRepository;
import ee.tuleva.onboarding.investment.transaction.TradePrepSummaryNotifier.PreparedFund;
import ee.tuleva.onboarding.notification.OperationsNotificationService;
import ee.tuleva.onboarding.tulevafund.TulevaFund;
import jakarta.persistence.EntityManager;
import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

@DataJpaTest
@Import({
  InvestmentStackConfiguration.class,
  ModeSuggester.class,
  TradePrepSummaryNotifier.class,
  TransactionParameterLoader.class,
  InstrumentTradingSettings.class,
  InstrumentTradingExceptions.class
})
@TestPropertySource(properties = "investment-operations.trade-page-url=https://ops.example/trades")
class TradePrepModeSuggestionIT {

  private static final ZoneId TALLINN = ZoneId.of("Europe/Tallinn");
  private static final String WORLD = "IE00BFG1TM61";
  private static final String NEW_WORLD = "IE000I9HGDZ3";
  private static final String EMERGING = "IE00BMDBMY19";
  private static final LocalDate PREVIOUS_MODEL = LocalDate.of(2026, 6, 1);
  private static final LocalDate NEW_MODEL = LocalDate.of(2026, 11, 2);
  private static final LocalDate TRADE_DATE = LocalDate.of(2026, 12, 9);
  private static final LocalDate IN_THE_REBALANCE_WARNING = LocalDate.of(2027, 1, 20);
  private static final LocalDate FIRST_WARNING_DAY = LocalDate.of(2027, 1, 18);
  private static final LocalDate DEADLINE = LocalDate.of(2027, 2, 2);

  @MockitoBean SettlementTimingWarningService settlementTimingWarningService;

  @Autowired ModeSuggester modeSuggester;
  @Autowired TradePrepSummaryNotifier summaryNotifier;
  @Autowired ModelPortfolioAllocationRepository allocationRepository;
  @Autowired FundLimitRepository fundLimitRepository;
  @Autowired PositionLimitRepository positionLimitRepository;
  @Autowired TransactionParameterLoader parameterLoader;
  @Autowired TransactionBatchRepository batchRepository;
  @Autowired TransactionOrderRepository orderRepository;
  @Autowired TransactionCommandRepository commandRepository;
  @Autowired TransactionAuditEventRepository auditEventRepository;
  @Autowired OperationsNotificationService notificationService;
  @Autowired JdbcClient jdbcClient;
  @Autowired EntityManager entityManager;

  @Test
  void aNewModelTheFundIsStillOutsideOf_beforeItsRebalanceWarning_letsTheCashDecide() {
    givenTuv100ModelSwitchesToNewWorld();
    givenNav(LocalDate.of(2026, 12, 8), Map.of(WORLD, "790000", EMERGING, "200000"));

    assertThat(modeSuggester.suggest(tuv100WithFreeCash("80000"), TRADE_DATE).mode())
        .isEqualTo(SuggestedMode.BUY);
  }

  @Test
  void aNewModelTheFundIsStillOutsideOf_inItsRebalanceWarning_suggestsRebalanceOverBuy() {
    givenTuv100ModelSwitchesToNewWorld();
    givenNav(LocalDate.of(2027, 1, 19), Map.of(WORLD, "790000", EMERGING, "200000"));

    assertThat(modeSuggester.suggest(tuv100WithFreeCash("80000"), IN_THE_REBALANCE_WARNING))
        .isEqualTo(
            new ModeSuggestion(
                SuggestedMode.REBALANCE,
                "The model portfolio of 02.11.2026 is not rebalanced yet and no Rebalance orders"
                    + " were sent: deadline 02.02.2027"));
  }

  @Test
  void aNewModelTheFundIsStillOutsideOf_suggestsRebalanceFromTheFirstWarningDay_notTheDayBefore() {
    givenTuv100ModelSwitchesToNewWorld();
    givenNav(LocalDate.of(2027, 1, 15), Map.of(WORLD, "790000", EMERGING, "200000"));

    assertThat(
            modeSuggester
                .suggest(tuv100WithFreeCash("80000"), FIRST_WARNING_DAY.minusDays(1))
                .mode())
        .isEqualTo(SuggestedMode.BUY);
    assertThat(modeSuggester.suggest(tuv100WithFreeCash("80000"), FIRST_WARNING_DAY).mode())
        .isEqualTo(SuggestedMode.REBALANCE);
  }

  @Test
  void aNewModelTheFundIsStillOutsideOf_onAndAfterItsDeadline_stillSuggestsRebalance() {
    givenTuv100ModelSwitchesToNewWorld();
    givenNav(LocalDate.of(2027, 2, 1), Map.of(WORLD, "790000", EMERGING, "200000"));

    assertThat(modeSuggester.suggest(tuv100WithFreeCash("80000"), DEADLINE).mode())
        .isEqualTo(SuggestedMode.REBALANCE);
    assertThat(modeSuggester.suggest(tuv100WithFreeCash("80000"), DEADLINE.plusDays(1)).mode())
        .isEqualTo(SuggestedMode.REBALANCE);
  }

  @Test
  void aPositionOverItsStoredHardLimit_beforeTheModelsRebalanceWarning_suggestsRebalanceOverSell() {
    givenTuv100ModelSwitchesToNewWorld();
    givenNav(LocalDate.of(2026, 12, 8), Map.of(WORLD, "790000", EMERGING, "230000"));
    givenLimits(NEW_MODEL, Map.of(NEW_WORLD, "85", EMERGING, "22"));

    assertThat(modeSuggester.suggest(tuv100HoldingEmerging("230000", "-1000"), TRADE_DATE))
        .isEqualTo(
            new ModeSuggestion(
                SuggestedMode.REBALANCE,
                "IE00BMDBMY19 is over its hard limit: 23.00% of the fund's NAV, hard limit 22.00%;"
                    + " Free cash EUR -1,000.00 is below zero"));
  }

  @Test
  void aPositionWithinItsStoredHardLimit_beforeTheModelsRebalanceWarning_leavesAShortfallToSell() {
    givenTuv100ModelSwitchesToNewWorld();
    givenNav(LocalDate.of(2026, 12, 8), Map.of(WORLD, "790000", EMERGING, "220000"));
    givenLimits(NEW_MODEL, Map.of(NEW_WORLD, "85", EMERGING, "22"));

    assertThat(modeSuggester.suggest(tuv100HoldingEmerging("220000", "-1000"), TRADE_DATE).mode())
        .isEqualTo(SuggestedMode.SELL);
  }

  @Test
  void onceTheRebalanceOrdersAreSent_theCashDecidesAgain() {
    givenTuv100ModelSwitchesToNewWorld();
    givenNav(LocalDate.of(2027, 1, 19), Map.of(WORLD, "790000", EMERGING, "200000"));
    givenASentOrderOfARebalanceRun(LocalDate.of(2027, 1, 18));

    assertThat(modeSuggester.suggest(tuv100WithFreeCash("80000"), IN_THE_REBALANCE_WARNING).mode())
        .isEqualTo(SuggestedMode.BUY);
  }

  @Test
  void aNavBackInLineWithTheNewModel_closesTheRebalance() {
    givenTuv100ModelSwitchesToNewWorld();
    givenNav(LocalDate.of(2027, 1, 19), Map.of(NEW_WORLD, "790000", EMERGING, "200000"));

    assertThat(modeSuggester.suggest(tuv100WithFreeCash("80000"), IN_THE_REBALANCE_WARNING).mode())
        .isEqualTo(SuggestedMode.BUY);
  }

  @Test
  void theSummaryReadsTheStoredChecksAndCountsTheDaysCalculationsAsVersions() {
    givenACalculationOf(TUV100, TRADE_DATE);
    TransactionCommand command = givenACalculationOf(TUV100, TRADE_DATE);
    command.setSuggestedMode(SuggestedMode.BUY);
    TransactionBatch batch =
        batchRepository.save(
            TransactionBatch.builder()
                .fund(TUV100)
                .createdBy("operator")
                .status(BatchStatus.DRAFT)
                .metadata(Map.of("mode", "BUY"))
                .build());
    TransactionOrder order =
        orderRepository.save(
            TransactionOrder.builder()
                .batch(batch)
                .fund(TUV100)
                .instrumentIsin(NEW_WORLD)
                .transactionType(TransactionType.BUY)
                .instrumentType(ETF)
                .orderVenue(SEB)
                .orderAmount(new BigDecimal("60000.00"))
                .build());
    auditEventRepository.save(
        TransactionAuditEvent.builder()
            .batch(batch)
            .eventType("CALCULATION_COMPLETED")
            .actor("operator")
            .payload(
                Map.of(
                    PreTradeCheckResult.PAYLOAD_KEY,
                    new PreTradeCheckResult(
                            List.of(
                                PreTradeFinding.warning(
                                    PreTradeCheck.ORDER_SIZE,
                                    PreTradeFindingKind.QUANTITY_PRICE_MISMATCH,
                                    NEW_WORLD,
                                    "Quantity × price differs from the amount")),
                            new ModelDistance(new BigDecimal("0.046"), new BigDecimal("0.003")),
                            null)
                        .payload()))
            .build());
    TransactionCommand noTradesCommand = givenACalculationOf(TUK00, TRADE_DATE);

    summaryNotifier.notifyReady(
        List.of(
            new PreparedFund(command, new ProcessCommandResult(batch, List.of(order))),
            new PreparedFund(
                noTradesCommand,
                new CommandOutcome.NoTrades(
                    new ModeSuggestion(
                        SuggestedMode.NO_TRADES,
                        "Free cash EUR 10.00 is below the minimum transaction EUR 50.00")))));

    then(notificationService)
        .should()
        .sendMessage(
            """
            Trades 09.12 · version 2 is ready
            TUV100 Buy · 1 order · ≈ EUR 60,000.00 · distance from model 4.60 → 0.30 pp
            TUK00 · no trades: Free cash EUR 10.00 is below the minimum transaction EUR 50.00
            Inputs: all present. Checks: no errors, 1 warning (TUV100 C5: Quantity × price \
            differs from the amount).
            Open the confirmation page: https://ops.example/trades""",
            INVESTMENT);
  }

  @Test
  void aCommandThatNeededNoTrades_answersWithItsRecordedReason() {
    TransactionCommand command =
        commandRepository.save(
            TransactionCommand.builder()
                .fund(TUK00)
                .suggestedMode(SuggestedMode.NO_TRADES)
                .asOfDate(TRADE_DATE)
                .status(CommandStatus.CALCULATED)
                .build());
    Map<String, Object> payload =
        Map.of("summary", Map.of("noTradeReason", "Free cash EUR 10.00 is below the minimum"));
    auditEventRepository.save(
        TransactionAuditEvent.builder()
            .eventType(TransactionAuditEvent.NO_TRADES_SUGGESTED)
            .dedupKey(String.valueOf(command.getId()))
            .actor("operator")
            .payload(payload)
            .build());
    entityManager.flush();
    entityManager.clear();

    TransactionCommand stored = commandRepository.findById(command.getId()).orElseThrow();

    assertThat(stored.getMode()).isNull();
    assertThat(TransactionAuditEvent.snapshotOf(stored, auditEventRepository)).isEqualTo(payload);
  }

  @Test
  void aRunWhereEveryFundStopped_postsNoSummary() {
    TransactionCommand command = givenACalculationOf(TUV100, TRADE_DATE);

    summaryNotifier.notifyReady(
        List.of(
            new PreparedFund(
                command, new CommandOutcome.StoppedByInputGates(TUV100, TRADE_DATE, List.of()))));

    then(notificationService).shouldHaveNoInteractions();
  }

  @Test
  void aRunTheDashboardStarted_postsNoSummary_sinceTheDashboardPostsOneForTheWholeVersion() {
    TransactionCommand command = givenACalculationOf(TUV100, TRADE_DATE);
    TransactionBatch batch =
        batchRepository.save(
            TransactionBatch.builder()
                .fund(TUV100)
                .createdBy("operator")
                .status(BatchStatus.DRAFT)
                .metadata(Map.of("mode", "BUY"))
                .build());

    summaryNotifier.notifyReady(
        List.of(new PreparedFund(command, new ProcessCommandResult(batch, List.of()))),
        new Actor.StatementOperator("operator@tuleva.ee", "Test Operator", "statement-1"));

    then(notificationService).shouldHaveNoInteractions();
  }

  @Test
  void aRunAnAdminTokenStarted_stillPostsItsSummary() {
    TransactionCommand command = givenACalculationOf(TUV100, TRADE_DATE);
    command.setSuggestedMode(SuggestedMode.BUY);
    TransactionBatch batch =
        batchRepository.save(
            TransactionBatch.builder()
                .fund(TUV100)
                .createdBy("operator")
                .status(BatchStatus.DRAFT)
                .metadata(Map.of("mode", "BUY"))
                .build());

    summaryNotifier.notifyReady(
        List.of(new PreparedFund(command, new ProcessCommandResult(batch, List.of()))),
        new Actor.TokenOperator("operator-7"));

    then(notificationService)
        .should()
        .sendMessage(
            """
            Trades 09.12 · version 1 is ready
            TUV100 Buy · no trades
            Inputs: all present. Checks: no errors, no warnings. Not recorded for TUV100.
            Open the confirmation page: https://ops.example/trades""",
            INVESTMENT);
  }

  @Test
  void aScheduledRunWhereEveryCalculationFailed_postsASummarySayingSo_withEachFundsStoredReason() {
    TransactionCommand tuv100 = givenAFailedCalculationOf(TUV100, "Price missing: isin=" + WORLD);
    TransactionCommand tuk00 = givenAFailedCalculationOf(TUK00, "Fund limit missing: fund=TUK00");

    summaryNotifier.notifyReady(
        List.of(
            new PreparedFund(tuv100, new CommandOutcome.Failed()),
            new PreparedFund(tuk00, new CommandOutcome.Failed())));

    then(notificationService)
        .should()
        .sendMessage(
            """
            Trades 09.12 · calculation failed, nothing is ready
            TUV100 · calculation failed: Price missing: isin=IE00BFG1TM61
            TUK00 · calculation failed: Fund limit missing: fund=TUK00
            Inputs: all present.""",
            INVESTMENT);
  }

  @Test
  void
      aCalculationFailingInARunTheDashboardStarted_postsNothing_sinceTheTradesPageShowsTheStoredReason() {
    TransactionCommand tuv100 = givenAFailedCalculationOf(TUV100, "Price missing: isin=" + WORLD);

    summaryNotifier.notifyReady(
        List.of(new PreparedFund(tuv100, new CommandOutcome.Failed())),
        new Actor.StatementOperator("operator@tuleva.ee", "Test Operator", "statement-1"));

    then(notificationService).shouldHaveNoInteractions();
  }

  private TransactionCommand givenAFailedCalculationOf(TulevaFund fund, String errorMessage) {
    return commandRepository.save(
        TransactionCommand.builder()
            .fund(fund)
            .asOfDate(TRADE_DATE)
            .status(CommandStatus.FAILED)
            .errorMessage(errorMessage)
            .build());
  }

  private TransactionCommand givenACalculationOf(TulevaFund fund, LocalDate asOfDate) {
    return commandRepository.save(
        TransactionCommand.builder()
            .fund(fund)
            .mode(BUY)
            .asOfDate(asOfDate)
            .status(CommandStatus.CALCULATED)
            .build());
  }

  private void givenASentOrderOfARebalanceRun(LocalDate orderDate) {
    var batch =
        batchRepository.save(
            TransactionBatch.builder()
                .fund(TUV100)
                .createdBy("operator")
                .status(BatchStatus.SENT)
                .metadata(Map.of("mode", REBALANCE.name()))
                .build());
    orderRepository.save(
        TransactionOrder.builder()
            .batch(batch)
            .fund(TUV100)
            .instrumentIsin(NEW_WORLD)
            .transactionType(TransactionType.BUY)
            .instrumentType(ETF)
            .orderVenue(SEB)
            .orderQuantity(new BigDecimal("100"))
            .orderStatus(SENT)
            .orderTimestamp(orderDate.atTime(15, 0).atZone(TALLINN).toInstant())
            .build());
    commandRepository.save(
        TransactionCommand.builder()
            .fund(TUV100)
            .mode(REBALANCE)
            .asOfDate(orderDate)
            .status(CommandStatus.CALCULATED)
            .batchId(batch.getId())
            .build());
  }

  private void givenTuv100ModelSwitchesToNewWorld() {
    givenModel(PREVIOUS_MODEL, Map.of(WORLD, "0.80", EMERGING, "0.20"));
    givenModel(NEW_MODEL, Map.of(NEW_WORLD, "0.80", EMERGING, "0.20", WORLD, "0"));
  }

  private void givenModel(LocalDate effectiveDate, Map<String, String> weights) {
    weights.forEach(
        (isin, weight) ->
            allocationRepository.save(
                ModelPortfolioAllocation.builder()
                    .fund(TUV100)
                    .effectiveDate(effectiveDate)
                    .isin(isin)
                    .weight(new BigDecimal(weight))
                    .build()));
  }

  private void givenLimits(LocalDate effectiveDate, Map<String, String> hardLimitPercents) {
    fundLimitRepository.save(
        FundLimit.builder()
            .fund(TUV100)
            .effectiveDate(effectiveDate)
            .reserveSoft(ZERO)
            .reserveHard(ZERO)
            .minTransaction(new BigDecimal("50000"))
            .build());
    hardLimitPercents.forEach(
        (isin, hardLimitPercent) ->
            positionLimitRepository.save(
                PositionLimit.builder()
                    .fund(TUV100)
                    .effectiveDate(effectiveDate)
                    .isin(isin)
                    .softLimitPercent(new BigDecimal(hardLimitPercent).subtract(BigDecimal.ONE))
                    .hardLimitPercent(new BigDecimal(hardLimitPercent))
                    .build()));
  }

  private void givenNav(LocalDate navDate, Map<String, String> securities) {
    UUID calculation = UUID.randomUUID();
    Instant publishedAt = navDate.plusDays(1).atTime(11, 30).atZone(TALLINN).toInstant();
    insertNavRow(
        navDate,
        calculation,
        publishedAt,
        "UNITS",
        "Total outstanding units:",
        null,
        new BigDecimal("1000000"));
    securities.forEach(
        (isin, marketValue) ->
            insertNavRow(
                navDate,
                calculation,
                publishedAt,
                "SECURITY",
                isin,
                isin,
                new BigDecimal(marketValue)));
  }

  private void insertNavRow(
      LocalDate navDate,
      UUID calculationId,
      Instant publishedAt,
      String accountType,
      String accountName,
      String accountId,
      BigDecimal marketValue) {
    jdbcClient
        .sql(
            """
            INSERT INTO nav_report
              (nav_date, fund_code, account_type, account_name, account_id, market_value,
               currency, calculation_id, published_at)
            VALUES (:navDate, :fundCode, :accountType, :accountName, :accountId, :marketValue,
                    'EUR', :calculationId, :publishedAt)
            """)
        .param("navDate", navDate)
        .param("fundCode", TUV100.getCode())
        .param("accountType", accountType)
        .param("accountName", accountName)
        .param("accountId", accountId)
        .param("marketValue", marketValue)
        .param("calculationId", calculationId)
        .param("publishedAt", Timestamp.from(publishedAt))
        .update();
  }

  private FundTransactionInput tuv100HoldingEmerging(String marketValue, String freeCash) {
    return tuv100(
        List.of(new PositionSnapshot(EMERGING, new BigDecimal(marketValue))),
        parameterLoader.load(TUV100, TRADE_DATE, List.of(EMERGING)).positionLimits(),
        freeCash);
  }

  private static FundTransactionInput tuv100WithFreeCash(String freeCash) {
    return tuv100(List.of(), Map.of(), freeCash);
  }

  private static FundTransactionInput tuv100(
      List<PositionSnapshot> positions,
      Map<String, PositionLimitSnapshot> positionLimits,
      String freeCash) {
    return FundTransactionInput.builder()
        .fund(TUV100)
        .positions(positions)
        .modelWeights(List.of())
        .grossPortfolioValue(new BigDecimal("1000000"))
        .cashBuffer(ZERO)
        .liabilities(ZERO)
        .freeCash(new BigDecimal(freeCash))
        .minTransactionThreshold(new BigDecimal("50000"))
        .positionLimits(positionLimits)
        .fastSellIsins(Set.of())
        .build();
  }
}
