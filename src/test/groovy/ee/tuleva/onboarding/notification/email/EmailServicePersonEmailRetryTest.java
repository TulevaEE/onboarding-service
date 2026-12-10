package ee.tuleva.onboarding.notification.email;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.http.HttpStatus.BAD_GATEWAY;
import static org.springframework.http.HttpStatus.INTERNAL_SERVER_ERROR;
import static org.springframework.http.MediaType.APPLICATION_JSON;
import static org.springframework.http.MediaType.TEXT_HTML;
import static org.springframework.test.json.JsonCompareMode.LENIENT;
import static org.springframework.test.web.client.ExpectedCount.once;
import static org.springframework.test.web.client.ExpectedCount.times;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.content;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withException;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

import com.microtripit.mandrillapp.lutung.view.MandrillMessage;
import com.microtripit.mandrillapp.lutung.view.MandrillMessageStatus;
import java.net.ConnectException;
import java.net.http.HttpTimeoutException;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.test.web.client.response.DefaultResponseCreator;
import org.springframework.web.client.RestClient;

class EmailServicePersonEmailRetryTest {

  private static final String ROOT = "https://mandrill.example.com/api/1.0";
  private static final String SEND_TEMPLATE = ROOT + "/messages/send-template.json";
  private static final Instant SEND_AT = Instant.parse("2026-11-25T21:30:15Z");
  private static final String SEND_AT_JSON =
      """
      {"send_at": "2026-11-25 21:30:15"}""";
  private static final String SENT_STATUS_JSON =
      """
      [{"email": "someone@example.com", "status": "sent", "reject_reason": null, "_id": "abc123"}]""";
  private static final String SCHEDULED_STATUS_JSON =
      """
      [{"email": "someone@example.com", "status": "scheduled", "reject_reason": null, "_id": "def456"}]""";
  private static final String REJECTED_STATUS_JSON =
      """
      [{"email": "someone@example.com", "status": "rejected", "reject_reason": "spam", "_id": "abc123"}]""";
  private static final String GENERAL_ERROR_JSON =
      """
      {"status": "error", "code": -1, "name": "GeneralError", "message": "boom"}""";

  private final RestClient.Builder whileAUserWaits = RestClient.builder().baseUrl(ROOT);
  private final RestClient.Builder forABackgroundJob = RestClient.builder().baseUrl(ROOT);
  private final MockRestServiceServer userWaitsServer =
      MockRestServiceServer.bindTo(whileAUserWaits).build();
  private final MockRestServiceServer backgroundJobServer =
      MockRestServiceServer.bindTo(forABackgroundJob).build();
  private final EmailService emailService =
      new EmailService(
          new MandrillClient("test-key", whileAUserWaits.build(), forABackgroundJob.build()),
          MandrillConfiguration.emailServiceRetryTemplateWithFirstDelay(Duration.ofMillis(1)),
          MandrillConfiguration.personEmailRetryTemplateWithFirstDelay(Duration.ofMillis(1)));

  @Test
  void sendRetriesOnceWhenTheFirstAttemptNeverReachedMandrill() {
    userWaitsServer
        .expect(once(), requestTo(SEND_TEMPLATE))
        .andRespond(withException(new ConnectException("Connection refused")));
    userWaitsServer
        .expect(once(), requestTo(SEND_TEMPLATE))
        .andRespond(withSuccess(SENT_STATUS_JSON, APPLICATION_JSON));

    var result = emailService.send(message(), "template");

    userWaitsServer.verify();
    assertThat(result).map(MandrillMessageStatus::getId).contains("abc123");
  }

  @Test
  void sendFromBackgroundJobRetriesOnceWhenTheFirstAttemptNeverReachedMandrill() {
    backgroundJobServer
        .expect(once(), requestTo(SEND_TEMPLATE))
        .andRespond(withException(new ConnectException("Connection refused")));
    backgroundJobServer
        .expect(once(), requestTo(SEND_TEMPLATE))
        .andRespond(withSuccess(SENT_STATUS_JSON, APPLICATION_JSON));

    var result = emailService.sendFromBackgroundJob(message(), "template");

    backgroundJobServer.verify();
    assertThat(result).map(MandrillMessageStatus::getId).contains("abc123");
  }

