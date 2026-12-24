package ee.tuleva.onboarding.investment.transaction.export;

import static ee.tuleva.onboarding.investment.transaction.export.OrderEmailStatus.FAILED;
import static ee.tuleva.onboarding.investment.transaction.export.OrderEmailStatus.MANUAL;
import static ee.tuleva.onboarding.investment.transaction.export.OrderEmailStatus.SENDING;
import static java.util.Objects.requireNonNull;
import static java.util.function.Function.identity;
import static java.util.stream.Collectors.toMap;
import static org.springframework.transaction.TransactionDefinition.PROPAGATION_REQUIRES_NEW;

import com.microtripit.mandrillapp.lutung.view.MandrillMessage;
import com.microtripit.mandrillapp.lutung.view.MandrillMessage.Recipient;
import com.microtripit.mandrillapp.lutung.view.MandrillMessageStatus;
import ee.tuleva.onboarding.notification.email.EmailSendResult;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

@Slf4j
@Component
public class OrderEmailLedger {

  private static final int FIRST_ATTEMPT = 1;
  private static final List<String> BOUNCES = List.of("hard_bounce", "soft_bounce", "reject");
  private static final String DEFERRAL = "deferral";

  private final JdbcClient jdbcClient;
  private final Clock clock;
  private final TransactionTemplate inItsOwnTransaction;

  OrderEmailLedger(
      JdbcClient jdbcClient, Clock clock, PlatformTransactionManager transactionManager) {
    this.jdbcClient = jdbcClient;
    this.clock = clock;
    this.inItsOwnTransaction = new TransactionTemplate(transactionManager);
    this.inItsOwnTransaction.setPropagationBehavior(PROPAGATION_REQUIRES_NEW);
  }

  long recordSending(
      long orderSendId, OrderEmail email, @Nullable String textOverride, String sentBy) {
    return insert(orderSendId, email, textOverride, SENDING, sentBy, null);
  }

  long recordNotBuilt(long orderSendId, OrderEmail email, String sentBy, String problem) {
    return insert(orderSendId, email, null, FAILED, sentBy, problem);
  }

  void recordOutcome(long emailId, int attempt, MandrillMessage message, EmailSendResult result) {
    inItsOwnTransaction.executeWithoutResult(
        status -> {
          int updated =
              jdbcClient
                  .sql(
                      """
                      UPDATE investment_order_email
                      SET status = :status, status_at = :at, problem = :problem,
                          version = version + 1
                      WHERE id = :id AND attempt = :attempt AND status = 'SENDING'
                      """)
                  .param("status", OrderEmailStatus.of(result.outcome()).name())
                  .param("at", Timestamp.from(clock.instant()))
                  .param("problem", result.problem())
                  .param("id", emailId)
                  .param("attempt", attempt)
                  .update();
          if (updated == 0) {
            log.warn(
                "Order email outcome of an attempt no longer current, kept only per recipient:"
                    + " emailId={}, attempt={}, outcome={}",
                emailId,
                attempt,
                result.outcome());
          }
          recordRecipients(emailId, attempt, message, result.statuses());
        });
  }

  public boolean claimForSendingAgain(long emailId, long seenVersion, String sentBy) {
    return jdbcClient
            .sql(
                """
                UPDATE investment_order_email
                SET status = 'SENDING', status_at = :at, status_by = :by,
                    attempt = attempt + 1, problem = NULL, version = version + 1
                WHERE id = :id AND version = :version
                """)
            .param("at", Timestamp.from(clock.instant()))
            .param("by", sentBy)
            .param("id", emailId)
            .param("version", seenVersion)
            .update()
        == 1;
  }

  public boolean markSentByHand(long emailId, long seenVersion, String markedBy, String note) {
    return jdbcClient
            .sql(
                """
                UPDATE investment_order_email
                SET status = :status, status_at = :at, status_by = :by, note = :note,
                    version = version + 1
                WHERE id = :id AND version = :version
                """)
            .param("status", MANUAL.name())
            .param("at", Timestamp.from(clock.instant()))
            .param("by", markedBy)
            .param("note", note)
            .param("id", emailId)
            .param("version", seenVersion)
            .update()
        == 1;
  }

  void recordDelivery(String mandrillMessageId, String event, Instant at) {
    if (BOUNCES.contains(event)) {
      jdbcClient
          .sql(
              "UPDATE investment_order_email_recipient SET bounced_at = :at, bounce_event = :event"
                  + " WHERE mandrill_message_id = :id")
          .param("at", Timestamp.from(at))
          .param("event", event)
          .param("id", mandrillMessageId)
          .update();
    } else if (DEFERRAL.equals(event)) {
      jdbcClient
          .sql(
              "UPDATE investment_order_email_recipient SET deferred_at = :at"
                  + " WHERE mandrill_message_id = :id AND deferred_at IS NULL")
          .param("at", Timestamp.from(at))
          .param("id", mandrillMessageId)
          .update();
    }
  }

