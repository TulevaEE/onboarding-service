package ee.tuleva.onboarding.investment.transaction;

import static ee.tuleva.onboarding.investment.transaction.export.ExportFile.UUID_WORKBOOK;
import static java.util.Comparator.comparing;
import static org.springframework.http.HttpStatus.CONFLICT;
import static org.springframework.http.HttpStatus.FORBIDDEN;
import static org.springframework.http.HttpStatus.NOT_FOUND;

import ee.tuleva.onboarding.investment.transaction.Actor.StatementOperator;
import ee.tuleva.onboarding.investment.transaction.Actor.TokenOperator;
import ee.tuleva.onboarding.investment.transaction.export.CustodianOrderEmailSender;
import ee.tuleva.onboarding.investment.transaction.export.DayFilesFingerprint;
import ee.tuleva.onboarding.investment.transaction.export.DayPackage;
import ee.tuleva.onboarding.investment.transaction.export.ExportFile;
import ee.tuleva.onboarding.investment.transaction.export.OrderDay;
import ee.tuleva.onboarding.investment.transaction.export.OrderEmail;
import ee.tuleva.onboarding.investment.transaction.export.OrderEmailLedger;
import ee.tuleva.onboarding.investment.transaction.export.OrderEmailState;
import ee.tuleva.onboarding.notification.email.EmailSendResult;
import java.time.Clock;
import java.time.Instant;
import java.util.Base64;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;
import org.springframework.dao.ConcurrencyFailureException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;

@Slf4j
@Service
@RequiredArgsConstructor
@NullMarked
class SentOrderEmails {

  static final String SENT_AGAIN = "ORDER_EMAIL_SENT_AGAIN";
  static final String MARKED_SENT_BY_HAND = "ORDER_EMAIL_MARKED_SENT_BY_HAND";
  static final String FILES_SENT_TO_SENDER = "ORDER_EMAIL_FILES_SENT_TO_SENDER";
  static final String UUID_FILE_DOWNLOADED = "ORDER_EMAIL_UUID_FILE_DOWNLOADED";

  private final OrderEmailLedger ledger;
  private final OrderSends orderSends;
  private final TransactionBatchRepository batchRepository;
  private final TransactionOrderRepository orderRepository;
  private final TransactionAuditEventRepository auditEventRepository;
  private final BatchConfirmations batchConfirmations;
  private final CustodianOrderEmailSender emailSender;
  private final PlatformTransactionManager transactionManager;
  private final Clock clock;

  private static final class SentEmail {

    private final OrderEmailState state;
    private final RecordedSend recorded;
    private final OrderSend send;
    private final OrderEmail email;

    private SentEmail(OrderEmailState state, RecordedSend recorded) {
      this.state = state;
      this.recorded = recorded;
      this.send = recorded.send();
      this.email = state.email();
    }
  }

  OrderEmailResponse sendAgain(long emailId, @Nullable DeskConfirmation desk, Actor actor) {
    SentEmail sent = load(emailId);
    OrderSender sender = allowedToAct(sent, actor);
    emailSender.requireSending();
    AfterSendChecks.requireOpenToSendAgain(sent.state, desk, clock.instant());
    OrderDay day = confirmedDay(sent, sender);
    int attempt = sent.state.attempt() + 1;
    inOneTransaction(
        () -> {
          claim(sent.state, sender);
          recordForEachBatch(
              sent, SENT_AGAIN, actor, payload(sent, actor, "attempt", attempt, "desk", desk));
        });
    log.info(
        "Order email sent again: orderEmailId={}, email={}, attempt={}, actor={}",
        emailId,
        sent.email,
        attempt,
        actor.loggedAs());
    emailSender.sendAgain(day, sent.email, emailId, attempt);
    return OrderEmailResponse.from(ledger.find(emailId).orElseThrow());
  }

  OrderEmailResponse markSentByHand(long emailId, String note, Actor actor) {
    SentEmail sent = load(emailId);
    OrderSender marker = allowedToAct(sent, actor);
    Instant now = clock.instant();
    AfterSendChecks.requireOpenToMarkSent(sent.state, now);
    inOneTransaction(
        () -> {
          if (!ledger.markSentByHand(emailId, sent.state.version(), marker.email(), note)) {
            throw changedMeanwhile(sent.state);
          }
          recordForEachBatch(sent, MARKED_SENT_BY_HAND, actor, payload(sent, actor, "note", note));
        });
    log.info(
        "Order email marked sent by hand: orderEmailId={}, email={}, actor={}",
        emailId,
        sent.email,
        actor.loggedAs());
    announceSentByHand(sent, marker, now, note);
    return OrderEmailResponse.from(ledger.find(emailId).orElseThrow());
  }

  FilesToSenderResponse sendFilesToTheSender(
      long emailId, @Nullable DeskConfirmation desk, Actor actor) {
    SentEmail sent = load(emailId);
    OrderSender sender = allowedToAct(sent, actor);
    emailSender.requireSending();
    AfterSendChecks.requireOpenToSendAgain(sent.state, desk, clock.instant());
    OrderDay day = confirmedDay(sent, sender);
    EmailSendResult result = emailSender.sendFilesToTheSender(day, sent.email);
    inOneTransaction(
        () ->
            recordForEachBatch(
                sent,
                FILES_SENT_TO_SENDER,
                actor,
                payload(
                    sent,
                    actor,
                    "sentTo",
                    sender.email(),
                    "outcome",
                    result.outcome().name(),
                    "desk",
                    desk)));
    log.info(
        "Order email files sent to the sender: orderEmailId={}, email={}, outcome={}, actor={}",
        emailId,
        sent.email,
        result.outcome(),
        actor.loggedAs());
    return new FilesToSenderResponse(
        emailId, sender.email(), result.outcome().name(), result.problem());
  }

