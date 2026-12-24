package ee.tuleva.onboarding.investment.transaction.export;

import static ee.tuleva.onboarding.notification.email.EmailSendResult.Outcome.FAILED;
import static ee.tuleva.onboarding.notification.email.EmailSendResult.Outcome.SENT;
import static ee.tuleva.onboarding.notification.email.EmailSendResult.Outcome.UNKNOWN;
import static org.springframework.http.HttpStatus.SERVICE_UNAVAILABLE;

import com.microtripit.mandrillapp.lutung.view.MandrillMessage;
import ee.tuleva.onboarding.investment.transaction.TransactionBatchRefusedException;
import ee.tuleva.onboarding.notification.email.AtMostOnceEmailSender;
import ee.tuleva.onboarding.notification.email.EmailSendResult;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.stream.Stream;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

@Slf4j
@Component
@RequiredArgsConstructor
public class CustodianOrderEmailSender {

  private static final int FIRST_ATTEMPT = 1;

  private final CustodianOrderEmailProperties properties;
  private final CustodianOrderMessageFactory messageFactory;
  private final AtMostOnceEmailSender custodianOrderEmailTransport;
  private final CustodianOrderEmailNotifier notifier;
  private final OrderEmailLedger ledger;

  public Runnable prepareSend(long orderSendId, OrderDay day) {
    if (!properties.enabled()) {
      log.info("Order emails not sent (inert): batchIds={}", day.batchIds());
      return () -> {};
    }
    List<OrderEmail> emails = OrderEmail.carrying(day.brokerFiles());
    if (emails.isEmpty()) {
      log.warn("Order emails not sent: no order files, batchIds={}", day.batchIds());
      return () -> {};
    }
    requireTextsOnlyForEmailsSent(day, emails);
    emails.forEach(properties::requireConfigured);
    emails.stream()
        .filter(OrderEmail::namesOneOrderType)
        .forEach(email -> CustodianOrderMessageFactory.requireOneOrderType(day, email));
    List<PreparedEmail> prepared =
        emails.stream().map(email -> prepare(orderSendId, day, email)).toList();
    List<Runnable> notBuiltPostsFirstThenSends =
        Stream.concat(
                prepared.stream().filter(PreparedEmail::notBuilt),
                prepared.stream().filter(email -> !email.notBuilt()))
            .map(PreparedEmail::afterCommit)
            .toList();
    return () -> notBuiltPostsFirstThenSends.forEach(CustodianOrderEmailSender::runOnItsOwn);
  }

  public void requireSending() {
    if (!properties.enabled()) {
      throw new ResponseStatusException(
          SERVICE_UNAVAILABLE, "Order emails are switched off, nothing sent");
    }
  }

  public void sendAgain(OrderDay day, OrderEmail email, long emailId, int attempt) {
    requireSending();
    properties.requireConfigured(email);
    var summary = OrderEmailSummary.of(day, email).sentAgain();
    MandrillMessage message;
    try {
      message = messageFactory.create(day, email);
    } catch (RuntimeException e) {
      log.error(
          "Order email to send again could not be built: emailKey={}, emailId={}",
          summary.key(),
          emailId,
          e);
      ledger.recordOutcome(
          emailId,
          attempt,
          new MandrillMessage(),
          new EmailSendResult(FAILED, List.of(), "The email could not be built: " + e));
      return;
    }
    notifier.reportSendAttempt(summary);
    send(summary, message, emailId, attempt);
  }

  public void announceSentByHand(
      OrderDay day, OrderEmail email, String markedBy, Instant markedAt, String note) {
    notifier.postMarkedSentByHand(OrderEmailSummary.of(day, email), markedBy, markedAt, note);
  }

  public EmailSendResult sendFilesToTheSender(OrderDay day, OrderEmail email) {
    requireSending();
    return sent(messageFactory.createFilesForTheSender(day, email));
  }

  private static void requireTextsOnlyForEmailsSent(OrderDay day, List<OrderEmail> emails) {
    Set<OrderEmail> written = day.dayPackage().emailTexts().keySet();
    if (!emails.containsAll(written)) {
      throw new TransactionBatchRefusedException(
          "An email text was written for an email this package does not send: written="
              + written
              + ", sent="
              + emails);
    }
  }

  private record PreparedEmail(Runnable afterCommit, Built built) {

    boolean notBuilt() {
      return built == Built.NO;
    }
  }

  private enum Built {
    YES,
    NO
  }

  private PreparedEmail prepare(long orderSendId, OrderDay day, OrderEmail email) {
    var summary = OrderEmailSummary.of(day, email);
    String sentBy = day.sender().email();
    MandrillMessage message;
    try {
      message = messageFactory.create(day, email);
    } catch (RuntimeException e) {
      log.error(
          "Order email could not be built, recording it as not sent with the batches:"
              + " emailKey={}",
          summary.key(),
          e);
      var problem = e.toString();
      ledger.recordNotBuilt(orderSendId, email, sentBy, problem);
      notifier.recordNotBuilt(summary, problem);
      return new PreparedEmail(() -> notifier.postNotBuilt(summary, problem), Built.NO);
    }
    long emailId =
        ledger.recordSending(orderSendId, email, day.dayPackage().emailTexts().get(email), sentBy);
    notifier.reportSendAttempt(summary);
    return new PreparedEmail(() -> send(summary, message, emailId, FIRST_ATTEMPT), Built.YES);
  }

  private static void runOnItsOwn(Runnable send) {
    try {
      send.run();
    } catch (RuntimeException e) {
      log.error("Order email step failed, going on with the next email", e);
    }
  }

  private void send(OrderEmailSummary summary, MandrillMessage message, long emailId, int attempt) {
    var result = sent(message);
    recordOutcome(summary, message, emailId, attempt, result);
    notifier.reportSendResult(summary, message, result);
    if (result.outcome() == SENT) {
      log.info(
          "Order email sent: emailKey={}, attachments={}",
          summary.key(),
          message.getAttachments().size());
    } else {
      log.error(
          "Order email not confirmed as sent: emailKey={}, outcome={}, problem={}",
          summary.key(),
          result.outcome(),
          result.problem());
    }
  }

  private void recordOutcome(
      OrderEmailSummary summary,
      MandrillMessage message,
      long emailId,
      int attempt,
      EmailSendResult result) {
    try {
      ledger.recordOutcome(emailId, attempt, message, result);
    } catch (RuntimeException e) {
      log.error(
          "Order email outcome not recorded, the email stays SENDING until it is taken over:"
              + " emailKey={}, emailId={}, outcome={}",
          summary.key(),
          emailId,
          result.outcome(),
          e);
    }
  }

  private EmailSendResult sent(MandrillMessage message) {
    try {
      return custodianOrderEmailTransport.send(message);
    } catch (RuntimeException e) {
      return new EmailSendResult(UNKNOWN, List.of(), "The send failed unexpectedly: " + e);
    }
  }
}
