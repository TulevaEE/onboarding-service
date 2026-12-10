package ee.tuleva.onboarding.investment.transaction;

import static ee.tuleva.onboarding.investment.transaction.BatchStatus.CONFIRMED;
import static ee.tuleva.onboarding.investment.transaction.BatchStatus.DISCARDED;
import static ee.tuleva.onboarding.investment.transaction.CommandStatus.CALCULATED;
import static ee.tuleva.onboarding.investment.transaction.InstrumentType.ETF;
import static ee.tuleva.onboarding.investment.transaction.OrderVenue.SEB;
import static ee.tuleva.onboarding.investment.transaction.PreTradeCheck.CASH_AFTER_TRADES;
import static ee.tuleva.onboarding.investment.transaction.PreTradeCheck.LIMITS;
import static ee.tuleva.onboarding.investment.transaction.PreTradeFindingKind.CASH_NOT_CHECKED;
import static ee.tuleva.onboarding.investment.transaction.PreTradeFindingKind.OWNERSHIP_LIMIT;
import static ee.tuleva.onboarding.investment.transaction.PreTradeFindingKind.POSITION_LIMIT;
import static ee.tuleva.onboarding.investment.transaction.PreTradeSeverity.WARNING;
import static ee.tuleva.onboarding.investment.transaction.TransactionBatch.AS_OF_DATE;
import static ee.tuleva.onboarding.investment.transaction.TransactionType.BUY;
import static ee.tuleva.onboarding.tulevafund.TulevaFund.TUK75;
import static ee.tuleva.onboarding.tulevafund.TulevaFund.TUV100;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.transaction.annotation.Propagation.NOT_SUPPORTED;

import ee.tuleva.onboarding.investment.epis.SettlementTimingWarningService;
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
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@DataJpaTest
@Transactional(propagation = NOT_SUPPORTED)
@Import({
  TechnicalBreachMarks.class,
  TransactionAdminService.class,
  BatchConfirmations.class,
  PreTradeCheckGate.class,
  OrderDuplicates.class,
  DraftSettlementTiming.class,
  TwoConfirmationsRule.class,
  AdminTokenAuthenticator.class,
  TechnicalBreachMarkIT.Config.class
})
class TechnicalBreachMarkIT {

  private static final String PREPARER = "operator-1";
  private static final String CONFIRMER = "operator-7";
  private static final Instant NOW = Instant.parse("2026-12-09T09:00:00Z");
  private static final LocalDate TODAY = LocalDate.parse("2026-12-09");
  private static final String BREACHED = "IE00000000A1";
  private static final String ALSO_BREACHED = "IE00000000B2";
  private static final String LATE_PRICE = "The index price was published late, no real breach";

  @Autowired private TechnicalBreachMarks marks;
  @Autowired private PreTradeCheckGate gate;
  @Autowired private TransactionAdminService service;
  @Autowired private TransactionBatchRepository batchRepository;
  @Autowired private TransactionOrderRepository orderRepository;
  @Autowired private TransactionCommandRepository commandRepository;
  @Autowired private TransactionAuditEventRepository auditEventRepository;

  @MockitoBean private TransactionPreparationService preparationService;
  @MockitoBean private TransactionBatchFinalizer batchFinalizer;
  @MockitoBean private DayFilesBuilder dayFilesBuilder;

  @MockitoBean private SettlementTimingWarningService settlementTimingWarningService;

  @TestConfiguration
  static class Config {

    @Bean
    AdminTokenProperties adminTokenProperties() {
      return new AdminTokenProperties(
          "shared-token", "ops-token", Map.of(PREPARER, "token-1", CONFIRMER, "token-7"));
    }

    @Bean
    OrderSendAccess orderSendAccess() {
      return operator ->
          CONFIRMER.equals(operator)
              ? Optional.of(new OrderSender("fundmanager@tuleva.ee", "Fund Manager"))
              : Optional.empty();
    }

    @Bean
    Clock clock() {
      return Clock.fixed(NOW, ZoneOffset.UTC);
    }
  }

  @AfterEach
  void cleanUp() {
    auditEventRepository.deleteAll();
    orderRepository.deleteAll();
    commandRepository.deleteAll();
    batchRepository.deleteAll();
  }

  @Test
  void aHardLimitBreachMarkedTechnicalWithAReason_isConfirmableWithAWarningNamingTheMark() {
    TransactionBatch batch = calculated(TUK75, hardLimitBreachOf(BREACHED));

    marks.mark(batch.getId(), positionLimitOf(BREACHED, LATE_PRICE), PREPARER);

    assertThat(gate.requireConfirmable(reloaded(batch)))
        .containsExactly(
            PreTradeFinding.warning(
                LIMITS,
                POSITION_LIMIT,
                BREACHED,
                "Marked as a technical breach by operator-1: " + LATE_PRICE + ". " + overIt()));
    service.giveFirstConfirmation(batch.getId(), reloaded(batch).getVersion(), PREPARER);
    service.confirmAndSend(
        List.of(new ReviewedBatch(batch.getId(), reloaded(batch).getVersion())), CONFIRMER);
    assertThat(reloaded(batch).getStatus()).isEqualTo(CONFIRMED);
  }

