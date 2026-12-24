package ee.tuleva.onboarding.investment.transaction;

import static ee.tuleva.onboarding.investment.transaction.BatchStatus.CONFIRMED;
import static ee.tuleva.onboarding.investment.transaction.BatchStatus.DRAFT;
import static ee.tuleva.onboarding.investment.transaction.InstrumentType.ETF;
import static ee.tuleva.onboarding.investment.transaction.OrderType.NAV;
import static ee.tuleva.onboarding.investment.transaction.OrderType.RISK;
import static ee.tuleva.onboarding.investment.transaction.OrderVenue.SEB;
import static ee.tuleva.onboarding.investment.transaction.TransactionBatch.AS_OF_DATE;
import static ee.tuleva.onboarding.investment.transaction.TransactionType.BUY;
import static ee.tuleva.onboarding.tulevafund.TulevaFund.TUK75;
import static ee.tuleva.onboarding.tulevafund.TulevaFund.TUV100;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.then;
import static org.mockito.BDDMockito.willThrow;
import static org.springframework.http.HttpStatus.CONFLICT;
import static org.springframework.http.HttpStatus.FORBIDDEN;
import static org.springframework.transaction.TransactionDefinition.PROPAGATION_REQUIRES_NEW;
import static org.springframework.transaction.annotation.Propagation.NOT_SUPPORTED;

import ee.tuleva.onboarding.investment.epis.SettlementTimingWarning;
import ee.tuleva.onboarding.investment.epis.SettlementTimingWarningService;
import ee.tuleva.onboarding.investment.transaction.Actor.StatementOperator;
import ee.tuleva.onboarding.tulevafund.TulevaFund;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.UnaryOperator;
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpStatus;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;

@DataJpaTest
@Transactional(propagation = NOT_SUPPORTED)
@Import({
  TransactionAdminService.class,
  BatchConfirmations.class,
  PreTradeCheckGate.class,
  OrderDuplicates.class,
  DraftSettlementTiming.class,
  TwoConfirmationsRule.class,
  AdminTokenAuthenticator.class,
  TransactionBatchConfirmationIT.NamedOperatorsConfig.class
})
class TransactionBatchConfirmationIT {

  private static final String PORTFOLIO_MANAGER = "operator-1";
  private static final String FUND_MANAGER = "operator-7";
  private static final Instant NOW = Instant.parse("2026-11-18T09:00:00Z");
  private static final LocalDate TODAY = LocalDate.of(2026, 11, 18);
  private static final UnaryOperator<TransactionCommand.TransactionCommandBuilder>
      NO_TRADES_SUGGESTED = builder -> builder.suggestedMode(SuggestedMode.NO_TRADES);
  private static final String ISIN = "IE000F60HVH9";
  private static final Map<String, Object> CALCULATED_FOR_TODAY = Map.of(AS_OF_DATE, "2026-11-18");
  private static final OrderSender FUND_MANAGERS_OWN_ADDRESS =
      new OrderSender("fundmanager@tuleva.ee", "Fund Manager");

  @Autowired private TransactionAdminService service;
  @Autowired private TransactionBatchRepository batchRepository;
  @Autowired private TransactionOrderRepository orderRepository;
  @Autowired private TransactionAuditEventRepository auditEventRepository;
  @Autowired private TransactionExecutionRepository executionRepository;
  @Autowired private TransactionCommandRepository commandRepository;
  @Autowired private PlatformTransactionManager transactionManager;

  @MockitoBean private TransactionPreparationService preparationService;
  @MockitoBean private TransactionBatchFinalizer batchFinalizer;
  @MockitoBean private DayFilesBuilder dayFilesBuilder;
  @MockitoBean private SettlementTimingWarningService settlementTimingWarningService;

  @TestConfiguration
  static class NamedOperatorsConfig {

    @Bean
    AdminTokenProperties adminTokenProperties() {
      return new AdminTokenProperties(
          "shared-token",
          "ops-token",
          Map.of(PORTFOLIO_MANAGER, "token-1", FUND_MANAGER, "token-7"));
    }

    @Bean
    OrderSendAccess orderSendAccess() {
      return operator ->
          FUND_MANAGER.equals(operator) ? Optional.of(FUND_MANAGERS_OWN_ADDRESS) : Optional.empty();
    }

    @Bean
    Clock clock() {
      return Clock.fixed(NOW, ZoneOffset.UTC);
    }
  }

  @AfterEach
  void cleanUp() {
    commandRepository.deleteAll();
    auditEventRepository.deleteAll();
    executionRepository.deleteAll();
    orderRepository.deleteAll();
    batchRepository.deleteAll();
  }

  @Test
  void thePortfolioManagersOrderTypeChangeGoesOutOnTheTwoConfirmations() {
    TransactionOrder order = draftOrderInABatchPreparedBy(PORTFOLIO_MANAGER);
    Long batchId = order.getBatch().getId();
    service.setOrderType(order.getId(), NAV, PORTFOLIO_MANAGER);
    service.giveFirstConfirmation(batchId, currentVersion(batchId), PORTFOLIO_MANAGER);

    service.confirmAndSend(
        List.of(new ReviewedBatch(batchId, currentVersion(batchId))), FUND_MANAGER);

    assertSentBy(FUND_MANAGER, batchId);
  }

  @Test
  void theFundManagerChangesAnOrderTypeAfterTheFirstConfirmationAndSendsWithoutANewOne() {
    TransactionOrder order = draftOrderInABatchPreparedBy(PORTFOLIO_MANAGER);
    Long batchId = order.getBatch().getId();
    service.giveFirstConfirmation(batchId, currentVersion(batchId), PORTFOLIO_MANAGER);
    service.setOrderType(order.getId(), NAV, FUND_MANAGER);

    service.confirmAndSend(
        List.of(new ReviewedBatch(batchId, currentVersion(batchId))), FUND_MANAGER);

    assertSentBy(FUND_MANAGER, batchId);
  }

