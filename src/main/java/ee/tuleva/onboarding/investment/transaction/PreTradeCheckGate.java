package ee.tuleva.onboarding.investment.transaction;

import static ee.tuleva.onboarding.investment.transaction.GuardedChecks.guarded;
import static ee.tuleva.onboarding.investment.transaction.PreTradeCheck.DUPLICATES;
import static ee.tuleva.onboarding.investment.transaction.PreTradeCheck.VENUE_AND_ORDER_TYPE;
import static ee.tuleva.onboarding.investment.transaction.PreTradeSeverity.ERROR;

import java.util.List;
import java.util.function.Predicate;
import java.util.stream.Stream;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.NullMarked;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
@NullMarked
class PreTradeCheckGate {

  private static final String CALCULATION_COMPLETED = "CALCULATION_COMPLETED";

  private final TransactionOrderRepository orderRepository;
  private final TransactionAuditEventRepository auditEventRepository;
  private final OrderDuplicates orderDuplicates;

  void requireConfirmable(TransactionBatch batch) {
    List<TransactionOrder> orders = orderRepository.findByBatchId(batch.getId());
    if (orders.isEmpty()) {
      throw new TransactionBatchRefusedException(
          "The batch has no orders, there is nothing to confirm or send: batchId=" + batch.getId());
    }
    List<PreTradeFinding> errors =
        Stream.concat(
                recordedFor(batch).stream()
                    .filter(Predicate.not(PreTradeChecks::checkedAgainBeforeConfirmation)),
                checkedAgain(batch, orders))
            .filter(finding -> finding.is(ERROR))
            .toList();
    if (!errors.isEmpty()) {
      throw new TransactionBatchRefusedException(
          "A pre-trade check found an error, the batch cannot be confirmed: batchId=%s, errors=%s"
              .formatted(
                  batch.getId(),
                  errors.stream()
                      .map(error -> error.check().code() + " " + error.text())
                      .toList()));
    }
  }

  private Stream<PreTradeFinding> checkedAgain(
      TransactionBatch batch, List<TransactionOrder> orders) {
    return Stream.concat(
        guarded(VENUE_AND_ORDER_TYPE, () -> OrderVenueCheck.orderTypes(orders)).stream(),
        guarded(DUPLICATES, () -> orderDuplicates.of(batch, orders)).stream());
  }

  private List<PreTradeFinding> recordedFor(TransactionBatch batch) {
    return PreTradeCheckResult.recordedIn(
            TransactionAuditEvent.calculationSnapshotIn(
                auditEventRepository.findByBatchIdAndEventType(
                    batch.getId(), CALCULATION_COMPLETED)))
        .orElseThrow(
            () ->
                new TransactionBatchRefusedException(
                    "The batch has no pre-trade checks on record, recalculate it: batchId="
                        + batch.getId()));
  }
}