  OrderEmailFile uuidFile(long emailId, Actor actor) {
    SentEmail sent = load(emailId);
    if (sent.email != OrderEmail.UUID) {
      throw new ResponseStatusException(
          CONFLICT,
          "Only the UUID file is downloaded from here: orderEmailId="
              + emailId
              + ", email="
              + sent.email);
    }
    byte[] content = filesOf(batchesOf(sent).getFirst()).get(UUID_WORKBOOK);
    if (content == null) {
      throw new ResponseStatusException(
          NOT_FOUND, "The send has no UUID file: orderEmailId=" + emailId);
    }
    inOneTransaction(
        () -> recordForEachBatch(sent, UUID_FILE_DOWNLOADED, actor, payload(sent, actor)));
    return new OrderEmailFile(
        UUID_WORKBOOK.fileName(sent.send.stamp()), UUID_WORKBOOK.mimeType(), content);
  }

  private SentEmail load(long emailId) {
    OrderEmailState state =
        ledger
            .find(emailId)
            .orElseThrow(
                () ->
                    new ResponseStatusException(
                        NOT_FOUND, "Order email not found: orderEmailId=" + emailId));
    RecordedSend recorded =
        orderSends
            .find(state.orderSendId())
            .orElseThrow(
                () ->
                    new IllegalStateException(
                        "Order email without its send: orderEmailId=" + emailId));
    return new SentEmail(state, recorded);
  }

  private OrderSender allowedToAct(SentEmail sent, Actor actor) {
    OrderSender sender =
        switch (actor) {
          case StatementOperator operator -> operator.sender();
          case TokenOperator operator ->
              batchConfirmations.requireAllowedToActAfterSend(
                  sent.send.batchIds(), operator.name());
        };
    DashboardPackage dashboard = sent.send.dashboard();
    if (dashboard != null && dashboard.wasFirstConfirmedBy(sender.email())) {
      log.warn(
          "Sent order email action refused, the first confirmer: orderEmailId={}, actor={}",
          sent.state.id(),
          actor.loggedAs());
      throw new ResponseStatusException(
          FORBIDDEN,
          "Who gave the package its first confirmation does not send again or mark sent:"
              + " orderEmailId="
              + sent.state.id());
    }
    return sender;
  }

  private void claim(OrderEmailState state, OrderSender sender) {
    boolean claimed;
    try {
      claimed = ledger.claimForSendingAgain(state.id(), state.version(), sender.email());
    } catch (ConcurrencyFailureException e) {
      claimed = false;
    }
    if (!claimed) {
      throw changedMeanwhile(state);
    }
  }

  private OrderDay confirmedDay(SentEmail sent, OrderSender sender) {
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
        .filter(sent.email::carries)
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

  private static void requireTheConfirmedFiles(SentEmail sent, Map<ExportFile, byte[]> files) {
    String confirmed = sent.send.confirmedFingerprint();
    if (confirmed == null) {
      throw new ResponseStatusException(
          CONFLICT,
          "The send has no confirmed fingerprint to check its files against, nothing sent:"
              + " orderSendId="
              + sent.recorded.id());
    }
    DayFilesFingerprint stored = DayFilesFingerprint.of(files);
    if (!stored.value().equals(confirmed)) {
      throw new ResponseStatusException(
          CONFLICT,
          "The stored files differ from the confirmed ones, nothing sent: orderSendId="
              + sent.recorded.id()
              + ", confirmedFingerprint="
              + confirmed
              + ", storedFingerprint="
              + stored.value());
    }
  }

  private OrderDay dayOf(SentEmail sent, List<TransactionBatch> batches, OrderSender sender) {
    OrderSend send = sent.send;
    String textOverride = sent.state.textOverride();
    DashboardPackage dashboard = send.dashboard();
    return new OrderDay(
        send.batchIds(),
        send.tradeDate(),
        new DayPackage(
            send.stamp(),
            dashboard == null ? null : dashboard.packageVersion(),
            textOverride == null ? Map.of() : Map.of(sent.email, textOverride)),
        sender,
        send.batchIds().stream()
            .flatMap(batchId -> orderRepository.findByBatchId(batchId).stream())
            .toList(),
        filesOf(batches.getFirst()));
  }

  private void announceSentByHand(SentEmail sent, OrderSender marker, Instant at, String note) {
    try {
      emailSender.announceSentByHand(
          dayOf(sent, batchesOf(sent), marker), sent.email, marker.name(), at, note);
    } catch (RuntimeException e) {
      log.error(
          "Order email marked sent by hand, but not announced in Slack: orderEmailId={}",
          sent.state.id(),
          e);
    }
  }

  private List<TransactionBatch> batchesOf(SentEmail sent) {
    return batchRepository.findAllById(sent.send.batchIds()).stream()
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

  private void recordForEachBatch(
      SentEmail sent, String eventType, Actor actor, Map<String, Object> payload) {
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

  private static Map<String, Object> payload(
      SentEmail sent, Actor actor, @Nullable Object... namesAndValues) {
    Map<String, Object> payload = new HashMap<>();
    payload.put("orderSendId", sent.recorded.id());
    payload.put("orderEmailId", sent.state.id());
    payload.put("email", sent.email.name());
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

  private void inOneTransaction(Runnable work) {
    new TransactionTemplate(transactionManager).executeWithoutResult(status -> work.run());
  }

  private static ResponseStatusException changedMeanwhile(OrderEmailState state) {
    return new ResponseStatusException(
        CONFLICT,
        "The email changed since it was read, reload it: orderEmailId="
            + state.id()
            + ", version="
            + state.version());
  }
}