  @Test
  void scheduledSendRetriesWithTheSameSendTimeWhenTheFirstAttemptNeverReachedMandrill() {
    userWaitsServer
        .expect(once(), requestTo(SEND_TEMPLATE))
        .andExpect(content().json(SEND_AT_JSON, LENIENT))
        .andRespond(withException(new ConnectException("Connection refused")));
    userWaitsServer
        .expect(once(), requestTo(SEND_TEMPLATE))
        .andExpect(content().json(SEND_AT_JSON, LENIENT))
        .andRespond(withSuccess(SCHEDULED_STATUS_JSON, APPLICATION_JSON));

    var result = emailService.send(message(), "template", SEND_AT);

    userWaitsServer.verify();
    assertThat(result).map(MandrillMessageStatus::getId).contains("def456");
  }

  @Test
  void sendGivesUpAfterOneRetryWhenMandrillIsNeverReached() {
    userWaitsServer
        .expect(times(2), requestTo(SEND_TEMPLATE))
        .andRespond(withException(new ConnectException("Connection refused")));

    var result = emailService.send(message(), "template");

    userWaitsServer.verify();
    assertThat(result).isEmpty();
  }

  @Test
  void sendDoesNotRetryWhenMandrillAnswersWithAGeneralError() {
    userWaitsServer
        .expect(once(), requestTo(SEND_TEMPLATE))
        .andRespond(
            withStatus(INTERNAL_SERVER_ERROR)
                .contentType(APPLICATION_JSON)
                .body(GENERAL_ERROR_JSON));

    var result = emailService.send(message(), "template");

    userWaitsServer.verify();
    assertThat(result).isEmpty();
  }

  @Test
  void sendDoesNotRetryWhenMandrillsEdgeAnswersWithABadGateway() {
    userWaitsServer.expect(once(), requestTo(SEND_TEMPLATE)).andRespond(badGateway());

    var result = emailService.send(message(), "template");

    userWaitsServer.verify();
    assertThat(result).isEmpty();
  }

  @Test
  void sendDoesNotRetryWhenMandrillDidNotAnswerInTime() {
    userWaitsServer
        .expect(once(), requestTo(SEND_TEMPLATE))
        .andRespond(withException(new HttpTimeoutException("request timed out")));

    var result = emailService.send(message(), "template");

    userWaitsServer.verify();
    assertThat(result).isEmpty();
  }

  @Test
  void scheduledSendDoesNotRetryWhenMandrillDidNotAnswerInTime() {
    userWaitsServer
        .expect(once(), requestTo(SEND_TEMPLATE))
        .andExpect(content().json(SEND_AT_JSON, LENIENT))
        .andRespond(withException(new HttpTimeoutException("request timed out")));

    var result = emailService.send(message(), "template", SEND_AT);

    userWaitsServer.verify();
    assertThat(result).isEmpty();
  }

  @Test
  void attemptSendDoesNotRetryWhenMandrillAnswersThatItRejectedTheRecipient() {
    userWaitsServer
        .expect(once(), requestTo(SEND_TEMPLATE))
        .andRespond(withSuccess(REJECTED_STATUS_JSON, APPLICATION_JSON));

    var result = emailService.attemptSend(message(), "template");

    userWaitsServer.verify();
    assertThat(result).map(MandrillMessageStatus::getStatus).contains("rejected");
  }

  private static DefaultResponseCreator badGateway() {
    return withStatus(BAD_GATEWAY).contentType(TEXT_HTML).body("<html>Bad gateway</html>");
  }

  private MandrillMessage message() {
    return emailService.newMandrillMessage("someone@example.com", "template", Map.of(), List.of());
  }
}
