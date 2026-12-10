package ee.tuleva.onboarding.notification.email;

import static com.microtripit.mandrillapp.lutung.view.MandrillMessage.MergeVarBucket;
import static java.util.function.Predicate.not;

import com.microtripit.mandrillapp.lutung.view.MandrillMessage;
import com.microtripit.mandrillapp.lutung.view.MandrillMessage.MergeVar;
import com.microtripit.mandrillapp.lutung.view.MandrillMessage.MessageContent;
import com.microtripit.mandrillapp.lutung.view.MandrillMessage.Recipient;
import com.microtripit.mandrillapp.lutung.view.MandrillMessageStatus;
import com.microtripit.mandrillapp.lutung.view.MandrillScheduledMessageInfo;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.Nullable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.core.retry.RetryException;
import org.springframework.core.retry.RetryTemplate;
import org.springframework.stereotype.Service;

@Service
@Slf4j
public class EmailService {

  private final @Nullable MandrillClient mandrillClient;
  private final RetryTemplate emailServiceRetryTemplate;
  private final RetryTemplate personEmailRetryTemplate;

  EmailService(
      @Autowired(required = false) @Nullable MandrillClient mandrillClient,
      @Qualifier("emailServiceRetryTemplate") RetryTemplate emailServiceRetryTemplate,
      @Qualifier("personEmailRetryTemplate") RetryTemplate personEmailRetryTemplate) {
    this.mandrillClient = mandrillClient;
    this.emailServiceRetryTemplate = emailServiceRetryTemplate;
    this.personEmailRetryTemplate = personEmailRetryTemplate;
  }

  public MandrillMessage newMandrillMessage(
      @Nullable String to, String templateName, Map<String, Object> mergeVars, List<String> tags) {
    return newMandrillMessage(to, templateName, mergeVars, tags, List.of());
  }

  public MandrillMessage newMandrillMessage(
      @Nullable String to,
      String templateName,
      Map<String, Object> mergeVars,
      List<String> tags,
      List<MessageContent> attachments) {
    MandrillMessage message = new MandrillMessage();

    message.setAutoText(true);
    MergeVarBucket mergeVarBucket = new MergeVarBucket();
    mergeVarBucket.setRcpt(to);
    MergeVar[] vars =
        mergeVars.entrySet().stream()
            .map(entry -> new MergeVar(entry.getKey(), entry.getValue()))
            .toList()
            .toArray(new MergeVar[0]);
    mergeVarBucket.setVars(vars);
    message.setMergeVars(List.of(mergeVarBucket));
    message.setAttachments(attachments);
    Recipient recipient = new Recipient();
    recipient.setEmail(to);
    message.setTo(List.of(recipient));
    message.setPreserveRecipients(true);
    message.setTags(tags);

    message.setImportant(true);
    message.setTrackClicks(true);
    message.setTrackOpens(true);
    message.setGoogleAnalyticsDomains(List.of("tuleva.ee", "pension.tuleva.ee"));
    message.setGoogleAnalyticsCampaign(templateName);

    return message;
  }

  public MandrillMessage newMandrillMessage(
      @Nullable String to,
      String replyTo,
      String templateName,
      Map<String, Object> mergeVars,
      List<String> tags,
      List<MessageContent> attachments) {
    MandrillMessage message = newMandrillMessage(to, templateName, mergeVars, tags, attachments);
    message.setHeaders(Map.of("Reply-To", replyTo));

    return message;
  }

  public Optional<MandrillMessageStatus> send(MandrillMessage message, String templateName) {
    return send(message, templateName, null);
  }

  private static @Nullable String recipientOf(MandrillMessage message) {
    if (message.getTo() == null || message.getTo().isEmpty()) {
      return null;
    }
    String email = message.getTo().getFirst().getEmail();
    return email == null || email.isBlank() ? null : email;
  }

  public Optional<MandrillMessageStatus> send(
      MandrillMessage message, String templateName, @Nullable Instant sendAt) {
    return attemptSend(message, templateName, sendAt)
        .filter(not(MandrillRecipientStatuses::hasFailed));
  }

  public Optional<MandrillMessageStatus> sendFromBackgroundJob(
      MandrillMessage message, String templateName) {
    return attemptSendFromBackgroundJob(message, templateName)
        .filter(not(MandrillRecipientStatuses::hasFailed));
  }