  @Test
  void theFundManagerSendsEveryFundsConfirmedBatchOfTheDayInOneGo() {
    Long tuk75 = draftOrderInABatchPreparedBy(PORTFOLIO_MANAGER, TUK75).getBatch().getId();
    Long tuv100 = draftOrderInABatchPreparedBy(PORTFOLIO_MANAGER, TUV100).getBatch().getId();
    service.giveFirstConfirmation(tuk75, currentVersion(tuk75), PORTFOLIO_MANAGER);
    service.giveFirstConfirmation(tuv100, currentVersion(tuv100), PORTFOLIO_MANAGER);

    service.confirmAndSend(
        List.of(
            new ReviewedBatch(tuk75, currentVersion(tuk75)),
            new ReviewedBatch(tuv100, currentVersion(tuv100))),
        FUND_MANAGER);

    assertThat(batchRepository.findAllById(List.of(tuk75, tuv100)))
        .extracting(TransactionBatch::getStatus, TransactionBatch::getConfirmedBy)
        .containsOnly(tuple(CONFIRMED, FUND_MANAGER));
    then(batchFinalizer)
        .should()
        .finalizeConfirmedBatches(
            argThat(
                batches ->
                    batches.stream()
                        .map(TransactionBatch::getId)
                        .toList()
                        .equals(List.of(tuk75, tuv100))),
            eq(FUND_MANAGERS_OWN_ADDRESS));
  }

  @Test
  void aSendTheDashboardSignedGoesOutFromTheStatedPersonOnTheDashboardsTwoConfirmationsAlone() {
    Long tuk75 = draftOrderInABatchPreparedBy(PORTFOLIO_MANAGER, TUK75).getBatch().getId();
    Long tuv100 = draftOrderInABatchPreparedBy(PORTFOLIO_MANAGER, TUV100).getBatch().getId();
    DashboardSend send = theDashboardsSend();

    service.sendConfirmedOnTheDashboard(
        List.of(
            new ReviewedBatch(tuv100, currentVersion(tuv100)),
            new ReviewedBatch(tuk75, currentVersion(tuk75))),
        send);

    assertThat(batchRepository.findAllById(List.of(tuk75, tuv100)))
        .extracting(TransactionBatch::getStatus, TransactionBatch::getConfirmedBy)
        .containsOnly(tuple(CONFIRMED, "staff1@tuleva.ee"));
    then(batchFinalizer)
        .should()
        .finalizeConfirmedOnTheDashboard(
            argThat(
                batches ->
                    batches.stream()
                        .map(TransactionBatch::getId)
                        .toList()
                        .equals(List.of(tuk75, tuv100))),
            eq(send));
  }

  @Test
  void aSendTheDashboardSignedOfAVersionTheBatchMovedOnFromConflicts() {
    TransactionOrder order = draftOrderInABatchPreparedBy(PORTFOLIO_MANAGER);
    Long batchId = order.getBatch().getId();
    Long reviewedVersion = currentVersion(batchId);
    service.setOrderType(order.getId(), NAV, PORTFOLIO_MANAGER);

    assertRefusedAndStillADraft(
        () ->
            service.sendConfirmedOnTheDashboard(
                List.of(new ReviewedBatch(batchId, reviewedVersion)), theDashboardsSend()),
        CONFLICT,
        batchId);
  }

  @Test
  void aSendTheDashboardSignedOfABatchAlreadySentConflicts() {
    Long batchId = draftOrderInABatchPreparedBy(PORTFOLIO_MANAGER).getBatch().getId();
    service.sendConfirmedOnTheDashboard(
        List.of(new ReviewedBatch(batchId, currentVersion(batchId))), theDashboardsSend());

    assertThatThrownBy(
            () ->
                service.sendConfirmedOnTheDashboard(
                    List.of(new ReviewedBatch(batchId, currentVersion(batchId))),
                    theDashboardsSend()))
        .isInstanceOfSatisfying(
            ResponseStatusException.class,
            exception -> assertThat(exception.getStatusCode()).isEqualTo(CONFLICT));
  }

  @Test
  void aDraftWhoseRecordedChecksFoundAnError_canNeitherBeFirstConfirmedNorSent() {
    Long batchId =
        draftOrderWithRecordedChecks(
                TransactionBatch.builder()
                    .fund(TUK75)
                    .createdBy(PORTFOLIO_MANAGER)
                    .createdAt(NOW)
                    .build(),
                List.of(
                    PreTradeFinding.error(
                        PreTradeCheck.CASH_AFTER_TRADES,
                        PreTradeFindingKind.CASH_AFTER_TRADES,
                        null,
                        "Below reserve_hard: cash after the trades EUR 10.00")))
            .getBatch()
            .getId();

    assertThatThrownBy(
            () ->
                service.giveFirstConfirmation(batchId, currentVersion(batchId), PORTFOLIO_MANAGER))
        .isInstanceOf(TransactionBatchRefusedException.class);
    assertThatThrownBy(
            () ->
                service.sendConfirmedOnTheDashboard(
                    List.of(new ReviewedBatch(batchId, currentVersion(batchId))),
                    theDashboardsSend()))
        .isInstanceOf(TransactionBatchRefusedException.class);

    assertThat(batchRepository.findById(batchId))
        .get()
        .extracting(TransactionBatch::getStatus)
        .isEqualTo(DRAFT);
    assertThat(auditEventRepository.findByBatchIdAndEventType(batchId, "BATCH_FIRST_CONFIRMED"))
        .isEmpty();
    then(batchFinalizer).shouldHaveNoInteractions();
  }

