package ee.tuleva.onboarding.investment.transaction.export

import com.microtripit.mandrillapp.lutung.view.MandrillMessage
import com.microtripit.mandrillapp.lutung.view.MandrillMessage.MessageContent
import com.microtripit.mandrillapp.lutung.view.MandrillMessageStatus
import ee.tuleva.onboarding.event.EventLog
import ee.tuleva.onboarding.event.EventLogRepository
import ee.tuleva.onboarding.notification.OperationsNotificationService
import ee.tuleva.onboarding.notification.email.EmailSendResult
import org.springframework.dao.DataAccessResourceFailureException
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.web.client.RestClientException
import spock.lang.Specification

import java.time.Clock
import java.time.Instant

import static ee.tuleva.onboarding.notification.OperationsNotificationService.Channel.TRADING
import static ee.tuleva.onboarding.notification.OperationsNotificationService.Severity.ERROR
import static ee.tuleva.onboarding.notification.OperationsNotificationService.Severity.INFO
import static ee.tuleva.onboarding.notification.OperationsNotificationService.Severity.WARNING
import static ee.tuleva.onboarding.notification.email.EmailSendResult.Outcome.FAILED
import static ee.tuleva.onboarding.notification.email.EmailSendResult.Outcome.SENT
import static ee.tuleva.onboarding.notification.email.EmailSendResult.Outcome.UNKNOWN
import static java.time.ZoneOffset.UTC
import static org.springframework.transaction.TransactionDefinition.PROPAGATION_REQUIRES_NEW

class CustodianOrderEmailNotifierSpec extends Specification {

  OperationsNotificationService notificationService = Mock()
  EventLogRepository eventLogRepository = Mock()
  PlatformTransactionManager transactionManager = Mock()
  Instant sentAt = Instant.parse("2026-01-15T10:00:00Z")
  OrderEmailAlertRows alertRows = new OrderEmailAlertRows(eventLogRepository, Clock.fixed(sentAt, UTC), transactionManager)
  CustodianOrderEmailNotifier notifier = new CustodianOrderEmailNotifier(notificationService, alertRows, null)

  OrderEmailSummary summary = new OrderEmailSummary("FT:42", OrderEmail.FT, 2, 0, 1500.00, null, SentLine.PER_EMAIL)
  OrderEmailSummary uuidSummary = new OrderEmailSummary("UUID:42", OrderEmail.UUID, 2, 0, 1500.00, null, SentLine.PER_EMAIL)
  OrderEmailSummary dashboardSummary = new OrderEmailSummary("FT:42", OrderEmail.FT, 2, 0, 1500.00, "Trades 15.01 · version 3", SentLine.PER_PACKAGE_BY_THE_DASHBOARD)

  String greenLine = "✅ FT email sent: 2 orders, ≈ EUR 1,500.00\n" +
      "\"Tuleva ETF orders 15.01.2026 – MOC\", from Fund Manager. Accepted by Mandrill."
  String resultUnknown =
      "🔴 FT email result UNKNOWN: 2 orders, ≈ EUR 1,500.00\n" +
          "No send result was recorded: the service may have stopped while sending.\n" +
          "What to do: the email may have gone out. Before sending again, ask the desk whether the orders arrived: a missing Cc copy doesn't show that."

  Closure<Optional<EventLog>> latestSendResultRow = { Optional.empty() }

  String notBuilt =
      "🔴 FT email NOT sent: 2 orders, ≈ EUR 1,500.00\n" +
          "The email could not be built: java.lang.IllegalStateException: an export has no file name\n" +
          "What to do: fix the cause, then send the file by hand."

  def setup() {
    eventLogRepository.findFirstByTypeAndPrincipalOrderByTimestampDesc("TRADE_ORDER_EMAIL_SEND_RESULT", "FT:42") >> {
      latestSendResultRow()
    }
  }

