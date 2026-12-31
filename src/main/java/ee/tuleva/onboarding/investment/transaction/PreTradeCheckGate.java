package ee.tuleva.onboarding.investment.transaction;

import static ee.tuleva.onboarding.investment.JobRunSchedule.TIMEZONE;
import static ee.tuleva.onboarding.investment.transaction.GuardedChecks.guarded;
import static ee.tuleva.onboarding.investment.transaction.PreTradeCheck.DUPLICATES;
import static ee.tuleva.onboarding.investment.transaction.PreTradeCheck.SETTLEMENT_TIMING;
import static ee.tuleva.onboarding.investment.transaction.PreTradeCheck.VENUE_AND_ORDER_TYPE;
import static ee.tuleva.onboarding.investment.transaction.PreTradeSeverity.ERROR;
import static ee.tuleva.onboarding.investment.transaction.TransactionBatch.AS_OF_DATE;

import ee.tuleva.onboarding.tulevafund.TulevaFund;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.Optional;
import java.util.function.Predicate;
import java.util.stream.Stream;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.NullMarked;
import org.springframework.stereotype.Component;

@Slf4j
@Component
@RequiredArgsConstructor
@NullMarked
class PreTradeCheckGate {

  private static final ZoneId TALLINN = ZoneId.of(TIMEZONE);
  private static final String CALCULATION_COMPLETED = "CALCULATION_COMPLETED";
  private static final List<String> CANCELLATIONS = List.of("ORDER_CANCELLED", "BATCH_CANCELLED");

  private final TransactionOrderRepository orderRepository;
  private final TransactionAuditEventRepository auditEventRepository;
  private final TransactionExecutionRepository executionRepository;
  private final TransactionCommandRepository commandRepository;
  private final OrderDuplicates orderDuplicates;
  private final DraftSettlementTiming settlementTiming;
  private final Clock clock;

  List<PreTradeFinding> requireConfirmable(TransactionBatch batch) {
    List<TransactionOrder> orders = orderRepository.findByBatchId(batch.getId());
    if (orders.isEmpty()) {
      throw new TransactionBatchRefusedException(
          "The batch has no orders, there is nothing to confirm or send: batchId=" + batch.getId());
    }
    requireCalculatedForToday(batch);
    requireNoOrderBookChangeSinceTheCalculation(batch);
    List<BreachMark> marked = breachMarksApplyingTo(batch, orders);
    List<PreTradeFinding> errors = errorsOf(batch, orders);
    requireNoneLeftUnmarked(batch, errors, marked);
    return errors.stream()
        .flatMap(error -> letThroughAsMarked(batch, error, marked).stream())
        .toList();
  }

  private List<PreTradeFinding> errorsOf(TransactionBatch batch, List<TransactionOrder> orders) {
    return Stream.concat(
            recordedFor(batch).stream()
                .filter(Predicate.not(PreTradeChecks::checkedAgainBeforeConfirmation)),
            checkedAgain(batch, orders))
        .filter(finding -> finding.is(ERROR))
        .toList();
  }

  private static void requireNoneLeftUnmarked(
      TransactionBatch batch, List<PreTradeFinding> errors, List<BreachMark> marked) {
    List<PreTradeFinding> blocking =
        errors.stream().filter(error -> BreachMark.warningFor(marked, error).isEmpty()).toList();
    if (!blocking.isEmpty()) {
      throw new TransactionBatchRefusedException(
          "A pre-trade check found an error, the batch cannot be confirmed: batchId=%s, errors=%s"
              .formatted(
                  batch.getId(),
                  blocking.stream()
                      .map(error -> error.check().code() + " " + error.text())
                      .toList()));
    }
  }

  private static Optional<PreTradeFinding> letThroughAsMarked(
      TransactionBatch batch, PreTradeFinding error, List<BreachMark> marked) {
    Optional<PreTradeFinding> warning = BreachMark.warningFor(marked, error);
    warning.ifPresent(
        marking ->
            log.info(
                "Pre-trade gate let a marked breach through: batchId={}, check={}, isin={}",
                batch.getId(),
                marking.check().code(),
                marking.isin()));
    return warning;
  }