  @Test
  void aDraftWhoseRecordedChecksOnlyWarn_isConfirmedAndSent() {
    Long batchId =
        draftOrderWithRecordedChecks(
                TransactionBatch.builder()
                    .fund(TUK75)
                    .createdBy(PORTFOLIO_MANAGER)
                    .createdAt(NOW)
                    .build(),
                List.of(
                    PreTradeFinding.warning(
                        PreTradeCheck.ORDER_SIZE,
                        PreTradeFindingKind.BELOW_MINIMUM_TRADE,
                        ISIN,
                        "BUY IE000F60HVH9 EUR 1000 is below the minimum trade EUR 5000")))
            .getBatch()
            .getId();
    service.giveFirstConfirmation(batchId, currentVersion(batchId), PORTFOLIO_MANAGER);

    service.confirmAndSend(
        List.of(new ReviewedBatch(batchId, currentVersion(batchId))), FUND_MANAGER);

    assertSentBy(FUND_MANAGER, batchId);
  }

  @Test
  void aFirstConfirmedDraftThatGainsAnErrorBeforeTheSend_isNotSent() {
    Long batchId = draftOrderInABatchPreparedBy(PORTFOLIO_MANAGER).getBatch().getId();
    service.giveFirstConfirmation(batchId, currentVersion(batchId), PORTFOLIO_MANAGER);
    draftOrderInABatchPreparedBy(PORTFOLIO_MANAGER);

    assertThatThrownBy(
            () ->
                service.confirmAndSend(
                    List.of(new ReviewedBatch(batchId, currentVersion(batchId))), FUND_MANAGER))
        .isInstanceOf(TransactionBatchRefusedException.class);
    assertThat(batchRepository.findById(batchId))
        .get()
        .extracting(TransactionBatch::getStatus)
        .isEqualTo(DRAFT);
    then(batchFinalizer).shouldHaveNoInteractions();
  }

  @Test
  void aDraftWithoutOrders_cannotBeConfirmed() {
    Long batchId = emptyDraftWithPassingChecks().getId();

    assertThatThrownBy(
            () ->
                service.giveFirstConfirmation(batchId, currentVersion(batchId), PORTFOLIO_MANAGER))
        .isInstanceOf(TransactionBatchRefusedException.class);
    assertThatThrownBy(
            () ->
                service.sendConfirmedOnTheDashboard(
                    List.of(new ReviewedBatch(batchId, currentVersion(batchId))),
                    theDashboardsSend()))
        .isInstanceOf(TransactionBatchRefusedException.class);
    then(batchFinalizer).shouldHaveNoInteractions();
  }

  @Test
  void aDraftWithoutRecordedChecks_cannotBeConfirmedUntilItIsRecalculated() {
    TransactionBatch batch =
        batchRepository.save(
            TransactionBatch.builder()
                .fund(TUK75)
                .createdBy(PORTFOLIO_MANAGER)
                .createdAt(NOW)
                .build());
    orderRepository.save(order(batch).build());

    assertThatThrownBy(
            () ->
                service.giveFirstConfirmation(
                    batch.getId(), currentVersion(batch.getId()), PORTFOLIO_MANAGER))
        .isInstanceOf(TransactionBatchRefusedException.class);
  }

  @Test
  void
      theDaysNewestDraftOfTheFund_isConfirmedAndSent_besideAnOlderDraft_evenThoughItsCalculationRecordedTheOlderOneAsOpen() {
    Long morning = draftOfTheFundCalculatedAt(NOW.minusSeconds(3600));
    Long rerun =
        draftOrderWithRecordedChecks(
                TransactionBatch.builder()
                    .fund(TUK75)
                    .createdBy(PORTFOLIO_MANAGER)
                    .createdAt(NOW)
                    .build(),
                List.of(
                    PreTradeFinding.error(
                        PreTradeCheck.DUPLICATES,
                        PreTradeFindingKind.ANOTHER_OPEN_BATCH,
                        null,
                        "Batch of TUK75 is open from today too (DRAFT): discard one of them")))
            .getBatch()
            .getId();

    service.giveFirstConfirmation(rerun, currentVersion(rerun), PORTFOLIO_MANAGER);
    service.confirmAndSend(List.of(new ReviewedBatch(rerun, currentVersion(rerun))), FUND_MANAGER);

    assertSentBy(FUND_MANAGER, rerun);
    assertThat(batchRepository.findById(morning))
        .get()
        .extracting(TransactionBatch::getStatus)
        .isEqualTo(DRAFT);
  }

  @Test
  void
      anOlderDraftOfTheDay_isRefusedOnceTheFundIsRecalculated_evenAfterItsFirstConfirmation_untilTheNewerDraftIsDiscarded() {
    Long morning = draftOfTheFundCalculatedAt(NOW.minusSeconds(3600));
    service.giveFirstConfirmation(morning, currentVersion(morning), PORTFOLIO_MANAGER);
    Long rerun = draftOfTheFundCalculatedAt(NOW);

    assertThatThrownBy(
            () ->
                service.confirmAndSend(
                    List.of(new ReviewedBatch(morning, currentVersion(morning))), FUND_MANAGER))
        .isInstanceOf(TransactionBatchRefusedException.class);
    assertThatThrownBy(
            () ->
                service.sendConfirmedOnTheDashboard(
                    List.of(new ReviewedBatch(morning, currentVersion(morning))),
                    theDashboardsSend()))
        .isInstanceOf(TransactionBatchRefusedException.class);
    assertThatThrownBy(
            () -> service.giveFirstConfirmation(morning, currentVersion(morning), FUND_MANAGER))
        .isInstanceOf(TransactionBatchRefusedException.class);
    assertThat(batchRepository.findById(morning))
        .get()
        .extracting(TransactionBatch::getStatus)
        .isEqualTo(DRAFT);
    then(batchFinalizer).shouldHaveNoInteractions();

    service.discardBatch(rerun, PORTFOLIO_MANAGER);
    service.confirmAndSend(
        List.of(new ReviewedBatch(morning, currentVersion(morning))), FUND_MANAGER);

    assertSentBy(FUND_MANAGER, morning);
  }

