package ee.tuleva.onboarding.investment.transaction.ingest;

import static org.springframework.transaction.annotation.Propagation.REQUIRES_NEW;

import ee.tuleva.onboarding.investment.transaction.PreviousSettlement;
import ee.tuleva.onboarding.investment.transaction.TransactionAuditEvent;
import ee.tuleva.onboarding.investment.transaction.TransactionAuditEventRepository;
import ee.tuleva.onboarding.investment.transaction.TransactionExecution;
import ee.tuleva.onboarding.investment.transaction.TransactionOrder;
import ee.tuleva.onboarding.investment.transaction.TransactionSettlement;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

@Component
@RequiredArgsConstructor
class ReconciliationAuditRecorder {

  static final String EXECUTION_MATCHED = "EXECUTION_MATCHED";
  static final String UNMATCHED_SEB_TRANSACTION = "UNMATCHED_SEB_TRANSACTION";
  static final String QUANTITY_AMOUNT_MISMATCH = "QUANTITY_AMOUNT_MISMATCH";
  static final String SETTLEMENT_DETECTED = "SETTLEMENT_DETECTED";
  static final String SETTLEMENT_REAPPEARED = "SETTLEMENT_REAPPEARED";
  static final String SETTLEMENT_REDATED = "SETTLEMENT_REDATED";
  static final String SETTLEMENT_FROM_BANK = "SETTLEMENT_FROM_BANK";
  static final String EXECUTION_UNITS_FROM_BANK = "EXECUTION_UNITS_FROM_BANK";
  static final String INCONSISTENT_MATCHED_ROW = "INCONSISTENT_MATCHED_ROW";
  static final String SEB_PENDING_REPORT_RECONCILED = "SEB_PENDING_REPORT_RECONCILED";
  static final String MISBOOKED_ORDER_ALERTED = "MISBOOKED_ORDER_ALERTED";

  static final String REASON_MISSING_OUR_REF = "MISSING_OUR_REF";
  static final String REASON_MISSING_ISIN = "MISSING_ISIN";
  static final String REASON_MISSING_SIDE = "MISSING_SIDE";
  static final String REASON_ISIN_SIDE_MISMATCH = "ISIN_SIDE_MISMATCH";
  static final String REASON_FUND_MISMATCH = "FUND_MISMATCH";
  static final String REASON_SEB_REPORTED_PRECISION = "SEB_REPORTED_PRECISION";

  private static final String SYSTEM_ACTOR = "system";

  private final TransactionAuditEventRepository auditEventRepository;
  private final Clock clock;

  void recordExecutionMatched(
      TransactionOrder order,
      SebPendingTransactionRow row,
      LocalDate reportDate,
      @Nullable BigDecimal sebReportedQuantity) {
    save(EXECUTION_MATCHED, order, rowPayload(row, reportDate, sebReportedQuantity));
  }

  void recordExecutionChange(
      ExecutionChange change,
      TransactionOrder order,
      SebPendingTransactionRow row,
      LocalDate reportDate,
      Map<String, Object> before,
      Map<String, Object> after,
      @Nullable BigDecimal sebReportedQuantity) {
    Map<String, Object> payload = rowPayload(row, reportDate, sebReportedQuantity);
    payload.put("before", before);
    payload.put("after", after);
    save(change.name(), order, payload);
  }

  void recordUnmatched(SebPendingTransactionRow row, LocalDate reportDate) {
    String dedupKey = unmatchedDedupKey(row, reportDate);
    if (alreadyRecordedForDedupKey(UNMATCHED_SEB_TRANSACTION, dedupKey)) {
      return;
    }
    save(UNMATCHED_SEB_TRANSACTION, null, rowPayload(row, reportDate), dedupKey);
  }

  void recordInconsistentMatchedRow(
      TransactionOrder order,
      SebPendingTransactionRow row,
      MatchedRowInconsistency inconsistency,
      LocalDate reportDate) {
    String dedupKey = inconsistentMatchedRowDedupKey(order, reportDate, inconsistency.reason());
    if (alreadyRecordedForDedupKey(INCONSISTENT_MATCHED_ROW, dedupKey)) {
      return;
    }
    Map<String, Object> payload = rowPayload(row, reportDate);
    payload.put("reason", inconsistency.reason());
    payload.put("evidence", inconsistency.evidence().name());
    save(INCONSISTENT_MATCHED_ROW, order, payload, dedupKey);
  }

  boolean misbookingAlerted(TransactionOrder order) {
    return alreadyRecordedForDedupKey(MISBOOKED_ORDER_ALERTED, misbookingDedupKey(order));
  }