  MandrillMessage message = new MandrillMessage().tap {
    subject = "Tuleva ETF orders 15.01.2026 – MOC"
    fromEmail = "fundmanager@example.com"
    fromName = "Fund Manager"
    attachments = [attachment("orders.xlsx"), attachment("orders.csv")]
  }

  def "posts a green line for the trading channel when the email was accepted for every recipient"() {
    given:
    def result = new EmailSendResult(SENT, [
        status("desk@example.com", "sent", null),
        status("copy@example.com", "queued", null)], null)

    when:
    notifier.reportSendResult(summary, message, result)

    then:
    1 * notificationService.sendMessage(greenLine, TRADING, INFO)
  }

  def "an email of a dashboard send that every recipient accepted posts no line of its own, since the dashboard posts the package's"() {
    given:
    def attempt = EventLog.builder()
        .id(7L)
        .type("TRADE_ORDER_EMAIL_SEND_RESULT")
        .principal("FT:42")
        .timestamp(sentAt.minusSeconds(30))
        .data([text: resultUnknown, severity: "ERROR", alert: "SENDING"])
        .build()
    latestSendResultRow = { Optional.of(attempt) }

    when:
    notifier.reportSendResult(dashboardSummary, message, new EmailSendResult(SENT, [], null))

    then:
    1 * eventLogRepository.save({ EventLog it ->
      it.id == 7L && it.data.severity == "INFO" && it.data.alert == "LEFT_TO_THE_DASHBOARD"
    })
    0 * notificationService._
  }

  def "an email of a dashboard send whose result is not recorded at first is recorded once more, so the run does not post it UNKNOWN"() {
    when:
    notifier.reportSendResult(dashboardSummary, message, new EmailSendResult(SENT, [], null))

    then:
    noExceptionThrown()
    2 * eventLogRepository.save({ EventLog it -> it.data.alert == "LEFT_TO_THE_DASHBOARD" }) >>
        { throw new DataAccessResourceFailureException("database blip") } >> { EventLog it -> it }
    0 * notificationService._
  }

  def "an email of a dashboard send that failed is still posted"() {
    when:
    notifier.reportSendResult(dashboardSummary, message, new EmailSendResult(FAILED, [], "ConnectException: Connection refused"))

    then:
    1 * notificationService.sendMessage(
        "🔴 FT email NOT sent: 2 orders, ≈ EUR 1,500.00\n" +
            "ConnectException: Connection refused\n" +
            "What to do: fix the cause, then send the file by hand.",
        TRADING, ERROR)
  }

  def "an email of a dashboard send that went out but not to every copy is still posted"() {
    given:
    def result = new EmailSendResult(SENT, [status("copy@example.com", "rejected", "hard-bounce")], null)

    when:
    notifier.reportSendResult(dashboardSummary, message, result)

    then:
    1 * notificationService.sendMessage({ String text -> text.startsWith("🔴 FT email went out, but not to every copy") }, TRADING, ERROR)
  }

  def "an email of a dashboard send marked sent by hand is still posted"() {
    when:
    notifier.postMarkedSentByHand(dashboardSummary, "Portfolio Manager", sentAt, "sent from my mailbox")

    then:
    1 * notificationService.sendMessage({ String text -> text.startsWith("✅ FT email marked as sent by hand") }, TRADING, INFO)
  }

  def "links the trade page under the send result posted to Slack when the page is configured"() {
    given:
    def linkingNotifier = new CustodianOrderEmailNotifier(notificationService, alertRows, "https://trade-page.invalid/trades")

    when:
    linkingNotifier.reportSendResult(summary, message, new EmailSendResult(SENT, [], null))

    then:
    1 * notificationService.sendMessage(greenLine + "\nTehingukorraldused: https://trade-page.invalid/trades", TRADING, INFO)
  }

  def "links the trade page under an email that could not be built when the page is configured"() {
    given:
    def linkingNotifier = new CustodianOrderEmailNotifier(notificationService, alertRows, "https://trade-page.invalid/trades")

    when:
    linkingNotifier.postNotBuilt(summary, "java.lang.IllegalStateException: an export has no file name")

    then:
    1 * notificationService.sendMessage(notBuilt + "\nTehingukorraldused: https://trade-page.invalid/trades", TRADING, ERROR)
  }

