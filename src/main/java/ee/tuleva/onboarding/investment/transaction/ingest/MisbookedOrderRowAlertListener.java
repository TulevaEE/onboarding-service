package ee.tuleva.onboarding.investment.transaction.ingest;

import static ee.tuleva.onboarding.investment.transaction.ingest.ReconciliationAuditRecorder.REASON_FUND_MISMATCH;
import static ee.tuleva.onboarding.notification.OperationsNotificationService.Channel.INVESTMENT;
import static org.springframework.transaction.event.TransactionPhase.AFTER_COMMIT;

import ee.tuleva.onboarding.investment.transaction.TransactionOrder;
import ee.tuleva.onboarding.notification.OperationsNotificationService;
import java.math.BigDecimal;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionalEventListener;

@Slf4j
@Component
@RequiredArgsConstructor
class MisbookedOrderRowAlertListener {

  private final OperationsNotificationService notificationService;
  private final ReconciliationAuditRecorder auditRecorder;

  @TransactionalEventListener(phase = AFTER_COMMIT, fallbackExecution = true)
  public void onMisbookedOrderRow(MisbookedOrderRowEvent event) {
    if (auditRecorder.misbookingAlerted(event.order())) {
      return;
    }
    if (posted(event)) {
      markAlerted(event);
    }
  }

  private boolean posted(MisbookedOrderRowEvent event) {
    try {
      notificationService.sendMessage(message(event), INVESTMENT);
      log.info(
          "Sent misbooked SEB row alert: orderId={}, reason={}, reportDate={}",
          event.order().getId(),
          event.reason(),
          event.reportDate());
      return true;
    } catch (RuntimeException e) {
      log.error(
          "Failed to send misbooked SEB row alert, the next reconcile raises it again:"
              + " orderId={}, reason={}, reportDate={}",
          event.order().getId(),
          event.reason(),
          event.reportDate(),
          e);
      return false;
    }
  }

  private void markAlerted(MisbookedOrderRowEvent event) {
    try {
      auditRecorder.recordMisbookingAlerted(event);
    } catch (RuntimeException e) {
      log.error(
          "Misbooked SEB row alert sent but not recorded, it may repeat: orderId={},"
              + " reportDate={}",
          event.order().getId(),
          event.reportDate(),
          e);
    }
  }

  static String message(MisbookedOrderRowEvent event) {
    TransactionOrder order = event.order();
    SebPendingTransactionRow row = event.row();
    return """
        🔴 SEB lists our order %s (%s %s %s %s) as %s %s %s%s – pending report %s, Our ref %s
        Cause: SEB booked our order on %s.
        Action: ask SEB to correct the report; SEB's row is not recorded as the order's \
        execution."""
        .formatted(
            order.getId(),
            order.getFund().getCode(),
            order.getTransactionType(),
            order.getInstrumentIsin(),
            orderedAs(order),
            shown(row.side()),
            shown(row.isin()),
            shown(row.quantity()),
            clientNameClause(event),
            event.reportDate(),
            row.ourRef() == null ? "not given yet" : row.ourRef(),
            REASON_FUND_MISMATCH.equals(event.reason())
                ? "another fund's account"
                : "another instrument or side");
  }

  private static String orderedAs(TransactionOrder order) {
    BigDecimal quantity = order.getOrderQuantity();
    if (quantity != null) {
      return quantity.stripTrailingZeros().toPlainString();
    }
    BigDecimal amount = order.getOrderAmount();
    return amount == null ? "(no quantity or amount)" : "for " + amount.toPlainString() + " EUR";
  }

  private static String shown(@Nullable Object value) {
    if (value instanceof BigDecimal number) {
      return number.stripTrailingZeros().toPlainString();
    }
    return value == null ? "(missing)" : value.toString();
  }

  private static String clientNameClause(MisbookedOrderRowEvent event) {
    return REASON_FUND_MISMATCH.equals(event.reason())
        ? " for " + shown(event.row().clientName())
        : "";
  }
}
