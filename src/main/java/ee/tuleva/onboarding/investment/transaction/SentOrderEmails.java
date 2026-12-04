package ee.tuleva.onboarding.investment.transaction;

import static org.springframework.http.HttpStatus.FORBIDDEN;
import static org.springframework.http.HttpStatus.NOT_FOUND;

import ee.tuleva.onboarding.investment.transaction.Actor.StatementOperator;
import ee.tuleva.onboarding.investment.transaction.Actor.TokenOperator;
import ee.tuleva.onboarding.investment.transaction.export.CustodianOrderEmailSender;
import ee.tuleva.onboarding.investment.transaction.export.OrderDay;
import ee.tuleva.onboarding.investment.transaction.export.OrderEmailLedger;
import ee.tuleva.onboarding.investment.transaction.export.OrderEmailState;
import java.time.Clock;
import java.time.Instant;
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
@NullMarked
class SentOrderEmails {

  static final String SENT_AGAIN = "ORDER_EMAIL_SENT_AGAIN";
  static final String MARKED_SENT_BY_HAND = "ORDER_EMAIL_MARKED_SENT_BY_HAND";
  static final String FILES_SENT_TO_SENDER = "ORDER_EMAIL_FILES_SENT_TO_SENDER";
  static final String UUID_FILE_DOWNLOADED = "ORDER_EMAIL_UUID_FILE_DOWNLOADED";

  private final OrderEmailLedger ledger;
  private final OrderSends orderSends;
  private final SentEmailBatches batches;
  private final BatchConfirmations batchConfirmations;
  private final CustodianOrderEmailSender emailSender;
  private final PlatformTransactionManager transactionManager;
  private final Clock clock;

  SentOrderEmails(
      OrderEmailLedger ledger,
      OrderSends orderSends,
      TransactionBatchRepository batchRepository,
      TransactionOrderRepository orderRepository,
      TransactionAuditEventRepository auditEventRepository,
      BatchConfirmations batchConfirmations,
      CustodianOrderEmailSender emailSender,
      PlatformTransactionManager transactionManager,
      Clock clock) {
    this.ledger = ledger;
    this.orderSends = orderSends;
    this.batches =
        new SentEmailBatches(batchRepository, orderRepository, auditEventRepository, clock);
    this.batchConfirmations = batchConfirmations;
    this.emailSender = emailSender;
    this.transactionManager = transactionManager;
    this.clock = clock;
  }

  OrderEmailResponse sendAgain(long emailId, @Nullable DeskConfirmation desk, Actor actor) {
    SentEmail sent = load(emailId);
    OrderSender sender = allowedToAct(sent, actor);
    OrderDay day = openToSendAgain(sent, sender, desk);
    int attempt = sent.state().attempt() + 1;
    inOneTransaction(
        () -> {
          claim(sent, sender);
          batches.recordOnEach(sent, SENT_AGAIN, actor, "attempt", attempt, "desk", desk);
        });
    log.info(
        "Order email sent again: orderEmailId={}, email={}, attempt={}, actor={}",
        emailId,
        sent.email(),
        attempt,
        actor.loggedAs());
    emailSender.sendAgain(day, sent.email(), emailId, attempt);
    return OrderEmailResponse.from(ledger.find(emailId).orElseThrow());
  }

  OrderEmailResponse markSentByHand(long emailId, String note, Actor actor) {
    SentEmail sent = load(emailId);
    OrderSender marker = allowedToAct(sent, actor);
    Instant now = clock.instant();
    AfterSendChecks.requireOpenToMarkSent(sent.state(), now);
    inOneTransaction(
        () -> {
          if (!ledger.markSentByHand(emailId, sent.state().version(), marker.email(), note)) {
            throw sent.changedMeanwhile();
          }
          batches.recordOnEach(sent, MARKED_SENT_BY_HAND, actor, "note", note);
        });
    log.info(
        "Order email marked sent by hand: orderEmailId={}, email={}, actor={}",
        emailId,
        sent.email(),
        actor.loggedAs());
    announceSentByHand(sent, marker, now, note);
    return OrderEmailResponse.from(ledger.find(emailId).orElseThrow());
  }