  def "posts a red line saying not to send again when the orders went out but a copy was not accepted"() {
    given:
    def result = new EmailSendResult(SENT, [
        status("desk@example.com", "sent", null),
        status("copy@example.com", "rejected", "hard-bounce")], null)

    when:
    notifier.reportSendResult(summary, message, result)

    then:
    1 * notificationService.sendMessage(
        "🔴 FT email went out, but not to every copy: 2 orders, ≈ EUR 1,500.00\n" +
            "Not accepted: copy@example.com rejected (hard-bounce)\n" +
            "What to do: don't send the email again. Find out why Mandrill rejected the copy.",
        TRADING, ERROR)
  }

  def "posts a red line saying nothing went out when Mandrill rejected the email"() {
    given:
    def result = new EmailSendResult(FAILED, [
        status("desk@example.com", "rejected", "hard-bounce"),
        status("copy@example.com", "sent", null)],
        "Mandrill did not accept email: status=rejected, rejectReason=hard-bounce, id=id-desk")

    when:
    notifier.reportSendResult(summary, message, result)

    then:
    1 * notificationService.sendMessage(
        "🔴 FT email NOT sent: 2 orders, ≈ EUR 1,500.00\n" +
            "Not accepted: desk@example.com rejected (hard-bounce)\n" +
            "What to do: fix the cause, then send the file by hand.",
        TRADING, ERROR)
  }

  def "posts the problem when the email failed before Mandrill answered"() {
    given:
    def result = new EmailSendResult(FAILED, [], "ConnectException: Connection refused")

    when:
    notifier.reportSendResult(summary, message, result)

    then:
    1 * notificationService.sendMessage(
        "🔴 FT email NOT sent: 2 orders, ≈ EUR 1,500.00\n" +
            "ConnectException: Connection refused\n" +
            "What to do: fix the cause, then send the file by hand.",
        TRADING, ERROR)
  }

  def "posts a red line asking the recipient before sending again when the result is unknown"() {
    given:
    def result = new EmailSendResult(UNKNOWN, [], "SocketTimeoutException: Read timed out")

    when:
    notifier.reportSendResult(summary, message, result)

    then:
    1 * notificationService.sendMessage(
        "🔴 FT email result UNKNOWN: 2 orders, ≈ EUR 1,500.00\n" +
            "SocketTimeoutException: Read timed out\n" +
            "What to do: the email may have gone out. Before sending again, ask the desk whether the orders arrived: a missing Cc copy doesn't show that.",
        TRADING, ERROR)
  }

  def "lists the recipients Mandrill did not accept when only some main recipients got the email"() {
    given:
    def result = new EmailSendResult(UNKNOWN, [
        status("desk@example.com", "sent", null),
        status("desk-backup@example.com", "invalid", null)],
        "Mandrill did not accept email: status=invalid, rejectReason=null, id=id-backup")

    when:
    notifier.reportSendResult(summary, message, result)

    then:
    1 * notificationService.sendMessage(
        "🔴 FT email result UNKNOWN: 2 orders, ≈ EUR 1,500.00\n" +
            "Not accepted: desk-backup@example.com invalid\n" +
            "What to do: the email may have gone out. Before sending again, ask the desk whether the orders arrived: a missing Cc copy doesn't show that.",
        TRADING, ERROR)
  }

  def "records the send attempt before the batch commits, holding the UNKNOWN line the run posts if no result follows"() {
    when:
    notifier.reportSendAttempt(summary)

    then:
    1 * eventLogRepository.save({ EventLog it ->
      it.type == "TRADE_ORDER_EMAIL_SEND_RESULT" &&
          it.principal == "FT:42" &&
          it.timestamp == sentAt &&
          it.data == [text: resultUnknown, severity: "ERROR", alert: "SENDING"]
    })
    0 * notificationService._
  }

