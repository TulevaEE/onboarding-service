package ee.tuleva.onboarding.investment.transaction.export;

import static com.microtripit.mandrillapp.lutung.view.MandrillMessage.Recipient.Type.CC;
import static com.microtripit.mandrillapp.lutung.view.MandrillMessage.Recipient.Type.TO;
import static ee.tuleva.onboarding.investment.transaction.export.OrderEmailStatus.FAILED;
import static ee.tuleva.onboarding.investment.transaction.export.OrderEmailStatus.MANUAL;
import static ee.tuleva.onboarding.investment.transaction.export.OrderEmailStatus.SENDING;
import static ee.tuleva.onboarding.investment.transaction.export.OrderEmailStatus.SENT;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.transaction.annotation.Propagation.NOT_SUPPORTED;

import com.microtripit.mandrillapp.lutung.model.LutungGsonUtils;
import com.microtripit.mandrillapp.lutung.view.MandrillMessage;
import com.microtripit.mandrillapp.lutung.view.MandrillMessage.Recipient;
import com.microtripit.mandrillapp.lutung.view.MandrillMessageStatus;
import ee.tuleva.onboarding.notification.email.EmailSendResult;
import ee.tuleva.onboarding.notification.email.EmailSendResult.Outcome;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.Executors;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.annotation.Transactional;

@DataJpaTest
@Import({OrderEmailLedger.class, OrderEmailLedgerIT.FixedClock.class})
@Transactional(propagation = NOT_SUPPORTED)
class OrderEmailLedgerIT {

  private static final Instant NOW = Instant.parse("2026-11-02T08:58:00Z");
  private static final String FUND_MANAGER = "staff1@tuleva.ee";

  @TestConfiguration
  static class FixedClock {
    @Bean
    Clock clock() {
      return Clock.fixed(NOW, ZoneOffset.UTC);
    }
  }

  @Autowired private OrderEmailLedger ledger;
  @Autowired private JdbcClient jdbcClient;

  private long orderSendId;

  @BeforeEach
  void aSend() {
    jdbcClient
        .sql(
            "INSERT INTO investment_order_send (trade_date, package_number, files_made_at,"
                + " sent_by, sender_name, created_at) VALUES (:day, 1, :at, :by, 'A', :at)")
        .param("day", LocalDate.parse("2026-11-02"))
        .param("at", Timestamp.from(NOW))
        .param("by", FUND_MANAGER)
        .update();
    orderSendId =
        jdbcClient.sql("SELECT max(id) FROM investment_order_send").query(Long.class).single();
  }

  @AfterEach
  void cleanUp() {
    jdbcClient.sql("DELETE FROM investment_order_email_recipient").update();
    jdbcClient.sql("DELETE FROM investment_order_email").update();
    jdbcClient.sql("DELETE FROM investment_order_send").update();
  }

  @Test
  void anEmailGoingOutIsSendingByItsSender_untilItsOutcomeIsRecordedPerRecipient() {
    long id = ledger.recordSending(orderSendId, OrderEmail.FT, "The sender's text", FUND_MANAGER);

    assertThat(ledger.find(id))
        .get()
        .extracting(
            OrderEmailState::status,
            OrderEmailState::statusBy,
            OrderEmailState::attempt,
            OrderEmailState::textOverride)
        .containsExactly(SENDING, FUND_MANAGER, 1, "The sender's text");

    ledger.recordOutcome(
        id,
        1,
        message(),
        new EmailSendResult(
            Outcome.SENT,
            List.of(
                status("desk@ft.example", "sent", "m-1"),
                status("funds@tuleva.ee", "queued", "m-2")),
            null));

    var state = ledger.find(id).orElseThrow();
    assertThat(state.status()).isEqualTo(SENT);
    assertThat(state.recipients())
        .containsExactly(
            new RecipientState("desk@ft.example", "TO", "m-1", "sent", null, null, null, null),
            new RecipientState("funds@tuleva.ee", "CC", "m-2", "queued", null, null, null, null));
  }

  @Test
  void anEmailThatCouldNotBeBuiltIsFailedWithItsProblem() {
    long id = ledger.recordNotBuilt(orderSendId, OrderEmail.UUID, FUND_MANAGER, "no file");

    assertThat(ledger.find(id))
        .get()
        .extracting(OrderEmailState::status, OrderEmailState::problem)
        .containsExactly(FAILED, "no file");
  }

