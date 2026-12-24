package ee.tuleva.onboarding.investment.transaction.ingest;

import static ee.tuleva.onboarding.investment.JobRunSchedule.TIMEZONE;
import static ee.tuleva.onboarding.investment.transaction.InstrumentType.ETF;

import ee.tuleva.onboarding.investment.transaction.InstrumentType;
import ee.tuleva.onboarding.investment.transaction.TransactionExecution;
import ee.tuleva.onboarding.investment.transaction.TransactionOrder;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.LinkedHashMap;
import java.util.Map;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

@Component
class TransactionExecutionMapper {

  static final String SOURCE_SEB_OOTEL = "SEB_OOTEL";
  static final String MODIFIED_BY_SEB_RECONCILIATION = "system:seb-reconciliation";
  private static final ZoneId TALLINN = ZoneId.of(TIMEZONE);

  TransactionExecution toExecution(
      SebPendingTransactionRow row, TransactionOrder order, LocalDate reportedDate) {
    TransactionExecution execution = applyTo(new TransactionExecution(), row, order);
    execution.setReportedDate(reportedDate);
    return execution;
  }

  TransactionExecution replaceWith(
      TransactionExecution execution,
      SebPendingTransactionRow row,
      TransactionOrder order,
      LocalDate reportedDate) {
    execution.setScheduledSettlementDate(null);
    execution.setNavDate(null);
    applyTo(execution, row, order);
    execution.setReportedDate(reportedDate);
    return execution;
  }

  TransactionExecution applyTo(
      TransactionExecution execution, SebPendingTransactionRow row, TransactionOrder order) {
    execution.setOrderId(order.getId());
    execution.setAggregatedOrderId(order.getOrderUuid());
    execution.setBrokerTransactionId(row.ourRef());
    execution.setExecutionTimestamp(row.tradeDate());
    priceAnEtfFillOnItsTradeDate(execution, row, order);
    execution.setExecutedQuantity(row.quantity());
    execution.setUnitPrice(row.price());
    execution.setTotalConsideration(row.total());
    execution.setSettlementAmount(row.settlementAmount());
    execution.setCommissionAmount(row.brokerFee());
    keepEarliestSettlementDateSebReported(execution, row);
    execution.setSource(SOURCE_SEB_OOTEL);
    execution.setModifiedBy(MODIFIED_BY_SEB_RECONCILIATION);
    return execution;
  }

  private static void priceAnEtfFillOnItsTradeDate(
      TransactionExecution execution, SebPendingTransactionRow row, TransactionOrder order) {
    LocalDate tradeDate = navDateOfAnEtfFill(order.getInstrumentType(), row.tradeDate());
    if (tradeDate != null) {
      execution.setNavDate(tradeDate);
    }
  }

  static @Nullable LocalDate navDateOfAnEtfFill(
      InstrumentType instrumentType, @Nullable Instant tradedAt) {
    if (instrumentType != ETF || tradedAt == null) {
      return null;
    }
    return LocalDate.ofInstant(tradedAt, TALLINN);
  }

  private static void keepEarliestSettlementDateSebReported(
      TransactionExecution execution, SebPendingTransactionRow row) {
    execution.setScheduledSettlementDate(
        earlier(execution.getScheduledSettlementDate(), row.settlementDate()));
  }

  private static @Nullable LocalDate earlier(
      @Nullable LocalDate stored, @Nullable LocalDate reported) {
    if (stored == null) {
      return reported;
    }
    if (reported == null) {
      return stored;
    }
    return reported.isBefore(stored) ? reported : stored;
  }

  Map<String, Object> mutableFieldsForDeltaAudit(TransactionExecution execution) {
    Map<String, Object> snapshot = new LinkedHashMap<>();
    snapshot.put("brokerTransactionId", asString(execution.getBrokerTransactionId()));
    snapshot.put("executionTimestamp", asString(execution.getExecutionTimestamp()));
    snapshot.put("executedQuantity", asString(execution.getExecutedQuantity()));
    snapshot.put("unitPrice", asString(execution.getUnitPrice()));
    snapshot.put("totalConsideration", asString(execution.getTotalConsideration()));
    snapshot.put("settlementAmount", asString(execution.getSettlementAmount()));
    snapshot.put("commissionAmount", asString(execution.getCommissionAmount()));
    snapshot.put("scheduledSettlementDate", asString(execution.getScheduledSettlementDate()));
    snapshot.put("reportedDate", asString(execution.getReportedDate()));
    snapshot.put("source", execution.getSource());
    return snapshot;
  }

  private static @Nullable String asString(@Nullable Object value) {
    return value == null ? null : value.toString();
  }
}
