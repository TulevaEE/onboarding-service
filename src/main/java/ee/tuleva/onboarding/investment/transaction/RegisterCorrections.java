package ee.tuleva.onboarding.investment.transaction;

import static ee.tuleva.onboarding.investment.JobRunSchedule.TIMEZONE;
import static ee.tuleva.onboarding.investment.transaction.InstrumentType.ETF;
import static ee.tuleva.onboarding.investment.transaction.OrderStatus.EXECUTED;
import static ee.tuleva.onboarding.investment.transaction.OrderStatus.SENT;
import static ee.tuleva.onboarding.investment.transaction.RegisterCorrectionKind.ACTUAL_SETTLEMENT_DATE;
import static ee.tuleva.onboarding.investment.transaction.RegisterCorrectionKind.EXPECTED_SETTLEMENT_DATE;
import static ee.tuleva.onboarding.investment.transaction.RegisterCorrectionKind.MISSING_EXECUTION;
import static ee.tuleva.onboarding.investment.transaction.RegisterCorrectionRefusal.BROKER_REFERENCE_IN_USE;
import static ee.tuleva.onboarding.investment.transaction.RegisterCorrectionRefusal.DATE_CHANGED_SINCE_PROPOSED;
import static ee.tuleva.onboarding.investment.transaction.RegisterCorrectionRefusal.DATE_UNCHANGED;
import static ee.tuleva.onboarding.investment.transaction.RegisterCorrectionRefusal.EXECUTION_NOT_FOUND;
import static ee.tuleva.onboarding.investment.transaction.RegisterCorrectionRefusal.ORDER_ALREADY_HAS_AN_EXECUTION;
import static ee.tuleva.onboarding.investment.transaction.RegisterCorrectionRefusal.ORDER_NOT_FOUND;
import static ee.tuleva.onboarding.investment.transaction.RegisterCorrectionRefusal.ORDER_NOT_SENT;
import static ee.tuleva.onboarding.investment.transaction.RegisterCorrectionRefusal.ORDER_NOT_SETTLED;
import static ee.tuleva.onboarding.investment.transaction.RegisterCorrectionRefusal.SETTLEMENT_BEFORE_TRADE;
import static ee.tuleva.onboarding.investment.transaction.TransactionExecution.SOURCE_REGISTER_CORRECTION;
import static java.math.RoundingMode.HALF_UP;

import ee.tuleva.onboarding.admin.StatedOperator;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Slf4j
@Service
@RequiredArgsConstructor
@NullMarked
public class RegisterCorrections {

  private static final ZoneId TALLINN = ZoneId.of(TIMEZONE);
  private static final int CONSIDERATION_SCALE = 2;

  private final TransactionOrderRepository orderRepository;
  private final TransactionExecutionRepository executionRepository;
  private final TransactionSettlementRepository settlementRepository;
  private final RegisterCorrectionLog correctionLog;
  private final SettlementDateCorrections settlementDates;

  @Transactional
  public RegisterCorrection recordMissingExecution(
      long orderId, MissingExecutionRequest request, StatedOperator approver) {
    correctionLog.requireUnappliedTwoPersonApproval(request.approval(), approver);
    if (request.settlementDate().isBefore(request.tradeDate())) {
      throw refused(
          SETTLEMENT_BEFORE_TRADE,
          "Settlement date before the trade date: orderId="
              + orderId
              + ", tradeDate="
              + request.tradeDate()
              + ", settlementDate="
              + request.settlementDate());
    }
    TransactionOrder order = lockedOrder(orderId);
    requireRecordable(order, request.brokerReference());
    TransactionExecution execution =
        executionRepository.save(executionOf(order, request, approver));
    order.setOrderStatus(EXECUTED);
    orderRepository.save(order);
    RegisterCorrection correction =
        correctionLog.record(
            RegisterCorrection.builder()
                .correctionKind(MISSING_EXECUTION)
                .orderId(order.getId())
                .executionId(execution.getId()),
            request.reason(),
            request.approval(),
            approver,
            executionPayload(execution));
    log.info(
        "Missing execution recorded by a register correction: orderId={}, executionId={},"
            + " correctionId={}, approvedBy={}",
        order.getId(),
        execution.getId(),
        correction.id(),
        approver.jti());
    return correction;
  }

  @Transactional
  public RegisterCorrection correctExpectedSettlementDate(
      long executionId, SettlementDateCorrectionRequest request, StatedOperator approver) {
    correctionLog.requireUnappliedTwoPersonApproval(request.approval(), approver);
    TransactionExecution execution =
        executionRepository
            .findById(executionId)
            .orElseThrow(
                () ->
                    refused(
                        EXECUTION_NOT_FOUND, "Execution not found: executionId=" + executionId));
    TransactionOrder order = lockedOrder(execution.getOrderId());
    LocalDate current = settlementDates.expectedSettlementDateOf(execution);
    requireStillAsProposed(current, request, "executionId=" + executionId);
    RegisterCorrection correction =
        correctionLog.record(
            RegisterCorrection.builder()
                .correctionKind(EXPECTED_SETTLEMENT_DATE)
                .orderId(order.getId())
                .executionId(execution.getId())
                .previousDate(current)
                .correctedDate(request.to()),
            request.reason(),
            request.approval(),
            approver,
            datePayload(current, request.to()));
    log.info(
        "Expected settlement date corrected: orderId={}, executionId={}, from={}, to={},"
            + " correctionId={}",
        order.getId(),
        executionId,
        current,
        request.to(),
        correction.id());
    return correction;
  }

