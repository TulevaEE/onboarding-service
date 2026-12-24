package ee.tuleva.onboarding.investment.transaction.export;

import ee.tuleva.onboarding.notification.email.EmailDeliveryFailedEvent;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

@Slf4j
@Component
@RequiredArgsConstructor
class OrderEmailDeliveries {

  private final OrderEmailLedger ledger;

  @EventListener
  void onEmailDeliveryFailed(EmailDeliveryFailedEvent event) {
    if (!event.isTradeOrder()) {
      return;
    }
    try {
      ledger.recordDelivery(event.mandrillMessageId(), event.eventType(), event.timestamp());
    } catch (RuntimeException e) {
      log.error(
          "Order email delivery event not recorded on its recipient: mandrillMessageId={},"
              + " event={}",
          event.mandrillMessageId(),
          event.eventType(),
          e);
    }
  }
}