  FilesToSenderResponse sendFilesToTheSender(
      long emailId, @Nullable DeskConfirmation desk, Actor actor) {
    SentEmail sent = load(emailId);
    OrderSender sender = allowedToAct(sent, actor);
    OrderDay day = openToSendAgain(sent, sender, desk);
    FilesToSenderResponse response =
        FilesToSenderResponse.of(
            emailId, sender, emailSender.sendFilesToTheSender(day, sent.email()));
    inOneTransaction(
        () ->
            batches.recordOnEach(
                sent,
                FILES_SENT_TO_SENDER,
                actor,
                "sentTo",
                response.sentTo(),
                "outcome",
                response.outcome(),
                "desk",
                desk));
    log.info(
        "Order email files sent to the sender: orderEmailId={}, email={}, outcome={}, actor={}",
        emailId,
        sent.email(),
        response.outcome(),
        actor.loggedAs());
    return response;
  }

  OrderEmailFile uuidFile(long emailId, Actor actor) {
    SentEmail sent = load(emailId);
    OrderEmailFile file = batches.uuidFileOf(sent);
    inOneTransaction(() -> batches.recordOnEach(sent, UUID_FILE_DOWNLOADED, actor));
    return file;
  }

  private SentEmail load(long emailId) {
    OrderEmailState state =
        ledger
            .find(emailId)
            .orElseThrow(
                () ->
                    new ResponseStatusException(
                        NOT_FOUND, "Order email not found: orderEmailId=" + emailId));
    return new SentEmail(
        state,
        orderSends
            .find(state.orderSendId())
            .orElseThrow(
                () ->
                    new IllegalStateException(
                        "Order email without its send: orderEmailId=" + emailId)));
  }

  private OrderSender allowedToAct(SentEmail sent, Actor actor) {
    OrderSender sender =
        switch (actor) {
          case StatementOperator operator -> operator.sender();
          case TokenOperator operator ->
              batchConfirmations.requireAllowedToActAfterSend(
                  sent.send().batchIds(), operator.name());
        };
    if (sent.wasFirstConfirmedOnTheDashboardBy(sender.email())) {
      log.warn(
          "Sent order email action refused, the first confirmer: orderEmailId={}, actor={}",
          sent.id(),
          actor.loggedAs());
      throw new ResponseStatusException(
          FORBIDDEN,
          "Who gave the package its first confirmation does not send again or mark sent:"
              + " orderEmailId="
              + sent.id());
    }
    return sender;
  }

  private OrderDay openToSendAgain(
      SentEmail sent, OrderSender sender, @Nullable DeskConfirmation desk) {
    emailSender.requireSending();
    AfterSendChecks.requireOpenToSendAgain(sent.state(), desk, clock.instant());
    return batches.confirmedDay(sent, sender);
  }

  private void claim(SentEmail sent, OrderSender sender) {
    boolean claimed;
    try {
      claimed = ledger.claimForSendingAgain(sent.id(), sent.state().version(), sender.email());
    } catch (ConcurrencyFailureException e) {
      claimed = false;
    }
    if (!claimed) {
      throw sent.changedMeanwhile();
    }
  }

  private void announceSentByHand(SentEmail sent, OrderSender marker, Instant at, String note) {
    try {
      emailSender.announceSentByHand(
          batches.dayOf(sent, marker), sent.email(), marker.name(), at, note);
    } catch (RuntimeException e) {
      log.error(
          "Order email marked sent by hand, but not announced in Slack: orderEmailId={}",
          sent.id(),
          e);
    }
  }

  private void inOneTransaction(Runnable work) {
    new TransactionTemplate(transactionManager).executeWithoutResult(status -> work.run());
  }
}
