package ee.tuleva.onboarding.investment.transaction;

import static ee.tuleva.onboarding.investment.transaction.export.ExportFile.UUID_WORKBOOK;
import static java.util.Comparator.comparing;
import static org.springframework.http.HttpStatus.CONFLICT;
import static org.springframework.http.HttpStatus.NOT_FOUND;

import ee.tuleva.onboarding.investment.transaction.Actor.StatementOperator;
import ee.tuleva.onboarding.investment.transaction.export.DayFilesFingerprint;
import ee.tuleva.onboarding.investment.transaction.export.ExportFile;
import ee.tuleva.onboarding.investment.transaction.export.OrderDay;
import ee.tuleva.onboarding.investment.transaction.export.OrderEmail;
import java.time.Clock;
import java.time.Instant;
import java.util.Base64;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;
import org.springframework.web.server.ResponseStatusException;

@RequiredArgsConstructor
@NullMarked
class SentEmailBatches {

  private final TransactionBatchRepository batchRepository;
  private final TransactionOrderRepository orderRepository;
  private final TransactionAuditEventRepository auditEventRepository;
  private final Clock clock;

  OrderDay confirmedDay(SentEmail sent, OrderSender sender) {
    List<TransactionBatch> batches = batchesOf(sent);
    batches.stream()
        .filter(batch -> batch.getStatus() != BatchStatus.SENT)
        .findFirst()
        .ifPresent(
            batch -> {
              throw new ResponseStatusException(
                  CONFLICT,
                  "A batch of the send is no longer sent: batchId="
                      + batch.getId()
                      + ", status="
                      + batch.getStatus());
            });
    OrderDay day = dayOf(sent, batches, sender);
    day.orders().stream()
        .filter(sent.email()::carries)
        .filter(order -> order.getOrderStatus() != OrderStatus.SENT)
        .findFirst()
        .ifPresent(
            order -> {
              throw new ResponseStatusException(
                  CONFLICT,
                  "An order of the email moved on since it was sent: orderId="
                      + order.getId()
                      + ", status="
                      + order.getOrderStatus());
            });
    requireTheConfirmedFiles(sent, day.brokerFiles());
    return day;
  }

  OrderDay dayOf(SentEmail sent, OrderSender sender) {
    return dayOf(sent, batchesOf(sent), sender);
  }

  OrderEmailFile uuidFileOf(SentEmail sent) {
    if (sent.email() != OrderEmail.UUID) {
      throw new ResponseStatusException(
          CONFLICT,
          "Only the UUID file is downloaded from here: orderEmailId="
              + sent.id()
              + ", email="
              + sent.email());
    }
    byte[] content = filesOf(batchesOf(sent).getFirst()).get(UUID_WORKBOOK);
    if (content == null) {
      throw new ResponseStatusException(
          NOT_FOUND, "The send has no UUID file: orderEmailId=" + sent.id());
    }
    return new OrderEmailFile(
        UUID_WORKBOOK.fileName(sent.send().stamp()), UUID_WORKBOOK.mimeType(), content);
  }

  void recordOnEach(
      SentEmail sent, String eventType, Actor actor, @Nullable Object... namesAndValues) {
    Map<String, Object> payload = payload(sent, actor, namesAndValues);
    Instant now = clock.instant();
    batchesOf(sent)
        .forEach(
            batch ->
                auditEventRepository.save(
                    TransactionAuditEvent.builder()
                        .batch(batch)
                        .eventType(eventType)
                        .actor(actor.recordedAs())
                        .createdAt(now)
                        .payload(payload)
                        .build()));
  }

  private static void requireTheConfirmedFiles(SentEmail sent, Map<ExportFile, byte[]> files) {
    String confirmed = sent.send().confirmedFingerprint();
    if (confirmed == null) {
      throw new ResponseStatusException(
          CONFLICT,
          "The send has no confirmed fingerprint to check its files against, nothing sent:"
              + " orderSendId="
              + sent.orderSendId());
    }
    DayFilesFingerprint stored = DayFilesFingerprint.of(files);
    if (!stored.value().equals(confirmed)) {
      throw new ResponseStatusException(
          CONFLICT,
          "The stored files differ from the confirmed ones, nothing sent: orderSendId="
              + sent.orderSendId()
              + ", confirmedFingerprint="
              + confirmed
              + ", storedFingerprint="
              + stored.value());
    }
  }

  private OrderDay dayOf(SentEmail sent, List<TransactionBatch> batches, OrderSender sender) {
    OrderSend send = sent.send();
    return new OrderDay(
        send.batchIds(),
        send.tradeDate(),
        sent.dayPackage(),
        sender,
        send.batchIds().stream()
            .flatMap(batchId -> orderRepository.findByBatchId(batchId).stream())
            .toList(),
        filesOf(batches.getFirst()));
  }

  private List<TransactionBatch> batchesOf(SentEmail sent) {
    return batchRepository.findAllById(sent.send().batchIds()).stream()
        .sorted(comparing(TransactionBatch::getId))
        .toList();
  }

  private static Map<ExportFile, byte[]> filesOf(TransactionBatch batch) {
    Map<ExportFile, byte[]> files = new EnumMap<>(ExportFile.class);
    ExportFile.brokerFiles()
        .forEach(
            file -> {
              if (batch.getMetadata().get(file.metadataKey()) instanceof String encoded) {
                files.put(file, Base64.getDecoder().decode(encoded));
              }
            });
    return files;
  }

  private static Map<String, Object> payload(
      SentEmail sent, Actor actor, @Nullable Object... namesAndValues) {
    Map<String, Object> payload = new HashMap<>();
    payload.put("orderSendId", sent.orderSendId());
    payload.put("orderEmailId", sent.id());
    payload.put("email", sent.email().name());
    if (actor instanceof StatementOperator operator) {
      payload.put("operatorStatementId", operator.jti());
    }
    for (int i = 0; i < namesAndValues.length; i += 2) {
      Object value = namesAndValues[i + 1];
      if (value != null) {
        payload.put(
            String.valueOf(namesAndValues[i]),
            value instanceof Enum<?> named ? named.name() : value);
      }
    }
    return payload;
  }
}