  def "records the send attempt in the batch's own transaction, so it commits with the batch"() {
    when:
    notifier.reportSendAttempt(summary)

    then:
    0 * transactionManager.getTransaction(_)
  }

  def "a send attempt that cannot be recorded fails the batch finalization, so the batch is not SENT without it"() {
    given:
    eventLogRepository.save(_) >> { throw new DataAccessResourceFailureException("database is down") }

    when:
    notifier.reportSendAttempt(summary)

    then:
    thrown(DataAccessResourceFailureException)
  }

  def "turns the attempt row into the result, posts it at once, then marks it posted, so the run has nothing left"() {
    given:
    def attempt = EventLog.builder()
        .id(7L)
        .type("TRADE_ORDER_EMAIL_SEND_RESULT")
        .principal("FT:42")
        .timestamp(sentAt.minusSeconds(30))
        .data([text: resultUnknown, severity: "ERROR", alert: "SENDING"])
        .build()
    latestSendResultRow = { Optional.of(attempt) }

    when:
    notifier.reportSendResult(summary, message, new EmailSendResult(SENT, [], null))

    then:
    1 * eventLogRepository.save({ EventLog it ->
      it.id == 7L && it.timestamp == sentAt && it.data == [text: greenLine, severity: "INFO", alert: "NOT_POSTED"]
    }) >> { EventLog it -> it }

    then:
    1 * notificationService.sendMessage(greenLine, TRADING, INFO)

    then:
    1 * eventLogRepository.save({ EventLog it -> it.id == 7L && it.data == [text: greenLine, severity: "INFO", alert: "POSTED"] })
  }

  def "a result whose first write fails is written once more after the post, so the attempt row does not stay SENDING"() {
    given:
    latestSendResultRow = {
      Optional.of(EventLog.builder()
          .id(7L)
          .type("TRADE_ORDER_EMAIL_SEND_RESULT")
          .principal("FT:42")
          .timestamp(sentAt.minusSeconds(30))
          .data([text: resultUnknown, severity: "ERROR", alert: "SENDING"])
          .build())
    }
    eventLogRepository.save(_) >> { throw new DataAccessResourceFailureException("database blip") } >> { EventLog it -> it }

    when:
    notifier.reportSendResult(summary, message, new EmailSendResult(SENT, [], null))

    then:
    1 * notificationService.sendMessage(greenLine, TRADING, INFO)

    then:
    1 * eventLogRepository.save({ EventLog it -> it.id == 7L && it.data == [text: greenLine, severity: "INFO", alert: "POSTED"] })
  }

  def "a latest row with no data is in no state, so the result is written as a row of its own and still posted"() {
    given:
    latestSendResultRow = {
      Optional.of(EventLog.builder().id(9L).type("TRADE_ORDER_EMAIL_SEND_RESULT").principal("FT:42").timestamp(sentAt).build())
    }

    when:
    notifier.reportSendResult(summary, message, new EmailSendResult(SENT, [], null))

    then:
    noExceptionThrown()
    1 * eventLogRepository.save({ EventLog it ->
      it.id == null && it.data == [text: greenLine, severity: "INFO", alert: "NOT_POSTED"]
    })
    1 * notificationService.sendMessage(greenLine, TRADING, INFO)
  }

  def "records an order email that could not be built as a red not-posted row in the batch's own transaction"() {
    when:
    notifier.recordNotBuilt(summary, "java.lang.IllegalStateException: an export has no file name")

    then:
    1 * eventLogRepository.save({ EventLog it ->
      it.type == "TRADE_ORDER_EMAIL_SEND_RESULT" &&
          it.principal == "FT:42" &&
          it.timestamp == sentAt &&
          it.data == [text: notBuilt, severity: "ERROR", alert: "NOT_POSTED"]
    })
    0 * transactionManager.getTransaction(_)
    0 * notificationService._
  }