  @Test
  void
      aBatchOfTheFundConfirmedTodayButNotYetSent_blocksEveryDraftOfTheFund_andARecalculationAfterItsSendIsConfirmed() {
    TransactionBatch midSend =
        batchRepository.save(
            TransactionBatch.builder()
                .fund(TUK75)
                .createdBy(PORTFOLIO_MANAGER)
                .status(CONFIRMED)
                .createdAt(NOW.minusSeconds(3600))
                .metadata(CALCULATED_FOR_TODAY)
                .build());
    TransactionOrder midSendOrder =
        orderRepository.save(order(midSend).instrumentIsin("IE00BFG1TM61").build());
    Long calculatedWhileItWasSending = draftOfTheFundCalculatedAt(NOW.minusSeconds(1800));

    assertThatThrownBy(
            () ->
                service.giveFirstConfirmation(
                    calculatedWhileItWasSending,
                    currentVersion(calculatedWhileItWasSending),
                    PORTFOLIO_MANAGER))
        .isInstanceOf(TransactionBatchRefusedException.class);

    midSend.setStatus(BatchStatus.SENT);
    batchRepository.save(midSend);
    midSendOrder.setOrderStatus(OrderStatus.SENT);
    midSendOrder.setOrderTimestamp(NOW.minusSeconds(600));
    orderRepository.save(midSendOrder);
    Long recalculatedAfterTheSend = draftOfTheFundCalculatedAt(NOW);

    service.giveFirstConfirmation(
        recalculatedAfterTheSend, currentVersion(recalculatedAfterTheSend), PORTFOLIO_MANAGER);

    assertThat(
            auditEventRepository.findByBatchIdAndEventType(
                recalculatedAfterTheSend, "BATCH_FIRST_CONFIRMED"))
        .hasSize(1);
  }

  @Test
  void anOrderIdenticalToOneSentToday_blocksConfirmation_andADifferentSizeDoesNot() {
    TransactionBatch sentBatch =
        batchRepository.save(
            TransactionBatch.builder()
                .fund(TUK75)
                .createdBy(PORTFOLIO_MANAGER)
                .status(BatchStatus.SENT)
                .createdAt(NOW.minusSeconds(7200))
                .build());
    orderRepository.save(
        order(sentBatch)
            .orderStatus(OrderStatus.SENT)
            .orderTimestamp(NOW.minusSeconds(3600))
            .build());
    Long repeat = draftOrderInABatchPreparedBy(PORTFOLIO_MANAGER, TUK75).getBatch().getId();

    assertThatThrownBy(
            () -> service.giveFirstConfirmation(repeat, currentVersion(repeat), PORTFOLIO_MANAGER))
        .isInstanceOf(TransactionBatchRefusedException.class);

    service.discardBatch(repeat, PORTFOLIO_MANAGER);
    TransactionBatch topUp =
        batchRepository.save(
            TransactionBatch.builder()
                .fund(TUK75)
                .createdBy(PORTFOLIO_MANAGER)
                .createdAt(NOW)
                .metadata(CALCULATED_FOR_TODAY)
                .build());
    recordPreTradeChecks(topUp, List.of());
    orderRepository.save(order(topUp).orderQuantity(new BigDecimal("2000")).build());

    service.giveFirstConfirmation(topUp.getId(), currentVersion(topUp.getId()), PORTFOLIO_MANAGER);

    assertThat(
            auditEventRepository.findByBatchIdAndEventType(topUp.getId(), "BATCH_FIRST_CONFIRMED"))
        .hasSize(1);
  }

  @Test
  void aDraftCalculatedOnAnEarlierDay_mustBeRecalculatedBeforeItIsConfirmed() {
    Long batchId =
        draftOrderWithRecordedChecks(
                TransactionBatch.builder()
                    .fund(TUK75)
                    .createdBy(PORTFOLIO_MANAGER)
                    .createdAt(NOW.minus(java.time.Duration.ofDays(1)))
                    .build(),
                List.of())
            .getBatch()
            .getId();

    assertThatThrownBy(
            () ->
                service.giveFirstConfirmation(batchId, currentVersion(batchId), PORTFOLIO_MANAGER))
        .isInstanceOf(TransactionBatchRefusedException.class);
  }

  @Test
  void aDraftWithoutAnAsOfDateOnRecord_mustBeRecalculatedBeforeItIsConfirmed() {
    Long batchId =
        draftOrderWithRecordedChecks(
                TransactionBatch.builder()
                    .fund(TUK75)
                    .createdBy(PORTFOLIO_MANAGER)
                    .createdAt(NOW)
                    .metadata(Map.of("mode", "REBALANCE"))
                    .build(),
                List.of())
            .getBatch()
            .getId();

    assertThatThrownBy(
            () ->
                service.giveFirstConfirmation(batchId, currentVersion(batchId), PORTFOLIO_MANAGER))
        .isInstanceOf(TransactionBatchRefusedException.class);
  }

  @Test
  void aDraftCalculatedTodayForAnotherDate_mustBeRecalculatedBeforeItIsConfirmed() {
    Long batchId =
        draftOrderWithRecordedChecks(
                TransactionBatch.builder()
                    .fund(TUK75)
                    .createdBy(PORTFOLIO_MANAGER)
                    .createdAt(NOW)
                    .metadata(Map.of(AS_OF_DATE, "2026-11-17"))
                    .build(),
                List.of())
            .getBatch()
            .getId();

    assertThatThrownBy(
            () ->
                service.giveFirstConfirmation(batchId, currentVersion(batchId), PORTFOLIO_MANAGER))
        .isInstanceOf(TransactionBatchRefusedException.class);
  }

