package ee.tuleva.onboarding.investment.transaction;

import static ee.tuleva.onboarding.notification.OperationsNotificationService.Channel.INVESTMENT;
import static java.util.stream.Collectors.joining;

import ee.tuleva.onboarding.investment.transaction.export.ExportFile;
import ee.tuleva.onboarding.notification.OperationsNotificationService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.Nullable;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

@Slf4j
@Component
@RequiredArgsConstructor
class TransactionBatchNotifier {

  private final OperationsNotificationService notificationService;

  @Value(TradePageLink.URL_PROPERTY)
  private final @Nullable String tradePageUrl;

  @EventListener
  void onBatchFinalized(BatchFinalizedEvent event) {
    try {
      String header =
          "Transaction batches finalized: batchIds=%s, %d orders, tradeDate=%s"
              .formatted(event.batchIds(), event.orderCount(), event.tradeDate());

      String driveLinks =
          event.driveFileUrls() == null || event.driveFileUrls().isEmpty()
              ? ""
              : "\n"
                  + ExportFile.brokerFiles().stream()
                      .filter(file -> event.driveFileUrls().containsKey(file.metadataKey()))
                      .map(
                          file ->
                              "%s: %s"
                                  .formatted(
                                      file.driveLabel(),
                                      event.driveFileUrls().get(file.metadataKey())))
                      .collect(joining("\n", "\n", ""));

      notificationService.sendMessage(
          TradePageLink.below(header + driveLinks, tradePageUrl), INVESTMENT);
    } catch (Exception e) {
      log.error("Failed to send batch finalization notification: batchIds={}", event.batchIds(), e);
    }
  }
}