  def "posts the recorded not-built line after the commit and marks it posted"() {
    given:
    latestSendResultRow = {
      Optional.of(EventLog.builder()
          .id(7L)
          .type("TRADE_ORDER_EMAIL_SEND_RESULT")
          .principal("FT:42")
          .timestamp(sentAt)
          .data([text: notBuilt, severity: "ERROR", alert: "NOT_POSTED"])
          .build())
    }

    when:
    notifier.postNotBuilt(summary, "java.lang.IllegalStateException: an export has no file name")

    then:
    1 * notificationService.sendMessage(notBuilt, TRADING, ERROR)

    then:
    1 * eventLogRepository.save({ EventLog it -> it.id == 7L && it.data == [text: notBuilt, severity: "ERROR", alert: "POSTED"] })
  }

  def "records the result as a row of its own when the attempt could not be recorded"() {
    when:
    notifier.reportSendResult(summary, message, new EmailSendResult(SENT, [], null))

    then:
    1 * eventLogRepository.save({ EventLog it ->
      it.type == "TRADE_ORDER_EMAIL_SEND_RESULT" &&
          it.principal == "FT:42" &&
          it.timestamp == sentAt &&
          it.data == [text: greenLine, severity: "INFO", alert: "NOT_POSTED"]
    }) >> { EventLog it -> it }
  }

  def "records and marks the result in transactions of its own, since the batch has already committed"() {
    given:
    eventLogRepository.save(_) >> { EventLog it -> it }

    when:
    notifier.reportSendResult(summary, message, new EmailSendResult(SENT, [], null))

    then:
    2 * transactionManager.getTransaction({ it.propagationBehavior == PROPAGATION_REQUIRES_NEW })
  }

  def "a result Slack does not take at once stays recorded as not posted, for the run"() {
    given:
    notificationService.sendMessage(_, _, _) >> { throw new RestClientException("Slack is down") }

    when:
    notifier.reportSendResult(summary, message, new EmailSendResult(SENT, [], null))

    then:
    noExceptionThrown()
    1 * eventLogRepository.save({ EventLog it -> it.data.alert == "NOT_POSTED" }) >> { EventLog it -> it }
    0 * eventLogRepository.save({ EventLog it -> it.data.alert == "POSTED" })
  }

  def "a result that cannot be recorded is still posted at once"() {
    given:
    eventLogRepository.save(_) >> { throw new DataAccessResourceFailureException("database is down") }

    when:
    notifier.reportSendResult(summary, message, new EmailSendResult(SENT, [], null))

    then:
    noExceptionThrown()
    1 * notificationService.sendMessage(greenLine, TRADING, INFO)
  }

  def "a UUID email that did not go out is posted amber, since the orders went in emails of their own"() {
    when:
    notifier.reportSendResult(uuidSummary, message, new EmailSendResult(FAILED, [], "ConnectException: Connection refused"))

    then:
    1 * notificationService.sendMessage(
        "🟠 SEB UUID email NOT sent: 2 references\n" +
            "ConnectException: Connection refused\n" +
            "What to do: send the UUID file to SEB by hand. The orders go in emails of their own.",
        TRADING, WARNING)
  }

  def "a UUID email's send attempt and not-built line are recorded amber too"() {
    when:
    notifier.reportSendAttempt(uuidSummary)
    notifier.recordNotBuilt(uuidSummary, "java.lang.IllegalStateException: no file")

    then:
    1 * eventLogRepository.save({ EventLog it -> it.data.alert == "SENDING" && it.data.severity == "WARNING" })
    1 * eventLogRepository.save({ EventLog it -> it.data.alert == "NOT_POSTED" && it.data.severity == "WARNING" })
  }

  private static MessageContent attachment(String name) {
    new MessageContent().tap { it.name = name }
  }

  private static MandrillMessageStatus status(String email, String status, String rejectReason) {
    new MandrillMessageStatus().tap {
      it.email = email
      it.status = status
      it.reject_reason = rejectReason
      it._id = "id-" + email
    }
  }
}