  @Test
  void aSaleOfTheFundCancelledAfterTheCalculation_requiresARecalculation() {
    TransactionBatch sentBatch =
        batchRepository.save(
            TransactionBatch.builder()
                .fund(TUK75)
                .createdBy(PORTFOLIO_MANAGER)
                .status(BatchStatus.SENT)
                .createdAt(NOW.minusSeconds(7200))
                .build());
    TransactionOrder sentSale =
        orderRepository.save(
            order(sentBatch)
                .transactionType(TransactionType.SELL)
                .orderStatus(OrderStatus.SENT)
                .orderTimestamp(NOW.minusSeconds(7000))
                .build());
    Long batchId = draftOrderInABatchPreparedBy(PORTFOLIO_MANAGER).getBatch().getId();

    service.cancelOrder(sentSale.getId(), "sent by mistake", FUND_MANAGER);

    assertThatThrownBy(
            () ->
                service.giveFirstConfirmation(batchId, currentVersion(batchId), PORTFOLIO_MANAGER))
        .isInstanceOf(TransactionBatchRefusedException.class);
  }

  @Test
  void anOrderOfTheFundSentAfterTheCalculation_requiresARecalculation_whileOneSentBeforeDoesNot() {
    TransactionBatch otherBatch =
        batchRepository.save(
            TransactionBatch.builder()
                .fund(TUK75)
                .createdBy(PORTFOLIO_MANAGER)
                .status(BatchStatus.SENT)
                .createdAt(NOW.minusSeconds(7200))
                .build());
    orderRepository.save(
        order(otherBatch)
            .instrumentIsin("IE00BFG1TM61")
            .orderStatus(OrderStatus.SENT)
            .orderTimestamp(NOW.minusSeconds(3600))
            .build());
    Long calculatedAfter = draftOrderInABatchPreparedBy(PORTFOLIO_MANAGER).getBatch().getId();
    service.giveFirstConfirmation(
        calculatedAfter, currentVersion(calculatedAfter), PORTFOLIO_MANAGER);

    Long calculatedBefore =
        draftOrderWithRecordedChecks(
                TransactionBatch.builder()
                    .fund(TUV100)
                    .createdBy(PORTFOLIO_MANAGER)
                    .createdAt(NOW.minusSeconds(5400))
                    .build(),
                List.of())
            .getBatch()
            .getId();
    TransactionBatch tuv100Sent =
        batchRepository.save(
            TransactionBatch.builder()
                .fund(TUV100)
                .createdBy(PORTFOLIO_MANAGER)
                .status(BatchStatus.SENT)
                .createdAt(NOW.minusSeconds(7200))
                .build());
    orderRepository.save(
        order(tuv100Sent)
            .instrumentIsin("IE00BFG1TM61")
            .orderStatus(OrderStatus.SENT)
            .orderTimestamp(NOW.minusSeconds(3600))
            .build());

    assertThatThrownBy(
            () ->
                service.giveFirstConfirmation(
                    calculatedBefore, currentVersion(calculatedBefore), PORTFOLIO_MANAGER))
        .isInstanceOf(TransactionBatchRefusedException.class);
  }

  @Test
  void
      anExecutionOfAnEarlierOrderBookedAfterTheCalculation_requiresARecalculation_whileOneBookedBeforeDoesNot() {
    TransactionOrder earlierTuk75Purchase = sentPurchaseOfTheMorning(TUK75);
    TransactionOrder earlierTuv100Purchase = sentPurchaseOfTheMorning(TUV100);
    executionRepository.save(executionOf(earlierTuv100Purchase, NOW.minusSeconds(1800)));
    Long tuv100Draft =
        draftOrderWithRecordedChecks(
                TransactionBatch.builder()
                    .fund(TUV100)
                    .createdBy(PORTFOLIO_MANAGER)
                    .createdAt(NOW.minusSeconds(900))
                    .build(),
                List.of())
            .getBatch()
            .getId();
    Long tuk75Draft =
        draftOrderWithRecordedChecks(
                TransactionBatch.builder()
                    .fund(TUK75)
                    .createdBy(PORTFOLIO_MANAGER)
                    .createdAt(NOW.minusSeconds(900))
                    .build(),
                List.of())
            .getBatch()
            .getId();
    executionRepository.save(executionOf(earlierTuk75Purchase, NOW.minusSeconds(300)));

    service.giveFirstConfirmation(tuv100Draft, currentVersion(tuv100Draft), PORTFOLIO_MANAGER);
    assertThatThrownBy(
            () ->
                service.giveFirstConfirmation(
                    tuk75Draft, currentVersion(tuk75Draft), PORTFOLIO_MANAGER))
        .isInstanceOf(TransactionBatchRefusedException.class);
  }

