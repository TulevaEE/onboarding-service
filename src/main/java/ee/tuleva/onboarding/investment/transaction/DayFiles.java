package ee.tuleva.onboarding.investment.transaction;

import ee.tuleva.onboarding.investment.transaction.export.ExportFile;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;

record DayFiles(List<SendingBatch> batches, Map<ExportFile, byte[]> brokerFiles) {

  DayFiles {
    batches = List.copyOf(batches);
  }

  List<TransactionOrder> orders() {
    return batches.stream().map(SendingBatch::orders).flatMap(List::stream).toList();
  }

  record SendingBatch(TransactionBatch batch, List<SendingOrder> sendingOrders) {

    SendingBatch {
      sendingOrders = List.copyOf(sendingOrders);
    }

    List<TransactionOrder> orders() {
      return sendingOrders.stream().map(SendingOrder::order).toList();
    }

    List<TransactionOrder> ordersAsSentAt(Instant sentAt) {
      return sendingOrders.stream().map(sending -> sending.orderAsSentAt(sentAt)).toList();
    }

    List<TransactionOrder> markOrdersSentAt(Instant sentAt) {
      sendingOrders.forEach(sending -> sending.markSentAt(sentAt));
      return orders();
    }
  }

  record SendingOrder(TransactionOrder order, LocalDate expectedSettlementDate) {

    TransactionOrder orderAsSentAt(Instant sentAt) {
      return order.copySentAt(sentAt, expectedSettlementDate);
    }

    void markSentAt(Instant sentAt) {
      order.markSent(sentAt, expectedSettlementDate);
    }
  }
}