  @Transactional(propagation = REQUIRES_NEW)
  void recordMisbookingAlerted(MisbookedOrderRowEvent alert) {
    save(
        MISBOOKED_ORDER_ALERTED,
        alert.order(),
        Map.of("reason", alert.reason(), "reportDate", alert.reportDate().toString()),
        misbookingDedupKey(alert.order()));
  }

  void recordQuantityAmountMismatch(QuantityAmountMismatchEvent mismatch) {
    TransactionOrder order = mismatch.order();
    LocalDate reportDate =
        Objects.requireNonNull(
            mismatch.reportDate(), "Missing reportDate: orderId=" + order.getId());
    if (alreadyRecordedForReportDate(order.getId(), QUANTITY_AMOUNT_MISMATCH, reportDate)) {
      return;
    }
    Map<String, Object> payload = rowPayload(mismatch.row(), reportDate);
    payload.put("kind", mismatch.kind().name());
    putIfNotNull(payload, "expected", mismatch.expected());
    putIfNotNull(payload, "actual", mismatch.actual());
    putIfNotNull(payload, "delta", mismatch.delta());
    putIfNotNull(payload, "tolerance", mismatch.tolerance());
    putIfNotNull(payload, "nearMissMultiplier", mismatch.nearMissMultiplier());
    save(QUANTITY_AMOUNT_MISMATCH, order, payload);
  }

  void recordSettlementDetected(TransactionOrder order, LocalDate reportDate) {
    save(SETTLEMENT_DETECTED, order, orderPayload(order, reportDate));
  }

  void recordSettlementRedated(
      TransactionOrder order,
      LocalDate reportDate,
      Map<String, Object> before,
      TransactionSettlement after) {
    Map<String, Object> payload = orderPayload(order, reportDate);
    payload.put("before", before);
    payload.put("after", settlementSnapshot(after));
    save(SETTLEMENT_REDATED, order, payload);
  }

  static Map<String, Object> settlementSnapshot(TransactionSettlement settlement) {
    Map<String, Object> snapshot = new LinkedHashMap<>();
    snapshot.put("reportDate", settlement.getReportDate().toString());
    snapshot.put("settledAt", settlement.getSettledAt().toString());
    return snapshot;
  }

  void recordSettlementFromBank(TransactionOrder order, LocalDate bookingDate) {
    save(SETTLEMENT_FROM_BANK, order, orderPayload(order, bookingDate));
  }

  void recordSettlementRedatedByBank(
      TransactionOrder order, LocalDate bookingDate, PreviousSettlement previous) {
    Map<String, Object> payload = orderPayload(order, bookingDate);
    payload.put("previousReportDate", previous.reportDate().toString());
    payload.put("previousSource", previous.source().name());
    save(SETTLEMENT_FROM_BANK, order, payload);
  }

  void recordUnitsFromBank(
      TransactionOrder order,
      TransactionExecution execution,
      LocalDate bookingDate,
      BigDecimal sebUnits,
      BigDecimal bankUnits) {
    Map<String, Object> payload = orderPayload(order, bookingDate);
    putIfNotNull(payload, "brokerReference", execution.getBrokerTransactionId());
    payload.put("sebUnits", sebUnits.stripTrailingZeros().toPlainString());
    payload.put("bankUnits", bankUnits.stripTrailingZeros().toPlainString());
    save(EXECUTION_UNITS_FROM_BANK, order, payload);
  }

  void recordSettlementReappeared(
      TransactionOrder order,
      TransactionSettlement settlement,
      SebPendingTransactionRow row,
      LocalDate reportDate) {
    if (alreadyRecordedForReportDate(order.getId(), SETTLEMENT_REAPPEARED, reportDate)) {
      return;
    }
    Map<String, Object> payload = rowPayload(row, reportDate);
    payload.put("settlementReportDate", settlement.getReportDate().toString());
    save(SETTLEMENT_REAPPEARED, order, payload);
  }

  void recordReportReconciled(LocalDate reportDate, LocalDate asOfDate) {
    String dedupKey = asOfDate.toString();
    if (alreadyRecordedForDedupKey(SEB_PENDING_REPORT_RECONCILED, dedupKey)) {
      return;
    }
    Map<String, Object> payload = new LinkedHashMap<>();
    payload.put("reportDate", reportDate.toString());
    payload.put("asOfDate", dedupKey);
    save(SEB_PENDING_REPORT_RECONCILED, null, payload, dedupKey);
  }