  @Test
  void
      aLaterCalculationThatFoundNoTradesNeeded_supersedesTheDraft_whileAnEarlierOneAnotherFundsAnotherDaysAChosenModesAFailedOneOrAnotherSuggestionDoesNot() {
    Long tuv100Draft =
        draftOrderWithRecordedChecks(
                TransactionBatch.builder()
                    .fund(TUV100)
                    .createdBy(PORTFOLIO_MANAGER)
                    .createdAt(NOW.minusSeconds(900))
                    .build(),
                List.of())
            .getBatch()
            .getId();
    Long tuk75Draft =
        draftOrderWithRecordedChecks(
                TransactionBatch.builder()
                    .fund(TUK75)
                    .createdBy(PORTFOLIO_MANAGER)
                    .createdAt(NOW.minusSeconds(900))
                    .build(),
                List.of())
            .getBatch()
            .getId();
    calculatedAt(TUV100, TODAY, NO_TRADES_SUGGESTED, NOW.minusSeconds(1800));
    calculatedAt(TUV100, TODAY.minusDays(1), NO_TRADES_SUGGESTED, NOW.minusSeconds(600));
    calculatedAt(
        TUV100,
        TODAY,
        builder -> builder.suggestedMode(SuggestedMode.NO_TRADES).mode(TransactionMode.REBALANCE),
        NOW.minusSeconds(600));
    calculatedAt(
        TUV100,
        TODAY,
        builder -> builder.suggestedMode(SuggestedMode.NO_TRADES).status(CommandStatus.FAILED),
        NOW.minusSeconds(600));
    calculatedAt(
        TUV100, TODAY, builder -> builder.suggestedMode(SuggestedMode.BUY), NOW.minusSeconds(600));
    calculatedAt(TUK75, TODAY, NO_TRADES_SUGGESTED, NOW.minusSeconds(300));

    service.giveFirstConfirmation(tuv100Draft, currentVersion(tuv100Draft), PORTFOLIO_MANAGER);
    assertThatThrownBy(
            () ->
                service.giveFirstConfirmation(
                    tuk75Draft, currentVersion(tuk75Draft), PORTFOLIO_MANAGER))
        .isInstanceOf(TransactionBatchRefusedException.class);
  }

  @Test
  void aFirstConfirmedDraftThatALaterNoTradesRunSupersedesBeforeTheSend_isNotSent() {
    Long batchId = draftOfTheFundCalculatedAt(NOW.minusSeconds(900));
    service.giveFirstConfirmation(batchId, currentVersion(batchId), PORTFOLIO_MANAGER);
    calculatedAt(TUK75, TODAY, NO_TRADES_SUGGESTED, NOW.minusSeconds(300));

    assertThatThrownBy(
            () ->
                service.confirmAndSend(
                    List.of(new ReviewedBatch(batchId, currentVersion(batchId))), FUND_MANAGER))
        .isInstanceOf(TransactionBatchRefusedException.class);
    assertThat(batchRepository.findById(batchId))
        .get()
        .extracting(TransactionBatch::getStatus)
        .isEqualTo(DRAFT);
    then(batchFinalizer).shouldHaveNoInteractions();
  }

  @Test
  void aSaleThatNowSettlesAfterThePevaRavaExecution_blocksConfirmation() {
    TransactionOrder sale = draftOrderInABatchPreparedBy(PORTFOLIO_MANAGER);
    Long batchId = sale.getBatch().getId();
    given(
            settlementTimingWarningService.warningsForOrders(
                eq(TUK75), anyList(), anyList(), anyList()))
        .willReturn(
            List.of(
                new SettlementTimingWarning(
                    SettlementTimingWarning.Type.PEVA_DEADLINE_MISS,
                    TUK75,
                    java.time.LocalDate.of(2026, 11, 23),
                    java.time.LocalDate.of(2026, 11, 20),
                    "logged")));

    assertThatThrownBy(
            () ->
                service.giveFirstConfirmation(batchId, currentVersion(batchId), PORTFOLIO_MANAGER))
        .isInstanceOf(TransactionBatchRefusedException.class);
  }

  private static DashboardSend theDashboardsSend() {
    return new DashboardSend(
        new StatementOperator("staff1@tuleva.ee", "Fund Manager", "statement-1"),
        "ab".repeat(32),
        1,
        Map.of(),
        new DashboardConfirmations(
            "package-17",
            3L,
            new DashboardConfirmations.Confirmation(
                "staff2@tuleva.ee", "Portfolio Manager", Instant.parse("2026-11-18T08:44:00Z")),
            new DashboardConfirmations.Confirmation(
                "staff1@tuleva.ee", "Fund Manager", Instant.parse("2026-11-18T08:58:00Z"))));
  }

  @Test
  void aSendNeedsAnotherOperatorsFirstConfirmation() {
    Long batchId = draftOrderInABatchPreparedBy(PORTFOLIO_MANAGER).getBatch().getId();

    assertRefusedAndStillADraft(
        () ->
            service.confirmAndSend(
                List.of(new ReviewedBatch(batchId, currentVersion(batchId))), FUND_MANAGER),
        FORBIDDEN,
        batchId);
  }

  @Test
  void oneFundsBatchWithoutAFirstConfirmationStopsTheWholeDaysSend() {
    Long tuk75 = draftOrderInABatchPreparedBy(PORTFOLIO_MANAGER, TUK75).getBatch().getId();
    Long tuv100 = draftOrderInABatchPreparedBy(PORTFOLIO_MANAGER, TUV100).getBatch().getId();
    service.giveFirstConfirmation(tuk75, currentVersion(tuk75), PORTFOLIO_MANAGER);

    assertRefusedAndStillADraft(
        () ->
            service.confirmAndSend(
                List.of(
                    new ReviewedBatch(tuk75, currentVersion(tuk75)),
                    new ReviewedBatch(tuv100, currentVersion(tuv100))),
                FUND_MANAGER),
        FORBIDDEN,
        tuv100);
    assertThat(batchRepository.findById(tuk75))
        .get()
        .extracting(TransactionBatch::getStatus)
        .isEqualTo(DRAFT);
  }