  @Test
  void anUnmarkedHardLimitBreach_blocksTheConfirmation_untilItIsMarkedToo() {
    TransactionBatch batch =
        calculated(TUK75, hardLimitBreachOf(BREACHED), hardLimitBreachOf(ALSO_BREACHED));
    marks.mark(batch.getId(), positionLimitOf(BREACHED, LATE_PRICE), PREPARER);

    assertThatThrownBy(
            () ->
                service.giveFirstConfirmation(
                    batch.getId(), reloaded(batch).getVersion(), PREPARER))
        .isInstanceOf(TransactionBatchRefusedException.class);

    marks.mark(batch.getId(), positionLimitOf(ALSO_BREACHED, LATE_PRICE), PREPARER);

    assertThat(gate.requireConfirmable(reloaded(batch)))
        .containsExactly(
            markedWarningOf(hardLimitBreachOf(BREACHED), PREPARER, LATE_PRICE),
            markedWarningOf(hardLimitBreachOf(ALSO_BREACHED), PREPARER, LATE_PRICE));
  }

  @Test
  void aFirstConfirmationGivenBeforeAMark_doesNotLetTheBatchBeSent_untilItIsGivenAgain() {
    TransactionBatch batch = calculated(TUK75, hardLimitBreachOf(BREACHED));
    marks.mark(batch.getId(), positionLimitOf(BREACHED, "A first reason"), PREPARER);
    service.giveFirstConfirmation(batch.getId(), reloaded(batch).getVersion(), PREPARER);

    marks.mark(batch.getId(), positionLimitOf(BREACHED, LATE_PRICE), PREPARER);

    assertThatThrownBy(
            () ->
                service.confirmAndSend(
                    List.of(new ReviewedBatch(batch.getId(), reloaded(batch).getVersion())),
                    CONFIRMER))
        .isInstanceOf(ResponseStatusException.class);
    service.giveFirstConfirmation(batch.getId(), reloaded(batch).getVersion(), PREPARER);
    service.confirmAndSend(
        List.of(new ReviewedBatch(batch.getId(), reloaded(batch).getVersion())), CONFIRMER);
    assertThat(reloaded(batch).getStatus()).isEqualTo(CONFIRMED);
  }

  @Test
  void aMarkOnVersionOne_doesNotApplyToTheRecalculatedVersionTwo() {
    TransactionBatch versionOne = calculated(TUK75, hardLimitBreachOf(BREACHED));
    marks.mark(versionOne.getId(), positionLimitOf(BREACHED, LATE_PRICE), PREPARER);
    discard(versionOne);

    TransactionBatch versionTwo = calculated(TUK75, hardLimitBreachOf(BREACHED));

    assertThatThrownBy(() -> gate.requireConfirmable(reloaded(versionTwo)))
        .isInstanceOf(TransactionBatchRefusedException.class);
    assertThat(commandOf(versionTwo).getTechnicalBreaches()).isEmpty();
  }

  @Test
  void cashBelowReserveHardMarkedTechnical_isConfirmableForThatFundOnly() {
    TransactionBatch marked = calculated(TUK75, cashBelowReserveHard());
    TransactionBatch otherFund = calculated(TUV100, cashBelowReserveHard());

    marks.mark(marked.getId(), cashOf("Redemptions paid out before the cash report"), PREPARER);

    assertThat(gate.requireConfirmable(reloaded(marked)))
        .containsExactly(
            markedWarningOf(
                cashBelowReserveHard(), PREPARER, "Redemptions paid out before the cash report"));
    assertThatThrownBy(() -> gate.requireConfirmable(reloaded(otherFund)))
        .isInstanceOf(TransactionBatchRefusedException.class);
  }

  @Test
  void theMarkIsStoredOnTheVersionsCommandWithWhoAndWhen_andMovesTheBatchVersion() {
    TransactionBatch batch = calculated(TUK75, hardLimitBreachOf(BREACHED));
    Long versionBefore = batch.getVersion();

    marks.mark(batch.getId(), positionLimitOf(BREACHED, "A first reason"), PREPARER);
    marks.mark(batch.getId(), positionLimitOf(BREACHED, LATE_PRICE), CONFIRMER);

    assertThat(commandOf(batch).getTechnicalBreaches())
        .containsExactly(new TechnicalBreach(POSITION_LIMIT, BREACHED, LATE_PRICE, CONFIRMER, NOW));
    assertThat(reloaded(batch).getVersion()).isGreaterThan(versionBefore);
    assertThat(
            auditEventRepository.findByBatchIdAndEventType(
                batch.getId(), "TECHNICAL_BREACH_MARKED"))
        .extracting(TransactionAuditEvent::getActor)
        .containsExactly(PREPARER, CONFIRMER);
  }