  public Optional<MandrillMessageStatus> attemptSend(MandrillMessage message, String templateName) {
    return attemptSend(message, templateName, null);
  }

  public Optional<MandrillMessageStatus> attemptSendFromBackgroundJob(
      MandrillMessage message, String templateName) {
    return attemptSend(
        message,
        templateName,
        null,
        mandrillClient -> mandrillClient.sendTemplateFromBackgroundJob(templateName, message));
  }

  private Optional<MandrillMessageStatus> attemptSend(
      MandrillMessage message, String templateName, @Nullable Instant sendAt) {
    return attemptSend(
        message,
        templateName,
        sendAt,
        mandrillClient -> mandrillClient.sendTemplate(templateName, message, sendAt));
  }

  private Optional<MandrillMessageStatus> attemptSend(
      MandrillMessage message,
      String templateName,
      @Nullable Instant sendAt,
      Function<MandrillClient, MandrillMessageStatus[]> delivery) {
    var mandrillClient = this.mandrillClient;
    if (mandrillClient == null) {
      log.warn(
          "Mandrill not initialised, not sending email: sendAt={}, templateName={}",
          sendAt,
          templateName);
      return Optional.empty();
    }

    if (recipientOf(message) == null) {
      log.warn("Message has no recipient, not sending: templateName={}", templateName);
      return Optional.empty();
    }

    try {
      log.info("Sending email: sendAt={}, templateName={}", sendAt, templateName);

      MandrillMessageStatus response =
          personEmailRetryTemplate.invoke(() -> delivery.apply(mandrillClient))[0];
      MandrillRecipientStatuses.logStatus(response);

      if (MandrillRecipientStatuses.hasFailed(response)) {
        log.warn(
            "Mandrill did not deliver email: templateName={}, status={}, rejectReason={}, id={}",
            templateName,
            response.getStatus(),
            response.getRejectReason(),
            response.getId());
        return MandrillRecipientStatuses.refusesTheRecipientForGood(response)
            ? Optional.of(response)
            : Optional.empty();
      }
      return Optional.of(response);

    } catch (MandrillApiException e) {
      log.error(
          "Mandrill refused to send email: templateName={}, error={}",
          templateName,
          e.getError(),
          e);
      return Optional.empty();
    } catch (Exception e) {
      log.error("Failed to send email: templateName={}", templateName, e);
      return Optional.empty();
    }
  }

  public boolean sendSystemEmail(MandrillMessage message) {
    var mandrillClient = this.mandrillClient;
    if (mandrillClient == null) {
      log.warn("Mandrill not initialised, not sending system email");
      return false;
    }

    try {
      emailServiceRetryTemplate.execute(
          () -> {
            log.info("Sending system email: to={}", message.getTo());
            MandrillMessageStatus[] statuses = mandrillClient.send(message);
            MandrillRecipientStatuses.of(message, statuses).requireAcceptedByEveryMainRecipient();
            return statuses;
          });
      return true;
    } catch (RetryException e) {
      if (e.getCause() instanceof EmailDeliveryException ede) {
        throw ede;
      }
      log.error("Failed to send system email after retries", e.getCause());
    }
    return false;
  }

  public Optional<MandrillScheduledMessageInfo> cancelScheduledEmail(String mandrillMessageId) {
    var mandrillClient = this.mandrillClient;
    if (mandrillClient == null) {
      log.warn(
          "Mandrill not initialised, not cancelling scheduled email: mandrillMessageId={}",
          mandrillMessageId);
      return Optional.empty();
    }
    try {
      return Optional.of(mandrillClient.cancelScheduled(mandrillMessageId));
    } catch (MandrillApiException e) {
      if (e.isUnknownMessage()) {
        log.info(
            "Mandrill email already sent out?, cannot cancel: mandrillMessageId={}",
            mandrillMessageId);
      } else {
        log.error(
            "Mandrill refused to cancel scheduled email: mandrillMessageId={}, error={}",
            mandrillMessageId,
            e.getError(),
            e);
      }
    } catch (RuntimeException e) {
      log.error("Failed to cancel scheduled email: mandrillMessageId={}", mandrillMessageId, e);
    }
    return Optional.empty();
  }
}