  @Test
  void
      aRefusalWhileSendingLeavesEveryBatchOfTheSendAnUnconfirmedDraft_sinceNoJobFinalizesAConfirmedBatch() {
    Long tuk75 = draftOrderInABatchPreparedBy(PORTFOLIO_MANAGER, TUK75).getBatch().getId();
    Long tuv100 = draftOrderInABatchPreparedBy(PORTFOLIO_MANAGER, TUV100).getBatch().getId();
    service.giveFirstConfirmation(tuk75, currentVersion(tuk75), PORTFOLIO_MANAGER);
    service.giveFirstConfirmation(tuv100, currentVersion(tuv100), PORTFOLIO_MANAGER);
    willThrow(new TransactionBatchRefusedException("No venue file takes these orders"))
        .given(batchFinalizer)
        .finalizeConfirmedBatches(anyList(), eq(FUND_MANAGERS_OWN_ADDRESS));

    assertThatThrownBy(
            () ->
                service.confirmAndSend(
                    List.of(
                        new ReviewedBatch(tuk75, currentVersion(tuk75)),
                        new ReviewedBatch(tuv100, currentVersion(tuv100))),
                    FUND_MANAGER))
        .isInstanceOf(TransactionBatchRefusedException.class);

    assertThat(batchRepository.findAllById(List.of(tuk75, tuv100)))
        .extracting(TransactionBatch::getStatus, TransactionBatch::getConfirmedBy)
        .containsOnly(tuple(DRAFT, null));
  }

  @Test
  void anyOtherChangeToTheBatchAfterTheFirstConfirmationStopsTheSend() {
    TransactionOrder order = draftOrderInABatchPreparedBy(PORTFOLIO_MANAGER);
    Long batchId = order.getBatch().getId();
    service.giveFirstConfirmation(batchId, currentVersion(batchId), PORTFOLIO_MANAGER);
    TransactionBatch changedOtherwise = batchRepository.findById(batchId).orElseThrow();
    changedOtherwise.setMetadata(Map.of("recalculated", true));
    batchRepository.save(changedOtherwise);

    assertRefusedAndStillADraft(
        () ->
            service.confirmAndSend(
                List.of(new ReviewedBatch(batchId, currentVersion(batchId))), FUND_MANAGER),
        FORBIDDEN,
        batchId);
  }

  @Test
  void thePortfolioManagerCannotSendTheBatchEvenAfterTheFundManagersFirstConfirmation() {
    TransactionOrder order = draftOrderInABatchPreparedBy(PORTFOLIO_MANAGER);
    Long batchId = order.getBatch().getId();
    service.giveFirstConfirmation(batchId, currentVersion(batchId), FUND_MANAGER);

    assertRefusedAndStillADraft(
        () ->
            service.confirmAndSend(
                List.of(new ReviewedBatch(batchId, currentVersion(batchId))), PORTFOLIO_MANAGER),
        FORBIDDEN,
        batchId);
  }

  @Test
  void aFirstConfirmationOfTheVersionBeforeAChangeIsRefusedAndNotRecorded() {
    TransactionOrder order = draftOrderInABatchPreparedBy(PORTFOLIO_MANAGER);
    Long batchId = order.getBatch().getId();
    Long reviewedVersion = currentVersion(batchId);
    service.setOrderType(order.getId(), RISK, FUND_MANAGER);

    assertRefusedAndStillADraft(
        () -> service.giveFirstConfirmation(batchId, reviewedVersion, PORTFOLIO_MANAGER),
        CONFLICT,
        batchId);
    assertThat(auditEventRepository.findByBatchIdAndEventType(batchId, "BATCH_FIRST_CONFIRMED"))
        .isEmpty();
  }

  @Test
  void aSenderWhoReviewedTheVersionBeforeAChangeCannotSendTheChangedBatch() {
    TransactionOrder order = draftOrderInABatchPreparedBy(PORTFOLIO_MANAGER);
    Long batchId = order.getBatch().getId();
    Long reviewedVersion = currentVersion(batchId);
    service.setOrderType(order.getId(), RISK, PORTFOLIO_MANAGER);
    service.giveFirstConfirmation(batchId, currentVersion(batchId), PORTFOLIO_MANAGER);

    assertRefusedAndStillADraft(
        () ->
            service.confirmAndSend(
                List.of(new ReviewedBatch(batchId, reviewedVersion)), FUND_MANAGER),
        CONFLICT,
        batchId);
  }

  @Test
  void theFirstConfirmationsLockConflictsWhenTheBatchChangedAfterItWasLoaded() {
    TransactionOrder order = draftOrderInABatchPreparedBy(PORTFOLIO_MANAGER);
    Long batchId = order.getBatch().getId();
    TransactionTemplate changeInItsOwnTransaction = new TransactionTemplate(transactionManager);
    changeInItsOwnTransaction.setPropagationBehavior(PROPAGATION_REQUIRES_NEW);

    assertThatThrownBy(
            () ->
                new TransactionTemplate(transactionManager)
                    .executeWithoutResult(
                        firstConfirmation -> {
                          TransactionBatch loadedBeforeTheChange =
                              batchRepository.findById(batchId).orElseThrow();
                          changeInItsOwnTransaction.executeWithoutResult(
                              change -> service.setOrderType(order.getId(), NAV, FUND_MANAGER));
                          batchRepository.lockAgainstConcurrentChange(loadedBeforeTheChange);
                        }))
        .isInstanceOf(ObjectOptimisticLockingFailureException.class);
  }