  @Test
  void aMarkNamingNoBreachOfTheCalculation_isRefusedAndNotStored() {
    TransactionBatch batch = calculated(TUK75, hardLimitBreachOf(BREACHED));

    assertThatThrownBy(
            () -> marks.mark(batch.getId(), positionLimitOf(ALSO_BREACHED, LATE_PRICE), PREPARER))
        .isInstanceOf(TransactionBatchRefusedException.class);
    assertThatThrownBy(() -> marks.mark(batch.getId(), cashOf(LATE_PRICE), PREPARER))
        .isInstanceOf(TransactionBatchRefusedException.class);
    assertThat(commandOf(batch).getTechnicalBreaches()).isEmpty();
  }

  @Test
  void aCashCheckThatCouldNotRunAndAnOwnershipLimit_cannotBeMarkedTechnical() {
    TransactionBatch batch =
        calculated(
            TUK75,
            PreTradeFinding.error(
                CASH_AFTER_TRADES,
                CASH_NOT_CHECKED,
                "Cash after the trades not checked: the fund limit has no reserve_soft or no reserve_hard"),
            PreTradeFinding.error(
                LIMITS, OWNERSHIP_LIMIT, BREACHED, "Ownership at its hard limit: " + BREACHED));

    assertThatThrownBy(() -> marks.mark(batch.getId(), cashOf(LATE_PRICE), PREPARER))
        .isInstanceOf(TransactionBatchRefusedException.class);
    assertThatThrownBy(
            () ->
                marks.mark(
                    batch.getId(),
                    new MarkTechnicalBreachRequest(OWNERSHIP_LIMIT, BREACHED, LATE_PRICE),
                    PREPARER))
        .isInstanceOf(TransactionBatchRefusedException.class);
    assertThat(commandOf(batch).getTechnicalBreaches()).isEmpty();
  }

  @Test
  void aBatchNoLongerADraft_cannotBeMarked() {
    TransactionBatch batch = calculated(TUK75, hardLimitBreachOf(BREACHED));
    discard(batch);

    assertThatThrownBy(
            () -> marks.mark(batch.getId(), positionLimitOf(BREACHED, LATE_PRICE), PREPARER))
        .isInstanceOf(ResponseStatusException.class);
    assertThat(commandOf(batch).getTechnicalBreaches()).isEmpty();
  }

  private TransactionBatch calculated(TulevaFund fund, PreTradeFinding... findings) {
    TransactionBatch batch =
        batchRepository.save(
            TransactionBatch.builder()
                .fund(fund)
                .createdBy(PREPARER)
                .createdAt(NOW)
                .metadata(Map.of(AS_OF_DATE, TODAY.toString()))
                .build());
    commandRepository.save(
        TransactionCommand.builder()
            .fund(fund)
            .asOfDate(TODAY)
            .status(CALCULATED)
            .actor(PREPARER)
            .batchId(batch.getId())
            .createdAt(NOW)
            .build());
    auditEventRepository.save(
        TransactionAuditEvent.builder()
            .batch(batch)
            .eventType("CALCULATION_COMPLETED")
            .actor("system")
            .createdAt(NOW)
            .payload(
                Map.of(
                    "preTradeChecks",
                    new PreTradeCheckResult(List.of(findings), null, null).payload()))
            .build());
    orderRepository.save(
        TransactionOrder.builder()
            .batch(batch)
            .fund(fund)
            .instrumentIsin(BREACHED)
            .transactionType(BUY)
            .instrumentType(ETF)
            .orderQuantity(new BigDecimal("100"))
            .orderVenue(SEB)
            .orderUuid(UUID.randomUUID())
            .build());
    return batch;
  }

  private void discard(TransactionBatch batch) {
    TransactionBatch discarded = reloaded(batch);
    discarded.setStatus(DISCARDED);
    batchRepository.save(discarded);
  }

  private TransactionBatch reloaded(TransactionBatch batch) {
    return batchRepository.findById(batch.getId()).orElseThrow();
  }

  private TransactionCommand commandOf(TransactionBatch batch) {
    return commandRepository.findByBatchId(batch.getId()).orElseThrow();
  }

  private static String overIt() {
    return "A position stays over its hard limit after the trades: " + BREACHED + " 21%";
  }

  private static PreTradeFinding markedWarningOf(
      PreTradeFinding error, String markedBy, String reason) {
    return new PreTradeFinding(
        error.check(),
        error.kind(),
        WARNING,
        error.isin(),
        "Marked as a technical breach by %s: %s. %s".formatted(markedBy, reason, error.text()));
  }

  private static PreTradeFinding hardLimitBreachOf(String isin) {
    return PreTradeFinding.error(
        LIMITS,
        POSITION_LIMIT,
        isin,
        "A position stays over its hard limit after the trades: " + isin + " 21%");
  }

  private static PreTradeFinding cashBelowReserveHard() {
    return PreTradeFinding.error(
        CASH_AFTER_TRADES,
        PreTradeFindingKind.CASH_AFTER_TRADES,
        "Below reserve_hard: Cash after the trades EUR 10.00");
  }

  private static MarkTechnicalBreachRequest positionLimitOf(String isin, String reason) {
    return new MarkTechnicalBreachRequest(POSITION_LIMIT, isin, reason);
  }

  private static MarkTechnicalBreachRequest cashOf(String reason) {
    return new MarkTechnicalBreachRequest(PreTradeFindingKind.CASH_AFTER_TRADES, null, reason);
  }
}
