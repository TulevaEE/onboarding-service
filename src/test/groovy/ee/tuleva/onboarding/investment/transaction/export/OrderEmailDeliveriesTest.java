package ee.tuleva.onboarding.investment.transaction.export;

import static org.mockito.BDDMockito.then;
import static org.mockito.BDDMockito.willThrow;

import ee.tuleva.onboarding.notification.email.EmailDeliveryFailedEvent;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class OrderEmailDeliveriesTest {

  private static final Instant BOUNCED_AT = Instant.parse("2026-11-02T09:20:00Z");

  @Mock private OrderEmailLedger ledger;
  @InjectMocks private OrderEmailDeliveries deliveries;

  @Test
  void aTradeOrderEmailsBounceIsTimedOnItsRecipient() {
    deliveries.onEmailDeliveryFailed(event(List.of("trade-order", "trade-order-ft-etf")));

    then(ledger).should().recordDelivery("m-1", "hard_bounce", BOUNCED_AT);
  }

  @Test
  void anyOtherEmailsBounceIsLeftAlone() {
    deliveries.onEmailDeliveryFailed(event(List.of("nav-report")));

    then(ledger).shouldHaveNoInteractions();
  }

  @Test
  void failingToRecordTheBounceDoesNotStopTheOtherListeners() {
    willThrow(new IllegalStateException("database is down"))
        .given(ledger)
        .recordDelivery("m-1", "hard_bounce", BOUNCED_AT);

    deliveries.onEmailDeliveryFailed(event(List.of("trade-order")));
  }

  private static EmailDeliveryFailedEvent event(List<String> tags) {
    return new EmailDeliveryFailedEvent(
        "desk@ft.example",
        "Tuleva ETF orders",
        "hard_bounce",
        "mailbox full",
        "m-1",
        BOUNCED_AT,
        tags);
  }
}