  public Optional<OrderEmailState> find(long emailId) {
    return jdbcClient
        .sql("SELECT * FROM investment_order_email WHERE id = :id")
        .param("id", emailId)
        .query(this::state)
        .optional();
  }

  private long insert(
      long orderSendId,
      OrderEmail email,
      @Nullable String textOverride,
      OrderEmailStatus status,
      String by,
      @Nullable String problem) {
    var keyHolder = new GeneratedKeyHolder();
    jdbcClient
        .sql(
            """
            INSERT INTO investment_order_email (
                order_send_id, email_kind, text_override, status, status_at, status_by, attempt,
                problem, version)
            VALUES (:orderSendId, :kind, :textOverride, :status, :at, :by, :attempt, :problem, 0)
            """)
        .param("orderSendId", orderSendId)
        .param("kind", email.name())
        .param("textOverride", textOverride)
        .param("status", status.name())
        .param("at", Timestamp.from(clock.instant()))
        .param("by", by)
        .param("attempt", FIRST_ATTEMPT)
        .param("problem", problem)
        .update(keyHolder, "id");
    return requireNonNull(keyHolder.getKey(), "No id for the order email").longValue();
  }

  private void recordRecipients(
      long emailId, int attempt, MandrillMessage message, List<MandrillMessageStatus> statuses) {
    if (message.getTo() == null) {
      return;
    }
    Map<String, MandrillMessageStatus> statusByAddress =
        statuses.stream()
            .filter(status -> status.getEmail() != null)
            .collect(
                toMap(
                    status -> lowerCase(status.getEmail()), identity(), (first, second) -> first));
    message
        .getTo()
        .forEach(
            recipient ->
                insertRecipient(
                    emailId,
                    attempt,
                    recipient,
                    statusByAddress.get(lowerCase(recipient.getEmail()))));
  }

  private void insertRecipient(
      long emailId, int attempt, Recipient recipient, @Nullable MandrillMessageStatus status) {
    jdbcClient
        .sql(
            """
            INSERT INTO investment_order_email_recipient (
                order_email_id, attempt, address, recipient_type, mandrill_message_id,
                mandrill_status, reject_reason)
            VALUES (:emailId, :attempt, :address, :type, :messageId, :status, :rejectReason)
            """)
        .param("emailId", emailId)
        .param("attempt", attempt)
        .param("address", recipient.getEmail())
        .param("type", recipient.getType() == Recipient.Type.CC ? "CC" : "TO")
        .param("messageId", status == null ? null : status.getId())
        .param("status", status == null ? null : status.getStatus())
        .param("rejectReason", status == null ? null : status.getRejectReason())
        .update();
  }

  private OrderEmailState state(ResultSet row, int rowNumber) throws SQLException {
    long id = row.getLong("id");
    int attempt = row.getInt("attempt");
    return new OrderEmailState(
        id,
        row.getLong("order_send_id"),
        OrderEmail.valueOf(row.getString("email_kind")),
        row.getString("text_override"),
        OrderEmailStatus.valueOf(row.getString("status")),
        row.getTimestamp("status_at").toInstant(),
        row.getString("status_by"),
        attempt,
        row.getString("note"),
        row.getString("problem"),
        row.getLong("version"),
        recipientsOf(id, attempt));
  }

  private List<RecipientState> recipientsOf(long emailId, int attempt) {
    return jdbcClient
        .sql(
            "SELECT * FROM investment_order_email_recipient"
                + " WHERE order_email_id = :id AND attempt = :attempt ORDER BY id")
        .param("id", emailId)
        .param("attempt", attempt)
        .query(
            (row, rowNumber) ->
                new RecipientState(
                    row.getString("address"),
                    row.getString("recipient_type"),
                    row.getString("mandrill_message_id"),
                    row.getString("mandrill_status"),
                    row.getString("reject_reason"),
                    instant(row.getTimestamp("bounced_at")),
                    row.getString("bounce_event"),
                    instant(row.getTimestamp("deferred_at"))))
        .list();
  }

  private static @Nullable Instant instant(@Nullable Timestamp timestamp) {
    return timestamp == null ? null : timestamp.toInstant();
  }

  private static String lowerCase(String address) {
    return address.toLowerCase(Locale.ROOT);
  }
}
