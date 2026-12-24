package ee.tuleva.onboarding.investment.transaction.ingest;

import static ee.tuleva.onboarding.investment.transaction.ingest.ExecutionChange.EXECUTION_UPDATED;
import static ee.tuleva.onboarding.investment.transaction.ingest.ExecutionChange.REGISTER_CORRECTION_REPLACED_BY_SEB;
import static java.util.Objects.requireNonNull;

import ee.tuleva.onboarding.investment.transaction.OrderStatus;
import ee.tuleva.onboarding.investment.transaction.TransactionExecution;
import ee.tuleva.onboarding.investment.transaction.TransactionExecutionRepository;
import ee.tuleva.onboarding.investment.transaction.TransactionOrder;
import ee.tuleva.onboarding.investment.transaction.TransactionOrderRepository;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Map;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

@Slf4j
@Component
@RequiredArgsConstructor
class SebExecutionUpserter {

  private final TransactionExecutionMapper executionMapper;
  private final TransactionExecutionRepository executionRepository;
  private final TransactionOrderRepository orderRepository;
  private final ReconciliationAuditRecorder auditRecorder;
  private final SebFundConfirmationNavDateWriter navDateWriter;

  boolean upsert(
      SebPendingTransactionRow row,
      TransactionOrder order,
      LocalDate reportDate,
      LocalDate asOfDate,
      @Nullable BigDecimal sebReportedQuantity,
      ReconciliationRun run) {
    if (wouldOrphanExistingExecution(row, order)) {
      dateByFirstListingOnly(row, reportDate, asOfDate, run);
      return false;
    }
    Optional<TransactionExecution> existing =
        executionRepository
            .findByBrokerTransactionId(
                requireNonNull(row.ourRef(), "Missing ourRef: orderId=" + order.getId()))
            .or(() -> executionRecordedByRegisterCorrection(order));
    TransactionExecution execution;
    if (existing.isPresent() && existing.get().isRecordedByRegisterCorrection()) {
      execution = existing.get();
      replaceRegisterCorrection(
          execution, row, order, reportDate, asOfDate, sebReportedQuantity, run);
    } else if (existing.isPresent()) {
      execution = existing.get();
      Map<String, Object> before = executionMapper.mutableFieldsForDeltaAudit(execution);
      executionMapper.applyTo(execution, row, order);
      if (run.mode() == ReconciliationMode.REPLAY) {
        execution.setReportedDate(firstListedOn(run, row, asOfDate));
      }
      executionRepository.save(execution);
      Map<String, Object> after = executionMapper.mutableFieldsForDeltaAudit(execution);
      if (!before.equals(after)) {
        auditRecorder.recordExecutionChange(
            EXECUTION_UPDATED, order, row, reportDate, before, after, sebReportedQuantity);
      }
    } else {
      execution = executionMapper.toExecution(row, order, firstListedOn(run, row, asOfDate));
      executionRepository.save(execution);
      auditRecorder.recordExecutionMatched(order, row, reportDate, sebReportedQuantity);
    }
    navDateWriter.writeTo(execution, order);

    order.setOrderStatus(OrderStatus.EXECUTED);
    orderRepository.save(order);
    return true;
  }

  private Optional<TransactionExecution> executionRecordedByRegisterCorrection(
      TransactionOrder order) {
    return executionRepository.findAllByOrderId(order.getId()).stream()
        .filter(TransactionExecution::isRecordedByRegisterCorrection)
        .findFirst();
  }

  private void replaceRegisterCorrection(
      TransactionExecution execution,
      SebPendingTransactionRow row,
      TransactionOrder order,
      LocalDate reportDate,
      LocalDate asOfDate,
      @Nullable BigDecimal sebReportedQuantity,
      ReconciliationRun run) {
    Map<String, Object> before = executionMapper.mutableFieldsForDeltaAudit(execution);
    executionMapper.replaceWith(execution, row, order, firstListedOn(run, row, asOfDate));
    executionRepository.save(execution);
    auditRecorder.recordExecutionChange(
        REGISTER_CORRECTION_REPLACED_BY_SEB,
        order,
        row,
        reportDate,
        before,
        executionMapper.mutableFieldsForDeltaAudit(execution),
        sebReportedQuantity);
    log.info(
        "Register correction's execution replaced by SEB's listing: orderId={}, executionId={},"
            + " brokerTransactionId={}",
        order.getId(),
        execution.getId(),
        row.ourRef());
  }

  void dateByFirstListingOnly(
      SebPendingTransactionRow row,
      LocalDate reportDate,
      LocalDate asOfDate,
      ReconciliationRun run) {
    if (run.mode() != ReconciliationMode.REPLAY || row.ourRef() == null) {
      return;
    }
    LocalDate firstListedOn = firstListedOn(run, row, asOfDate);
    uniqueExecutionByBrokerRef(row.ourRef())
        .filter(execution -> !firstListedOn.equals(execution.getReportedDate()))
        .ifPresent(
            execution -> {
              TransactionOrder owner = owningOrderOf(execution);
              Map<String, Object> before = executionMapper.mutableFieldsForDeltaAudit(execution);
              execution.setReportedDate(firstListedOn);
              executionRepository.save(execution);
              auditRecorder.recordExecutionChange(
                  EXECUTION_UPDATED,
                  owner,
                  row,
                  reportDate,
                  before,
                  executionMapper.mutableFieldsForDeltaAudit(execution),
                  null);
            });
  }

  private TransactionOrder owningOrderOf(TransactionExecution execution) {
    return orderRepository
        .findById(execution.getOrderId())
        .orElseThrow(
            () ->
                new IllegalStateException(
                    "Execution's order not found: executionId="
                        + execution.getId()
                        + ", orderId="
                        + execution.getOrderId()));
  }

  private static LocalDate firstListedOn(
      ReconciliationRun run, SebPendingTransactionRow row, LocalDate asOfDate) {
    return run.mode() == ReconciliationMode.REPLAY
        ? run.listings().firstListedOn(row.ourRef()).orElse(asOfDate)
        : asOfDate;
  }

  private boolean wouldOrphanExistingExecution(
      SebPendingTransactionRow row, TransactionOrder order) {
    if (row.ourRef() == null) {
      return false;
    }
    Optional<TransactionExecution> byBrokerId = uniqueExecutionByBrokerRef(row.ourRef());
    if (byBrokerId.isEmpty()) {
      return false;
    }
    Long existingOrderId = byBrokerId.get().getOrderId();
    if (existingOrderId == null || existingOrderId.equals(order.getId())) {
      return false;
    }
    log.warn(
        "Refusing to re-link execution to different order: brokerTransactionId={},"
            + " existingOrderId={}, proposedOrderId={}, clientRef={}",
        row.ourRef(),
        existingOrderId,
        order.getId(),
        row.clientRef());
    return true;
  }

  private Optional<TransactionExecution> uniqueExecutionByBrokerRef(String brokerRef) {
    var matches = executionRepository.findAllByBrokerTransactionId(brokerRef);
    if (matches.size() > 1) {
      log.error(
          "Refusing ambiguous broker-ref match: brokerTransactionId={}, executionCount={}",
          brokerRef,
          matches.size());
      return Optional.empty();
    }
    return matches.stream().findFirst();
  }
}