  @Test
  void anOrderTypeChangeMovesTheBatchVersionSoAConfirmationThatReadTheBatchBeforeItConflicts() {
    TransactionOrder order = draftOrderInABatchPreparedBy(PORTFOLIO_MANAGER);
    Long batchId = order.getBatch().getId();
    TransactionTemplate changeInItsOwnTransaction = new TransactionTemplate(transactionManager);
    changeInItsOwnTransaction.setPropagationBehavior(PROPAGATION_REQUIRES_NEW);

    assertThatThrownBy(
            () ->
                new TransactionTemplate(transactionManager)
                    .executeWithoutResult(
                        confirmation -> {
                          TransactionBatch readBeforeTheChange =
                              batchRepository.findById(batchId).orElseThrow();
                          changeInItsOwnTransaction.executeWithoutResult(
                              change -> service.setOrderType(order.getId(), RISK, FUND_MANAGER));
                          readBeforeTheChange.setStatus(CONFIRMED);
                          batchRepository.saveAndFlush(readBeforeTheChange);
                        }))
        .isInstanceOf(ObjectOptimisticLockingFailureException.class);
  }

  private void assertSentBy(String sender, Long batchId) {
    assertThat(batchRepository.findById(batchId))
        .get()
        .extracting(TransactionBatch::getStatus, TransactionBatch::getConfirmedBy)
        .containsExactly(CONFIRMED, sender);
    then(batchFinalizer)
        .should()
        .finalizeConfirmedBatches(
            argThat(
                batches ->
                    batches.stream()
                        .map(TransactionBatch::getId)
                        .toList()
                        .equals(List.of(batchId))),
            eq(FUND_MANAGERS_OWN_ADDRESS));
  }

  private TransactionOrder sentPurchaseOfTheMorning(TulevaFund fund) {
    TransactionBatch sent =
        batchRepository.save(
            TransactionBatch.builder()
                .fund(fund)
                .createdBy(PORTFOLIO_MANAGER)
                .status(BatchStatus.SENT)
                .createdAt(NOW.minusSeconds(7200))
                .build());
    return orderRepository.save(
        order(sent)
            .instrumentIsin("IE00BFG1TM61")
            .orderStatus(OrderStatus.SENT)
            .orderTimestamp(NOW.minusSeconds(7000))
            .build());
  }

  private void calculatedAt(
      TulevaFund fund,
      LocalDate asOfDate,
      UnaryOperator<TransactionCommand.TransactionCommandBuilder> outcome,
      Instant processedAt) {
    commandRepository.save(
        outcome
            .apply(
                TransactionCommand.builder()
                    .fund(fund)
                    .asOfDate(asOfDate)
                    .status(CommandStatus.CALCULATED)
                    .actor(PORTFOLIO_MANAGER)
                    .createdAt(processedAt.minusSeconds(60))
                    .processedAt(processedAt))
            .build());
  }

  private static TransactionExecution executionOf(TransactionOrder order, Instant bookedAt) {
    return TransactionExecution.builder()
        .orderId(order.getId())
        .executedQuantity(new BigDecimal("100"))
        .totalConsideration(new BigDecimal("12000.00"))
        .source("SEB_OOTEL")
        .createdAt(bookedAt)
        .updatedAt(bookedAt)
        .build();
  }

  private Long currentVersion(Long batchId) {
    return batchRepository.findById(batchId).orElseThrow().getVersion();
  }

  private void assertRefusedAndStillADraft(
      ThrowingCallable attempt, HttpStatus status, Long batchId) {
    assertThatThrownBy(attempt)
        .isInstanceOfSatisfying(
            ResponseStatusException.class,
            exception -> assertThat(exception.getStatusCode()).isEqualTo(status));
    assertThat(batchRepository.findById(batchId))
        .get()
        .extracting(TransactionBatch::getStatus)
        .isEqualTo(DRAFT);
  }

  private TransactionOrder draftOrderInABatchPreparedBy(String operator) {
    return draftOrderInABatchPreparedBy(operator, TUK75);
  }

  private TransactionOrder draftOrderInABatchPreparedBy(String operator, TulevaFund fund) {
    return draftOrderWithRecordedChecks(
        TransactionBatch.builder().fund(fund).createdBy(operator).createdAt(NOW).build(),
        List.of());
  }

  private Long draftOfTheFundCalculatedAt(Instant calculatedAt) {
    return draftOrderWithRecordedChecks(
            TransactionBatch.builder()
                .fund(TUK75)
                .createdBy(PORTFOLIO_MANAGER)
                .createdAt(calculatedAt)
                .build(),
            List.of())
        .getBatch()
        .getId();
  }

  private TransactionOrder draftOrderWithRecordedChecks(
      TransactionBatch unsaved, List<PreTradeFinding> findings) {
    if (unsaved.getMetadata().isEmpty()) {
      unsaved.setMetadata(CALCULATED_FOR_TODAY);
    }
    TransactionBatch batch = batchRepository.save(unsaved);
    recordPreTradeChecks(batch, findings);
    return orderRepository.save(order(batch).build());
  }

  private TransactionBatch emptyDraftWithPassingChecks() {
    TransactionBatch batch =
        batchRepository.save(
            TransactionBatch.builder()
                .fund(TUK75)
                .createdBy(PORTFOLIO_MANAGER)
                .createdAt(NOW)
                .metadata(CALCULATED_FOR_TODAY)
                .build());
    recordPreTradeChecks(batch, List.of());
    return batch;
  }

  private void recordPreTradeChecks(TransactionBatch batch, List<PreTradeFinding> findings) {
    auditEventRepository.save(
        TransactionAuditEvent.builder()
            .batch(batch)
            .eventType("CALCULATION_COMPLETED")
            .actor("system")
            .payload(
                Map.of("preTradeChecks", new PreTradeCheckResult(findings, null, null).payload()))
            .build());
  }

  private static TransactionOrder.TransactionOrderBuilder order(TransactionBatch batch) {
    return TransactionOrder.builder()
        .batch(batch)
        .fund(batch.getFund())
        .instrumentIsin(ISIN)
        .transactionType(BUY)
        .instrumentType(ETF)
        .orderQuantity(new BigDecimal("15007"))
        .orderVenue(SEB)
        .orderUuid(UUID.randomUUID());
  }
}
