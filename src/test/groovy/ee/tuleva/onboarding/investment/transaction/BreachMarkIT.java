package ee.tuleva.onboarding.investment.transaction;

import static ee.tuleva.onboarding.investment.check.limit.BreachSeverity.HARD;
import static ee.tuleva.onboarding.investment.check.limit.BreachSeverity.SOFT;
import static ee.tuleva.onboarding.investment.transaction.BatchStatus.CONFIRMED;
import static ee.tuleva.onboarding.investment.transaction.BatchStatus.DISCARDED;
import static ee.tuleva.onboarding.investment.transaction.BatchStatus.DRAFT;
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
import static ee.tuleva.onboarding.investment.transaction.TransactionType.SELL;
import static ee.tuleva.onboarding.tulevafund.TulevaFund.TUK75;
import static ee.tuleva.onboarding.tulevafund.TulevaFund.TUV100;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;
import static org.assertj.core.api.InstanceOfAssertFactories.STRING;
import static org.springframework.transaction.annotation.Propagation.NOT_SUPPORTED;

import ee.tuleva.onboarding.deadline.PublicHolidays;
import ee.tuleva.onboarding.investment.SettableClock;
import ee.tuleva.onboarding.investment.calendar.EstonianCalendar;
import ee.tuleva.onboarding.investment.check.limit.HardPositionBreaches;
import ee.tuleva.onboarding.investment.check.limit.StoredPositionChecks;
import ee.tuleva.onboarding.investment.epis.SettlementTimingWarningService;
import ee.tuleva.onboarding.tulevafund.TulevaFund;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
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
  BreachMarks.class,
  RebalanceDeadlines.class,
  HardPositionBreaches.class,
  StoredPositionChecks.class,
  TransactionAdminService.class,
  BatchConfirmations.class,
  PreTradeCheckGate.class,
  OrderDuplicates.class,
  DraftSettlementTiming.class,
  TwoConfirmationsRule.class,
  AdminTokenAuthenticator.class,
  EstonianCalendar.class,
  PublicHolidays.class,
  BreachMarkIT.Config.class
})
class BreachMarkIT {

  private static final String PREPARER = "operator-1";
  private static final String CONFIRMER = "operator-7";
  private static final Instant NOW = Instant.parse("2026-12-09T09:00:00Z");
  private static final LocalDate TODAY = LocalDate.parse("2026-12-09");
  private static final LocalDate THURSDAY = LocalDate.parse("2026-12-03");
  private static final LocalDate FRIDAY = LocalDate.parse("2026-12-04");
  private static final LocalDate MONDAY = LocalDate.parse("2026-12-07");
  private static final LocalDate TUESDAY = LocalDate.parse("2026-12-08");
  private static final LocalDate TOMORROW = LocalDate.parse("2026-12-10");
  private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("dd.MM.yyyy");
  private static final String BREACHED = "IE00000000A1";
  private static final String ALSO_BREACHED = "IE00000000B2";
  private static final String SOLD = "IE00000000C3";
  private static final LocalDate IN_TWO_WORKING_DAYS = LocalDate.parse("2026-12-11");
  private static final String PAYOUT_FIRST = "The PEVA payout is covered first";
  private static final String LATE_PRICE = "The index price was published late, no real breach";