  Optional<LocalDate> firstReportReconciledAsOfOrAfter(LocalDate asOfDate) {
    return auditEventRepository
        .findFirstByEventTypeAndDedupKeyGreaterThanEqualOrderByDedupKeyAsc(
            SEB_PENDING_REPORT_RECONCILED, asOfDate.toString())
        .map(TransactionAuditEvent::getDedupKey)
        .map(LocalDate::parse);
  }

  private boolean alreadyRecordedForReportDate(
      Long orderId, String eventType, LocalDate reportDate) {
    return auditEventRepository.findByOrderIdAndEventType(orderId, eventType).stream()
        .anyMatch(event -> reportDate.toString().equals(event.getPayload().get("reportDate")));
  }

  private boolean alreadyRecordedForDedupKey(String eventType, String dedupKey) {
    return !auditEventRepository.findByEventTypeAndDedupKey(eventType, dedupKey).isEmpty();
  }

  private void save(
      String eventType, @Nullable TransactionOrder order, Map<String, Object> payload) {
    save(eventType, order, payload, null);
  }

  private void save(
      String eventType,
      @Nullable TransactionOrder order,
      Map<String, Object> payload,
      @Nullable String dedupKey) {
    auditEventRepository.save(
        TransactionAuditEvent.builder()
            .orderId(order == null ? null : order.getId())
            .batch(order == null ? null : order.getBatch())
            .eventType(eventType)
            .actor(SYSTEM_ACTOR)
            .dedupKey(dedupKey)
            .payload(payload)
            .createdAt(clock.instant())
            .build());
  }

  private static String unmatchedDedupKey(SebPendingTransactionRow row, LocalDate reportDate) {
    return String.join(
        "|",
        reportDate.toString(),
        Objects.toString(row.ourRef(), ""),
        Objects.toString(row.clientRef(), ""),
        Objects.toString(row.isin(), ""));
  }

  private static String misbookingDedupKey(TransactionOrder order) {
    return String.valueOf(order.getId());
  }

  private static String inconsistentMatchedRowDedupKey(
      TransactionOrder order, LocalDate reportDate, String reason) {
    return String.join("|", reportDate.toString(), Objects.toString(order.getId(), ""), reason);
  }

  private static Map<String, Object> rowPayload(
      SebPendingTransactionRow row, LocalDate reportDate) {
    Map<String, Object> payload = new LinkedHashMap<>();
    payload.put("reportDate", reportDate.toString());
    putIfNotNull(payload, "clientRef", row.clientRef() == null ? null : row.clientRef().toString());
    putIfNotNull(payload, "ourRef", row.ourRef());
    putIfNotNull(payload, "isin", row.isin());
    putIfNotNull(payload, "quantity", row.quantity());
    putIfNotNull(payload, "price", row.price());
    putIfNotNull(payload, "settlementAmount", row.settlementAmount());
    putIfNotNull(payload, "brokerFee", row.brokerFee());
    putIfNotNull(payload, "total", row.total());
    putIfNotNull(payload, "side", row.side() == null ? null : row.side().name());
    putIfNotNull(payload, "tradeDate", row.tradeDate() == null ? null : row.tradeDate().toString());
    putIfNotNull(
        payload,
        "settlementDate",
        row.settlementDate() == null ? null : row.settlementDate().toString());
    putIfNotNull(payload, "clientName", row.clientName());
    putIfNotNull(payload, "account", row.account());
    putIfNotNull(payload, "instrumentName", row.instrumentName());
    return payload;
  }

  private static Map<String, Object> rowPayload(
      SebPendingTransactionRow row,
      LocalDate reportDate,
      @Nullable BigDecimal sebReportedQuantity) {
    Map<String, Object> payload = rowPayload(row, reportDate);
    if (sebReportedQuantity != null) {
      payload.put("sebReportedQuantity", sebReportedQuantity);
      payload.put("quantitySubstitutionReason", REASON_SEB_REPORTED_PRECISION);
    }
    return payload;
  }

  private static Map<String, Object> orderPayload(TransactionOrder order, LocalDate reportDate) {
    Map<String, Object> payload = new LinkedHashMap<>();
    payload.put("reportDate", reportDate.toString());
    payload.put("orderUuid", order.getOrderUuid().toString());
    payload.put("isin", order.getInstrumentIsin());
    payload.put("fund", order.getFund().name());
    return payload;
  }

  private static void putIfNotNull(
      Map<String, Object> payload, String key, @Nullable Object value) {
    if (value != null) {
      payload.put(key, value);
    }
  }
}
