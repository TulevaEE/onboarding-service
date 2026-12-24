package ee.tuleva.onboarding.investment.transaction;

import static ee.tuleva.onboarding.notification.OperationsNotificationService.Channel.INVESTMENT;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.verify;

import ee.tuleva.onboarding.notification.OperationsNotificationService;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class TransactionBatchNotifierTest {

  @Mock private OperationsNotificationService notificationService;

  @InjectMocks private TransactionBatchNotifier notifier;

  @Test
  void onBatchFinalized_namesEveryBatchSentTogetherInOneSlackMessage() {
    var event = new BatchFinalizedEvent(List.of(1L, 2L), 5, "2026-01-15", Map.of());

    notifier.onBatchFinalized(event);

    verify(notificationService)
        .sendMessage(
            "Transaction batches finalized: batchIds=[1, 2], 5 orders, tradeDate=2026-01-15",
            INVESTMENT);
  }

  @Test
  void onBatchFinalized_includesDriveUrlsInMessage() {
    var urls =
        Map.of(
            "sebFundXlsx", "https://drive.google.com/seb-fund",
            "ftEtfXlsx", "https://drive.google.com/ft-etf");
    var event = new BatchFinalizedEvent(List.of(1L, 2L), 5, "2026-01-15", urls);

    notifier.onBatchFinalized(event);

    var messageCaptor = org.mockito.ArgumentCaptor.forClass(String.class);
    verify(notificationService).sendMessage(messageCaptor.capture(), eq(INVESTMENT));

    var message = messageCaptor.getValue();
    assertThat(message).contains("SEB indeksfondid: https://drive.google.com/seb-fund");
    assertThat(message).contains("FT ETF: https://drive.google.com/ft-etf");
  }

  @Test
  void onBatchFinalized_includesUuidWorkbookDriveUrlInMessage() {
    var urls = Map.of("uuidWorkbookXlsx", "https://drive.google.com/uuid-workbook");
    var event = new BatchFinalizedEvent(List.of(1L, 2L), 5, "2026-01-15", urls);

    notifier.onBatchFinalized(event);

    var messageCaptor = org.mockito.ArgumentCaptor.forClass(String.class);
    verify(notificationService).sendMessage(messageCaptor.capture(), eq(INVESTMENT));

    assertThat(messageCaptor.getValue())
        .contains("UUID workbook: https://drive.google.com/uuid-workbook");
  }

  @Test
  void onBatchFinalized_whenNotificationFails_doesNotPropagate() {
    var event = new BatchFinalizedEvent(List.of(1L, 2L), 3, "2026-01-20", Map.of());
    doThrow(new RuntimeException("Slack unavailable"))
        .when(notificationService)
        .sendMessage(any(), eq(INVESTMENT));

    assertThatCode(() -> notifier.onBatchFinalized(event)).doesNotThrowAnyException();
  }

  @Test
  void onBatchFinalized_linksTheTradePageWhenItIsConfigured() {
    var linkingNotifier =
        new TransactionBatchNotifier(notificationService, "https://trade-page.invalid/trades");

    linkingNotifier.onBatchFinalized(
        new BatchFinalizedEvent(List.of(1L, 2L), 5, "2026-01-15", Map.of()));

    verify(notificationService)
        .sendMessage(
            """
            Transaction batches finalized: batchIds=[1, 2], 5 orders, tradeDate=2026-01-15
            Tehingukorraldused: https://trade-page.invalid/trades\
            """,
            INVESTMENT);
  }
}