  @Autowired private BreachMarks marks;
  @Autowired private PreTradeCheckGate gate;
  @Autowired private SettableClock clock;
  @Autowired private StoredPositionChecks positionChecks;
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
    SettableClock clock() {
      return new SettableClock();
    }
  }

  @BeforeEach
  void setUp() {
    clock.fixAt(NOW, ZoneOffset.UTC);
  }

  @AfterEach
  void cleanUp() {
    positionChecks.deleteAll();
    auditEventRepository.deleteAll();
    orderRepository.deleteAll();
    commandRepository.deleteAll();
    batchRepository.deleteAll();
  }

  @Test
  void aHardLimitBreachMarkedTechnicalWithAReason_isConfirmableWithAWarningNamingTheMark() {
    TransactionBatch batch = calculated(TUK75, hardLimitBreachOf(BREACHED));

    marks.markTechnical(batch.getId(), positionLimitOf(BREACHED, LATE_PRICE), PREPARER);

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
    marks.markTechnical(batch.getId(), positionLimitOf(BREACHED, LATE_PRICE), PREPARER);

    assertThatThrownBy(
            () ->
                service.giveFirstConfirmation(
                    batch.getId(), reloaded(batch).getVersion(), PREPARER))
        .isInstanceOf(TransactionBatchRefusedException.class);

    marks.markTechnical(batch.getId(), positionLimitOf(ALSO_BREACHED, LATE_PRICE), PREPARER);

    assertThat(gate.requireConfirmable(reloaded(batch)))
        .containsExactly(
            markedWarningOf(hardLimitBreachOf(BREACHED), PREPARER, LATE_PRICE),
            markedWarningOf(hardLimitBreachOf(ALSO_BREACHED), PREPARER, LATE_PRICE));
  }

  @Test
  void aFirstConfirmationGivenBeforeAMark_doesNotLetTheBatchBeSent_untilItIsGivenAgain() {
    TransactionBatch batch = calculated(TUK75, hardLimitBreachOf(BREACHED));
    marks.markTechnical(batch.getId(), positionLimitOf(BREACHED, "A first reason"), PREPARER);
    service.giveFirstConfirmation(batch.getId(), reloaded(batch).getVersion(), PREPARER);

    marks.markTechnical(batch.getId(), positionLimitOf(BREACHED, LATE_PRICE), PREPARER);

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
    marks.markTechnical(versionOne.getId(), positionLimitOf(BREACHED, LATE_PRICE), PREPARER);
    discard(versionOne);

    TransactionBatch versionTwo = calculated(TUK75, hardLimitBreachOf(BREACHED));

    assertThatThrownBy(() -> gate.requireConfirmable(reloaded(versionTwo)))
        .isInstanceOf(TransactionBatchRefusedException.class);
    assertThat(commandOf(versionTwo).getBreachMarks()).isEmpty();
  }

  @Test
  void cashBelowReserveHardMarkedTechnical_isConfirmableForThatFundOnly() {
    TransactionBatch marked = calculated(TUK75, cashBelowReserveHard());
    TransactionBatch otherFund = calculated(TUV100, cashBelowReserveHard());

    marks.markTechnical(
        marked.getId(), cashOf("Redemptions paid out before the cash report"), PREPARER);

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

    marks.markTechnical(batch.getId(), positionLimitOf(BREACHED, "A first reason"), PREPARER);
    marks.markTechnical(batch.getId(), positionLimitOf(BREACHED, LATE_PRICE), CONFIRMER);

    assertThat(commandOf(batch).getBreachMarks())
        .containsExactly(
            BreachMark.technical(POSITION_LIMIT, BREACHED, LATE_PRICE, CONFIRMER, NOW));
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
            () ->
                marks.markTechnical(
                    batch.getId(), positionLimitOf(ALSO_BREACHED, LATE_PRICE), PREPARER))
        .isInstanceOf(TransactionBatchRefusedException.class);
    assertThatThrownBy(() -> marks.markTechnical(batch.getId(), cashOf(LATE_PRICE), PREPARER))
        .isInstanceOf(TransactionBatchRefusedException.class);
    assertThat(commandOf(batch).getBreachMarks()).isEmpty();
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

    assertThatThrownBy(() -> marks.markTechnical(batch.getId(), cashOf(LATE_PRICE), PREPARER))
        .isInstanceOf(TransactionBatchRefusedException.class);
    assertThatThrownBy(
            () ->
                marks.markTechnical(
                    batch.getId(),
                    new MarkTechnicalBreachRequest(OWNERSHIP_LIMIT, BREACHED, LATE_PRICE),
                    PREPARER))
        .isInstanceOf(TransactionBatchRefusedException.class);
    assertThat(commandOf(batch).getBreachMarks()).isEmpty();
  }

  @Test
  void aBatchNoLongerADraft_cannotBeMarked() {
    TransactionBatch batch = calculated(TUK75, hardLimitBreachOf(BREACHED));
    discard(batch);

    assertThatThrownBy(
            () ->
                marks.markTechnical(batch.getId(), positionLimitOf(BREACHED, LATE_PRICE), PREPARER))
        .isInstanceOf(ResponseStatusException.class);
    assertThat(commandOf(batch).getBreachMarks()).isEmpty();
  }

  @Test
  void aRealBreachMarkedWithItsRebalanceDay_isConfirmedTwiceAndSentWithAWarningNamingTheMark() {
    TransactionBatch batch = calculatedSellingOtherPositions(hardLimitBreachOf(BREACHED));

    marks.markReal(batch.getId(), realBreachOf(BREACHED, IN_TWO_WORKING_DAYS), PREPARER);

    assertThat(gate.requireConfirmable(reloaded(batch)))
        .containsExactly(
            PreTradeFinding.warning(
                LIMITS,
                POSITION_LIMIT,
                BREACHED,
                "Marked as a real breach by operator-1, first detected on 09.12.2026, Rebalance"
                    + " follows on 11.12.2026: "
                    + PAYOUT_FIRST
                    + ". "
                    + overIt()));
    assertThatThrownBy(() -> send(batch, CONFIRMER)).isInstanceOf(ResponseStatusException.class);
    service.giveFirstConfirmation(batch.getId(), reloaded(batch).getVersion(), PREPARER);
    send(batch, CONFIRMER);
    assertThat(reloaded(batch).getStatus()).isEqualTo(CONFIRMED);
  }

  @Test
  void aRealBreachMark_isStoredApartFromATechnicalOne_withItsOwnAuditEvent() {
    TransactionBatch batch = calculatedSellingOtherPositions(hardLimitBreachOf(BREACHED));

    marks.markReal(batch.getId(), realBreachOf(BREACHED, IN_TWO_WORKING_DAYS), PREPARER);

    assertThat(commandOf(batch).getBreachMarks())
        .containsExactly(
            BreachMark.realWithRebalanceOn(
                IN_TWO_WORKING_DAYS,
                new RebalanceDeadline(TODAY, IN_TWO_WORKING_DAYS),
                BREACHED,
                PAYOUT_FIRST,
                PREPARER,
                NOW));
    assertThat(auditEventRepository.findByBatchIdAndEventType(batch.getId(), "REAL_BREACH_MARKED"))
        .extracting(TransactionAuditEvent::getActor, TransactionAuditEvent::getPayload)
        .containsExactly(
            tuple(
                PREPARER,
                Map.of(
                    "kind",
                    "POSITION_LIMIT",
                    "isin",
                    BREACHED,
                    "reason",
                    PAYOUT_FIRST,
                    "firstDetectedOn",
                    "2026-12-09",
                    "rebalanceDueOn",
                    "2026-12-11",
                    "rebalanceOn",
                    "2026-12-11")));
    assertThat(
            auditEventRepository.findByBatchIdAndEventType(
                batch.getId(), "TECHNICAL_BREACH_MARKED"))
        .isEmpty();
  }

  @Test
  void aBatchThatBuysTheBreachedInstrument_cannotBeMarkedReal() {
    TransactionBatch batch = calculated(TUK75, hardLimitBreachOf(BREACHED));

    assertThatThrownBy(
            () ->
                marks.markReal(
                    batch.getId(), realBreachOf(BREACHED, IN_TWO_WORKING_DAYS), PREPARER))
        .isInstanceOf(TransactionBatchRefusedException.class);
    assertThat(commandOf(batch).getBreachMarks()).isEmpty();
  }

  @Test
  void aPurchaseOfTheBreachedInstrumentInTheBatchAfterTheMark_stopsTheFirstConfirmation() {
    TransactionBatch batch = calculatedSellingOtherPositions(hardLimitBreachOf(BREACHED));
    marks.markReal(batch.getId(), realBreachOf(BREACHED, IN_TWO_WORKING_DAYS), PREPARER);

    orderIn(batch, BUY, BREACHED);

    assertThatThrownBy(
            () ->
                service.giveFirstConfirmation(
                    batch.getId(), reloaded(batch).getVersion(), PREPARER))
        .isInstanceOf(TransactionBatchRefusedException.class);
  }

  @Test
  void aPurchaseOfTheBreachedInstrumentInTheBatchAfterTheFirstConfirmation_stopsTheSend() {
    TransactionBatch batch = calculatedSellingOtherPositions(hardLimitBreachOf(BREACHED));
    marks.markReal(batch.getId(), realBreachOf(BREACHED, IN_TWO_WORKING_DAYS), PREPARER);
    service.giveFirstConfirmation(batch.getId(), reloaded(batch).getVersion(), PREPARER);

    orderIn(batch, BUY, BREACHED);

    assertThatThrownBy(() -> send(batch, CONFIRMER))
        .isInstanceOf(TransactionBatchRefusedException.class);
    assertThat(reloaded(batch).getStatus()).isEqualTo(DRAFT);
  }

  @Test
  void aRealBreachMark_leavesAnotherPositionsBreachBlocking_untilThatOneIsMarkedToo() {
    TransactionBatch batch =
        calculatedSellingOtherPositions(
            hardLimitBreachOf(BREACHED), hardLimitBreachOf(ALSO_BREACHED));
    marks.markReal(batch.getId(), realBreachOf(BREACHED, TODAY), PREPARER);

    assertThatThrownBy(() -> gate.requireConfirmable(reloaded(batch)))
        .isInstanceOf(TransactionBatchRefusedException.class);

    marks.markReal(batch.getId(), realBreachOf(ALSO_BREACHED, TODAY), PREPARER);

    assertThat(gate.requireConfirmable(reloaded(batch))).hasSize(2);
  }

  @Test
  void aRealBreachMark_leavesCashBelowReserveHardBlocking_untilThatIsMarkedTechnical() {
    TransactionBatch batch =
        calculatedSellingOtherPositions(hardLimitBreachOf(BREACHED), cashBelowReserveHard());
    marks.markReal(batch.getId(), realBreachOf(BREACHED, TODAY), PREPARER);

    assertThatThrownBy(() -> gate.requireConfirmable(reloaded(batch)))
        .isInstanceOf(TransactionBatchRefusedException.class);

    marks.markTechnical(batch.getId(), cashOf("The cash report is late"), PREPARER);

    assertThat(gate.requireConfirmable(reloaded(batch))).hasSize(2);
  }

  @ParameterizedTest
  @ValueSource(strings = {"2026-12-08", "2026-12-12", "2026-12-14"})
  void aRebalanceInThePastOnASaturdayOrLaterThanTwoWorkingDays_isRefused(LocalDate rebalanceOn) {
    TransactionBatch batch = calculatedSellingOtherPositions(hardLimitBreachOf(BREACHED));

    assertThatThrownBy(
            () -> marks.markReal(batch.getId(), realBreachOf(BREACHED, rebalanceOn), PREPARER))
        .isInstanceOf(TransactionBatchRefusedException.class);
    assertThat(commandOf(batch).getBreachMarks()).isEmpty();
  }

  @ParameterizedTest
  @ValueSource(strings = {"2026-12-09", "2026-12-10", "2026-12-11"})
  void aRebalanceOnTheMarkingDayOrWithinTwoWorkingDaysOfIt_isAccepted(LocalDate rebalanceOn) {
    TransactionBatch batch = calculatedSellingOtherPositions(hardLimitBreachOf(BREACHED));

    marks.markReal(batch.getId(), realBreachOf(BREACHED, rebalanceOn), PREPARER);

    assertThat(commandOf(batch).getBreachMarks())
        .extracting(BreachMark::rebalanceOn)
        .containsExactly(rebalanceOn);
  }

  @Test
  void theTwoWorkingDaysBeforeChristmasSkipTheHolidaysAndTheWeekend() {
    clock.fixAt(Instant.parse("2026-12-23T09:00:00Z"), ZoneOffset.UTC);
    TransactionBatch batch = calculatedSellingOtherPositions(hardLimitBreachOf(BREACHED));

    assertThatThrownBy(
            () ->
                marks.markReal(
                    batch.getId(), realBreachOf(BREACHED, LocalDate.of(2026, 12, 30)), PREPARER))
        .isInstanceOf(TransactionBatchRefusedException.class);
    marks.markReal(batch.getId(), realBreachOf(BREACHED, LocalDate.of(2026, 12, 29)), PREPARER);

    assertThat(commandOf(batch).getBreachMarks()).hasSize(1);
  }

  @Test
  void aBreachTheDailyCheckFoundToday_countsTheTwoWorkingDaysFromToday() {
    positionChecks.store(TUK75, BREACHED, SOFT, MONDAY);
    positionChecks.store(TUK75, BREACHED, HARD, TUESDAY);

    assertThatTheBreachWasFirstDetected(TODAY).withTheRebalanceDueOn(IN_TWO_WORKING_DAYS);
  }

  @Test
  void aBreachTheDailyCheckFoundYesterday_countsTheTwoWorkingDaysFromYesterday() {
    positionChecks.store(TUK75, BREACHED, HARD, MONDAY, TUESDAY);

    assertThatTheBreachWasFirstDetected(TUESDAY).withTheRebalanceDueOn(TOMORROW);
  }

  @Test
  void aBreachWhoseTwoWorkingDaysEndToday_takesOnlyTodayAndIsNotOverdue() {
    positionChecks.store(TUK75, BREACHED, HARD, FRIDAY, MONDAY, TUESDAY);

    assertThatTheBreachWasFirstDetected(MONDAY).withTheRebalanceDueOn(TODAY);
  }

  @Test
  void aBreachWhoseDeadlineHasPassed_takesOnlyTodayAndWarnsWhenTheDeadlineWas() {
    positionChecks.store(TUK75, BREACHED, HARD, THURSDAY, FRIDAY, MONDAY, TUESDAY);
    TransactionBatch batch = calculatedSellingOtherPositions(hardLimitBreachOf(BREACHED));

    assertThatMarkingIsRefusedFor(batch, TOMORROW);
    marks.markReal(batch.getId(), realBreachOf(BREACHED, TODAY), PREPARER);

    assertThat(commandOf(batch).getBreachMarks())
        .containsExactly(
            BreachMark.realWithRebalanceOn(
                TODAY,
                new RebalanceDeadline(FRIDAY, TUESDAY),
                BREACHED,
                PAYOUT_FIRST,
                PREPARER,
                NOW));
    assertThat(gate.requireConfirmable(reloaded(batch)))
        .containsExactly(
            PreTradeFinding.warning(
                LIMITS,
                POSITION_LIMIT,
                BREACHED,
                "Marked as a real breach by operator-1, first detected on 04.12.2026, Rebalance"
                    + " follows on 09.12.2026, after its deadline of 08.12.2026 passed: "
                    + PAYOUT_FIRST
                    + ". "
                    + overIt()));
    service.giveFirstConfirmation(batch.getId(), reloaded(batch).getVersion(), PREPARER);
    send(batch, CONFIRMER);
    assertThat(reloaded(batch).getStatus()).isEqualTo(CONFIRMED);
  }

  @Test
  void aBreachWhoseDeadlineHasPassedMarkedOnASaturday_takesOnlyTheNextWorkingDay() {
    positionChecks.store(TUK75, BREACHED, HARD, MONDAY, TUESDAY);
    clock.fixAt(Instant.parse("2026-12-12T09:00:00Z"), ZoneOffset.UTC);
    TransactionBatch batch = calculatedSellingOtherPositions(hardLimitBreachOf(BREACHED));

    assertThatMarkingIsRefusedFor(batch, LocalDate.of(2026, 12, 12));
    assertThatMarkingIsRefusedFor(batch, LocalDate.of(2026, 12, 15));
    marks.markReal(batch.getId(), realBreachOf(BREACHED, LocalDate.of(2026, 12, 14)), PREPARER);

    assertThat(commandOf(batch).getBreachMarks()).hasSize(1);
  }

  @Test
  void aBreachThatClearedAndCameBack_isFirstDetectedWhenItCameBack() {
    positionChecks.store(TUK75, BREACHED, HARD, THURSDAY);
    positionChecks.store(TUK75, BREACHED, SOFT, FRIDAY);
    positionChecks.store(TUK75, BREACHED, HARD, MONDAY, TUESDAY);

    assertThatTheBreachWasFirstDetected(TUESDAY).withTheRebalanceDueOn(TOMORROW);
  }

  @Test
  void aBreachOfAPositionThatWasSoldOffAndBoughtBack_isFirstDetectedWhenItCameBack() {
    positionChecks.store(TUK75, BREACHED, HARD, FRIDAY);
    positionChecks.storeWithoutPositions(TUK75, MONDAY);
    positionChecks.store(TUK75, BREACHED, HARD, TUESDAY);

    assertThatTheBreachWasFirstDetected(TODAY).withTheRebalanceDueOn(IN_TWO_WORKING_DAYS);
  }

  @Test
  void aDayWithoutAStoredCheckInsideTheRun_doesNotStartItAgain() {
    positionChecks.store(TUK75, BREACHED, HARD, FRIDAY, TUESDAY);

    assertThatTheBreachWasFirstDetected(MONDAY).withTheRebalanceDueOn(TODAY);
  }

  @Test
  void aBreachTheLatestCheckNoLongerHad_isFirstDetectedOnTheMarkingDay() {
    positionChecks.store(TUK75, BREACHED, HARD, FRIDAY, MONDAY);
    positionChecks.store(TUK75, BREACHED, SOFT, TUESDAY);

    assertThatTheBreachWasFirstDetected(TODAY).withTheRebalanceDueOn(IN_TWO_WORKING_DAYS);
  }

  @Test
  void anotherFundsOrAnotherPositionsBreach_saysNothingAboutWhenThisOneWasDetected() {
    positionChecks.store(TUV100, BREACHED, HARD, FRIDAY, MONDAY, TUESDAY);
    positionChecks.store(TUK75, ALSO_BREACHED, HARD, FRIDAY, MONDAY, TUESDAY);

    assertThatTheBreachWasFirstDetected(TODAY).withTheRebalanceDueOn(IN_TWO_WORKING_DAYS);
  }

  @Test
  void aBreachMarkedRealBeforeTheDailyCheckHadIt_keepsItsFirstDetectionOnTheNextDay() {
    positionChecks.store(TUK75, BREACHED, SOFT, TUESDAY);
    markedRealOn(TODAY, BREACHED, IN_TWO_WORKING_DAYS);
    positionChecks.store(TUK75, BREACHED, HARD, TODAY);

    assertThatThrownBy(() -> markedRealOn(TOMORROW, BREACHED, LocalDate.of(2026, 12, 14)))
        .isInstanceOf(TransactionBatchRefusedException.class);
    assertThat(markedRealOn(TOMORROW, BREACHED, IN_TWO_WORKING_DAYS))
        .extracting(BreachMark::firstDetectedOn, BreachMark::rebalanceDueOn)
        .containsExactly(TODAY, IN_TWO_WORKING_DAYS);
  }

  @Test
  void aBreachMarkedRealDayAfterDayWithoutADailyCheck_keepsTheFirstMarkingDay() {
    markedRealOn(TUESDAY, BREACHED, TUESDAY);
    markedRealOn(TODAY, BREACHED, TODAY);

    assertThat(markedRealOn(TOMORROW, BREACHED, TOMORROW))
        .extracting(BreachMark::firstDetectedOn, BreachMark::rebalanceDueOn)
        .containsExactly(TUESDAY, TOMORROW);
  }

  @Test
  void aBreachMarkedRealThatADailyCheckSinceNoLongerHad_isFirstDetectedWhenItCameBack() {
    markedRealOn(MONDAY, BREACHED, MONDAY);
    positionChecks.store(TUK75, BREACHED, SOFT, MONDAY);
    positionChecks.store(TUK75, BREACHED, HARD, TUESDAY);

    assertThatTheBreachWasFirstDetected(TODAY).withTheRebalanceDueOn(IN_TWO_WORKING_DAYS);
  }

  @Test
  void anotherFundsOrAnotherPositionsRealMark_saysNothingAboutWhenThisOneWasDetected() {
    clock.fixAt(MONDAY.atTime(9, 0).toInstant(ZoneOffset.UTC), ZoneOffset.UTC);
    TransactionBatch otherFund = calculatedWithoutOrders(TUV100, hardLimitBreachOf(BREACHED));
    marks.markReal(otherFund.getId(), realBreachOf(BREACHED, MONDAY), PREPARER);
    markedRealOn(MONDAY, ALSO_BREACHED, MONDAY);
    clock.fixAt(NOW, ZoneOffset.UTC);

    assertThatTheBreachWasFirstDetected(TODAY).withTheRebalanceDueOn(IN_TWO_WORKING_DAYS);
  }

  private BreachMark markedRealOn(LocalDate day, String isin, LocalDate rebalanceOn) {
    clock.fixAt(day.atTime(9, 0).toInstant(ZoneOffset.UTC), ZoneOffset.UTC);
    TransactionBatch batch = calculatedSellingOtherPositions(hardLimitBreachOf(isin));
    BreachMark mark = marks.markReal(batch.getId(), realBreachOf(isin, rebalanceOn), PREPARER);
    clock.fixAt(NOW, ZoneOffset.UTC);
    return mark;
  }

  private DetectedBreach assertThatTheBreachWasFirstDetected(LocalDate firstDetectedOn) {
    return rebalanceDueOn -> {
      TransactionBatch batch = calculatedSellingOtherPositions(hardLimitBreachOf(BREACHED));

      assertThatMarkingIsRefusedFor(batch, rebalanceDueOn.plusDays(1));
      marks.markReal(batch.getId(), realBreachOf(BREACHED, rebalanceDueOn), PREPARER);

      assertThat(commandOf(batch).getBreachMarks())
          .containsExactly(
              BreachMark.realWithRebalanceOn(
                  rebalanceDueOn,
                  new RebalanceDeadline(firstDetectedOn, rebalanceDueOn),
                  BREACHED,
                  PAYOUT_FIRST,
                  PREPARER,
                  NOW));
      assertThat(gate.requireConfirmable(reloaded(batch)))
          .extracting(PreTradeFinding::text)
          .singleElement(STRING)
          .contains("first detected on " + firstDetectedOn.format(DATE))
          .doesNotContain("passed");
    };
  }

  private interface DetectedBreach {
    void withTheRebalanceDueOn(LocalDate rebalanceDueOn);
  }

  private void assertThatMarkingIsRefusedFor(TransactionBatch batch, LocalDate rebalanceOn) {
    assertThatThrownBy(
            () -> marks.markReal(batch.getId(), realBreachOf(BREACHED, rebalanceOn), PREPARER))
        .isInstanceOf(TransactionBatchRefusedException.class);
  }

  private void send(TransactionBatch batch, String sender) {
    service.confirmAndSend(
        List.of(new ReviewedBatch(batch.getId(), reloaded(batch).getVersion())), sender);
  }

  private static MarkRealBreachRequest realBreachOf(String isin, LocalDate rebalanceOn) {
    return new MarkRealBreachRequest(isin, PAYOUT_FIRST, rebalanceOn);
  }

  private TransactionBatch calculated(TulevaFund fund, PreTradeFinding... findings) {
    TransactionBatch batch = calculatedWithoutOrders(fund, findings);
    orderIn(batch, BUY, BREACHED);
    return batch;
  }

  private TransactionBatch calculatedSellingOtherPositions(PreTradeFinding... findings) {
    TransactionBatch batch = calculatedWithoutOrders(TUK75, findings);
    orderIn(batch, SELL, SOLD);
    return batch;
  }

  private void orderIn(TransactionBatch batch, TransactionType side, String isin) {
    orderRepository.save(
        TransactionOrder.builder()
            .batch(batch)
            .fund(batch.getFund())
            .instrumentIsin(isin)
            .transactionType(side)
            .instrumentType(ETF)
            .orderQuantity(new BigDecimal("100"))
            .orderVenue(SEB)
            .orderUuid(UUID.randomUUID())
            .build());
  }

  private TransactionBatch calculatedWithoutOrders(TulevaFund fund, PreTradeFinding... findings) {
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