  private List<BreachMark> breachMarksApplyingTo(
      TransactionBatch batch, List<TransactionOrder> orders) {
    return commandRepository.findByBatchId(batch.getId()).stream()
        .flatMap(command -> command.getBreachMarks().stream())
        .filter(mark -> mark.appliesTo(orders))
        .toList();
  }

  private void requireCalculatedForToday(TransactionBatch batch) {
    LocalDate today = LocalDate.now(clock.withZone(TALLINN));
    if (!batch.getCreatedAt().atZone(TALLINN).toLocalDate().equals(today)) {
      throw recalculate(batch, "it was calculated on an earlier day");
    }
    Object asOfDate = batch.getMetadata().get(AS_OF_DATE);
    if (asOfDate == null) {
      throw recalculate(batch, "it has no as-of date on record");
    }
    if (!today.toString().equals(asOfDate)) {
      throw recalculate(batch, "it was calculated for another date than today");
    }
  }

  private void requireNoOrderBookChangeSinceTheCalculation(TransactionBatch batch) {
    Instant calculatedAt = batch.getCreatedAt();
    if (orderRepository.existsByFundAndOrderTimestampGreaterThanEqual(batch.getFund(), calculatedAt)
        || auditEventRepository.countFundEventsSince(batch.getFund(), CANCELLATIONS, calculatedAt)
            > 0) {
      throw recalculate(batch, "orders of the fund were sent or cancelled after it was calculated");
    }
    if (executionRepository.existsForFundUpdatedSince(batch.getFund(), calculatedAt)) {
      throw recalculate(batch, "executions of the fund were booked after it was calculated");
    }
    if (aLaterRunOfTheFundFoundNoTradesNeeded(batch.getFund(), calculatedAt)) {
      throw new TransactionBatchRefusedException(
          ("Discard the batch, a later calculation of the fund found that no trades are needed"
                  + " (recalculate if the inputs have changed since): batchId=%s, fund=%s")
              .formatted(batch.getId(), batch.getFund()));
    }
  }

  private boolean aLaterRunOfTheFundFoundNoTradesNeeded(TulevaFund fund, Instant calculatedAt) {
    return commandRepository
        .existsByFundAndAsOfDateAndStatusAndSuggestedModeAndModeIsNullAndProcessedAtGreaterThan(
            fund,
            LocalDate.now(clock.withZone(TALLINN)),
            CommandStatus.CALCULATED,
            SuggestedMode.NO_TRADES,
            calculatedAt);
  }

  private static TransactionBatchRefusedException recalculate(
      TransactionBatch batch, String reason) {
    return new TransactionBatchRefusedException(
        "Recalculate the batch, %s: batchId=%s, fund=%s"
            .formatted(reason, batch.getId(), batch.getFund()));
  }

  private Stream<PreTradeFinding> checkedAgain(
      TransactionBatch batch, List<TransactionOrder> orders) {
    return Stream.of(
            guarded(VENUE_AND_ORDER_TYPE, () -> OrderVenueCheck.orderTypes(orders)),
            guarded(DUPLICATES, () -> orderDuplicates.of(batch, orders)),
            guarded(
                SETTLEMENT_TIMING,
                () ->
                    settlementTiming.check(
                        batch.getFund(),
                        orders,
                        PreTradeCheckResult.cashAfterTradesRecordedIn(
                            TransactionAuditEvent.calculationSnapshotIn(
                                auditEventRepository.findByBatchIdAndEventType(
                                    batch.getId(), CALCULATION_COMPLETED))))))
        .flatMap(List::stream);
  }

  List<PreTradeFinding> recordedFor(TransactionBatch batch) {
    try {
      return PreTradeCheckResult.recordedIn(
              TransactionAuditEvent.calculationSnapshotIn(
                  auditEventRepository.findByBatchIdAndEventType(
                      batch.getId(), CALCULATION_COMPLETED)))
          .orElseThrow(() -> recalculate(batch, "it has no pre-trade checks on record"));
    } catch (IllegalArgumentException unreadable) {
      throw recalculate(batch, "its recorded pre-trade checks cannot be read");
    }
  }
}