  @Transactional
  public RegisterCorrection correctActualSettlementDate(
      long orderId, SettlementDateCorrectionRequest request, StatedOperator approver) {
    correctionLog.requireUnappliedTwoPersonApproval(request.approval(), approver);
    TransactionOrder order = lockedOrder(orderId);
    TransactionSettlement settlement =
        settlementRepository
            .findByOrderId(orderId)
            .orElseThrow(
                () -> refused(ORDER_NOT_SETTLED, "Order has no settlement: orderId=" + orderId));
    LocalDate current = settlementDates.actualSettlementDateOf(settlement);
    requireStillAsProposed(current, request, "orderId=" + orderId);
    RegisterCorrection correction =
        correctionLog.record(
            RegisterCorrection.builder()
                .correctionKind(ACTUAL_SETTLEMENT_DATE)
                .orderId(order.getId())
                .previousDate(current)
                .correctedDate(request.to()),
            request.reason(),
            request.approval(),
            approver,
            datePayload(current, request.to()));
    log.info(
        "Actual settlement date corrected: orderId={}, from={}, to={}, correctionId={}",
        orderId,
        current,
        request.to(),
        correction.id());
    return correction;
  }

  private TransactionOrder lockedOrder(long orderId) {
    return orderRepository
        .findForUpdateById(orderId)
        .orElseThrow(() -> refused(ORDER_NOT_FOUND, "Order not found: orderId=" + orderId));
  }

  private void requireRecordable(TransactionOrder order, @Nullable String brokerReference) {
    if (!executionRepository.findAllByOrderId(order.getId()).isEmpty()) {
      throw refused(
          ORDER_ALREADY_HAS_AN_EXECUTION,
          "Order already has an execution: orderId=" + order.getId());
    }
    if (order.getOrderStatus() != SENT) {
      throw refused(
          ORDER_NOT_SENT,
          "Only a sent order takes a missing execution: orderId="
              + order.getId()
              + ", status="
              + order.getOrderStatus());
    }
    if (brokerReference != null
        && !executionRepository.findAllByBrokerTransactionId(brokerReference).isEmpty()) {
      throw refused(
          BROKER_REFERENCE_IN_USE,
          "Broker reference already on an execution: brokerReference=" + brokerReference);
    }
  }

  private static void requireStillAsProposed(
      @Nullable LocalDate current, SettlementDateCorrectionRequest request, String target) {
    if (!Objects.equals(current, request.from())) {
      throw refused(
          DATE_CHANGED_SINCE_PROPOSED,
          "Settlement date changed since proposed: "
              + target
              + ", proposedFrom="
              + request.from()
              + ", current="
              + current);
    }
    if (request.to().equals(current)) {
      throw refused(DATE_UNCHANGED, "Corrected date is the current one: " + target);
    }
  }

  private static TransactionExecution executionOf(
      TransactionOrder order, MissingExecutionRequest request, StatedOperator approver) {
    BigDecimal consideration =
        request.quantity().multiply(request.unitPrice()).setScale(CONSIDERATION_SCALE, HALF_UP);
    return TransactionExecution.builder()
        .orderId(order.getId())
        .aggregatedOrderId(order.getOrderUuid())
        .brokerTransactionId(request.brokerReference())
        .executionTimestamp(request.tradeDate().atStartOfDay(TALLINN).toInstant())
        .executedQuantity(request.quantity())
        .unitPrice(request.unitPrice())
        .totalConsideration(consideration)
        .settlementAmount(consideration)
        .scheduledSettlementDate(request.settlementDate())
        .reportedDate(request.tradeDate())
        .navDate(order.getInstrumentType() == ETF ? request.tradeDate() : null)
        .source(SOURCE_REGISTER_CORRECTION)
        .modifiedBy(approver.email())
        .build();
  }

  private static Map<String, Object> executionPayload(TransactionExecution execution) {
    Map<String, Object> payload = new LinkedHashMap<>();
    payload.put("executionId", execution.getId());
    payload.put("executedQuantity", String.valueOf(execution.getExecutedQuantity()));
    payload.put("unitPrice", String.valueOf(execution.getUnitPrice()));
    payload.put("tradeDate", String.valueOf(execution.getReportedDate()));
    payload.put("settlementDate", String.valueOf(execution.getScheduledSettlementDate()));
    if (execution.getBrokerTransactionId() != null) {
      payload.put("brokerTransactionId", execution.getBrokerTransactionId());
    }
    return payload;
  }

  private static Map<String, Object> datePayload(@Nullable LocalDate from, LocalDate to) {
    Map<String, Object> payload = new LinkedHashMap<>();
    payload.put("from", String.valueOf(from));
    payload.put("to", to.toString());
    return payload;
  }

  private static RegisterCorrectionRefusedException refused(
      RegisterCorrectionRefusal refusal, String message) {
    return new RegisterCorrectionRefusedException(refusal, message);
  }
}