  @Test
  void aBounceAndADeferralAreTimedOnTheirRecipientByMandrillsMessageId() {
    long id = ledger.recordSending(orderSendId, OrderEmail.FT, null, FUND_MANAGER);
    ledger.recordOutcome(
        id,
        1,
        message(),
        new EmailSendResult(
            Outcome.SENT,
            List.of(
                status("desk@ft.example", "sent", "m-1"), status("funds@tuleva.ee", "sent", "m-2")),
            null));

    ledger.recordDelivery("m-1", "deferral", Instant.parse("2026-11-02T09:01:00Z"));
    ledger.recordDelivery("m-1", "hard_bounce", Instant.parse("2026-11-02T09:20:00Z"));

    var state = ledger.find(id).orElseThrow();
    assertThat(state.recipients().getFirst())
        .isEqualTo(
            new RecipientState(
                "desk@ft.example",
                "TO",
                "m-1",
                "sent",
                null,
                Instant.parse("2026-11-02T09:20:00Z"),
                "hard_bounce",
                Instant.parse("2026-11-02T09:01:00Z")));
    assertThat(state.bounced()).isTrue();
    assertThat(state.delayed()).isTrue();
  }

  @Test
  void aLateOutcomeOfAnEarlierAttemptDoesNotOverwriteTheCurrentAttempt() {
    long id = ledger.recordSending(orderSendId, OrderEmail.FT, null, FUND_MANAGER);
    ledger.recordOutcome(id, 1, message(), unknown());
    var unknown = ledger.find(id).orElseThrow();
    assertThat(ledger.claimForSendingAgain(id, unknown.version(), "staff3@tuleva.ee")).isTrue();

    ledger.recordOutcome(id, 1, message(), new EmailSendResult(Outcome.SENT, List.of(), null));

    assertThat(ledger.find(id))
        .get()
        .extracting(OrderEmailState::status, OrderEmailState::attempt, OrderEmailState::statusBy)
        .containsExactly(SENDING, 2, "staff3@tuleva.ee");
  }

  @Test
  void twoConcurrentSendAgainsOfOneEmail_onlyOneClaimsIt() throws Exception {
    long id = ledger.recordSending(orderSendId, OrderEmail.FT, null, FUND_MANAGER);
    ledger.recordOutcome(id, 1, message(), unknown());
    long readVersion = ledger.find(id).orElseThrow().version();
    Callable<Boolean> claim =
        () -> ledger.claimForSendingAgain(id, readVersion, "staff3@tuleva.ee");

    try (var threads = Executors.newFixedThreadPool(2)) {
      var first = threads.submit(claim);
      var second = threads.submit(claim);
      assertThat(List.of(first.get(), second.get())).containsExactlyInAnyOrder(true, false);
    }
    assertThat(ledger.find(id).orElseThrow().attempt()).isEqualTo(2);
  }

  @Test
  void markingSentByHandNeedsTheVersionThePersonSaw() {
    long id = ledger.recordSending(orderSendId, OrderEmail.FT, null, FUND_MANAGER);
    ledger.recordOutcome(id, 1, message(), unknown());
    long readVersion = ledger.find(id).orElseThrow().version();

    assertThat(ledger.markSentByHand(id, readVersion, "staff3@tuleva.ee", "desk confirmed"))
        .isTrue();
    assertThat(ledger.markSentByHand(id, readVersion, "staff3@tuleva.ee", "desk confirmed"))
        .isFalse();
    assertThat(ledger.find(id))
        .get()
        .extracting(OrderEmailState::status, OrderEmailState::note, OrderEmailState::statusBy)
        .containsExactly(MANUAL, "desk confirmed", "staff3@tuleva.ee");
  }

  private static EmailSendResult unknown() {
    return new EmailSendResult(Outcome.UNKNOWN, List.of(), "read timeout");
  }

  private static MandrillMessage message() {
    var message = new MandrillMessage();
    message.setTo(List.of(recipient("desk@ft.example", TO), recipient("funds@tuleva.ee", CC)));
    return message;
  }

  private static Recipient recipient(String address, Recipient.Type type) {
    var recipient = new Recipient();
    recipient.setEmail(address);
    recipient.setType(type);
    return recipient;
  }

  static MandrillMessageStatus status(String email, String status, String id) {
    return LutungGsonUtils.getGson()
        .fromJson(
            "{\"email\": \"%s\", \"status\": \"%s\", \"_id\": \"%s\"}".formatted(email, status, id),
            MandrillMessageStatus.class);
  }
}
