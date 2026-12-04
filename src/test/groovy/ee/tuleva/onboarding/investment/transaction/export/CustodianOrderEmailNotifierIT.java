package ee.tuleva.onboarding.investment.transaction.export;

import static ee.tuleva.onboarding.notification.OperationsNotificationService.Channel.TRADING;
import static ee.tuleva.onboarding.notification.OperationsNotificationService.Severity.ERROR;
import static ee.tuleva.onboarding.notification.OperationsNotificationService.Severity.INFO;
import static ee.tuleva.onboarding.notification.email.EmailSendResult.Outcome.FAILED;
import static ee.tuleva.onboarding.notification.email.EmailSendResult.Outcome.SENT;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.startsWith;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.inOrder;
import static org.mockito.BDDMockito.then;
import static org.mockito.BDDMockito.willAnswer;
import static org.mockito.BDDMockito.willThrow;
import static org.mockito.Mockito.times;
import static org.springframework.transaction.annotation.Propagation.NOT_SUPPORTED;

import ee.tuleva.onboarding.event.EventLog;
import ee.tuleva.onboarding.event.EventLogRepository;
import ee.tuleva.onboarding.investment.transaction.InstrumentType;
import ee.tuleva.onboarding.investment.transaction.OrderSender;
import ee.tuleva.onboarding.investment.transaction.OrderVenue;
import ee.tuleva.onboarding.investment.transaction.TransactionOrder;
import ee.tuleva.onboarding.investment.transaction.TransactionType;
import ee.tuleva.onboarding.notification.OperationsNotificationService;
import ee.tuleva.onboarding.notification.email.AtMostOnceEmailSender;
import ee.tuleva.onboarding.notification.email.EmailSendResult;
import ee.tuleva.onboarding.tulevafund.TulevaFund;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.client.RestClientException;

@DataJpaTest
@Transactional(propagation = NOT_SUPPORTED)
@Import({
  CustodianOrderEmailSender.class,
  CustodianOrderMessageFactory.class,
  CustodianOrderEmailNotifier.class,
  CustodianOrderEmailAlerter.class,
  OrderEmailAlertRows.class,
  CustodianOrderEmailNotifierIT.OrderEmailSettings.class
})
class CustodianOrderEmailNotifierIT {

  private static final String EMAIL_KEY = "SEB_FUND:42";
  private static final Instant SENT_AT = Instant.parse("2026-01-15T10:00:00Z");
  private static final OrderDay THE_DAY =
      new OrderDay(
          List.of(42L),
          LocalDate.parse("2026-01-15"),
          DayPackage.firstPackage(SENT_AT),
          new OrderSender("fundmanager@tuleva.ee", "Fund Manager"),
          List.of(
              TransactionOrder.builder()
                  .fund(TulevaFund.TUK00)
                  .instrumentIsin("IE00TEST0001")
                  .instrumentType(InstrumentType.FUND)
                  .transactionType(TransactionType.BUY)
                  .orderVenue(OrderVenue.SEB)
                  .orderAmount(new BigDecimal("1000"))
                  .build()),
          Map.of(ExportFile.SEB_FUND, new byte[] {1, 2}));
  private static final String ORDERS_NOT_SENT =
      """
      🔴 SEB index fund email NOT sent: 1 order, EUR 1,000.00
      ConnectException: Connection refused
      What to do: fix the cause, then send the file by hand.""";
  private static final String RESULT_UNKNOWN_POSTED_LATE =
      """
      🔴 SEB index fund email result UNKNOWN: 1 order, EUR 1,000.00 \
      (at 15.01.2026 12:00)
      No send result was recorded: the service may have stopped while sending.
      What to do: the email may have gone out. Before sending again, ask the desk \
      whether the orders arrived: a missing Cc copy doesn't show that.""";
  private static final String ORDERS_NOT_BUILT =
      """
      🔴 SEB index fund email NOT sent: 1 order, EUR 1,000.00
      The email could not be built: java.lang.IllegalStateException: an export has no file name
      What to do: fix the cause, then send the file by hand.""";
  private static final Instant FOUR_MINUTES_LATER = SENT_AT.plus(Duration.ofMinutes(4));
  private static final Instant PAST_FIVE_MINUTES =
      SENT_AT.plus(Duration.ofMinutes(5)).plusSeconds(1);

  @Autowired CustodianOrderEmailSender sender;
  @Autowired CustodianOrderEmailNotifier notifier;
  @Autowired OrderEmailAlertRows alertRows;
  @MockitoSpyBean CustodianOrderMessageFactory messageFactory;
  private final AtomicReference<Runnable> sendTheOrders = new AtomicReference<>();
  @Autowired CustodianOrderEmailAlerter alerter;
  @Autowired EventLogRepository eventLogRepository;
  @Autowired PlatformTransactionManager transactionManager;

  @MockitoBean AtMostOnceEmailSender orderEmailTransport;
  @MockitoBean OperationsNotificationService notificationService;
  @MockitoBean Clock clock;
  @MockitoBean OrderEmailLedger ledger;

  @TestConfiguration
  static class OrderEmailSettings {
    @Bean
    CustodianOrderEmailProperties custodianOrderEmailProperties() {
      return new CustodianOrderEmailProperties(
          true,
          List.of(),
          null,
          null,
          new CustodianOrderEmailProperties.Venue(
              List.of("desk@example.com"),
              List.of(),
              "TUV100 ostu-/müügikorraldused {date}",
              "Please find attached Tuleva fund orders. Please confirm the receipt."),
          null);
    }
  }

  @BeforeEach
  void setUp() {
    eventLogRepository.deleteAll();
    given(clock.instant()).willReturn(SENT_AT);
  }

  @AfterEach
  void cleanUp() {
    eventLogRepository.deleteAll();
  }

  @Test
  void aFailedSendIsPostedAtOnce_andTheRunHasNothingLeftToPost() {
    given(orderEmailTransport.send(any()))
        .willReturn(new EmailSendResult(FAILED, List.of(), "ConnectException: Connection refused"));

    sendAfterTheBatchCommits();

    then(notificationService).should().sendMessage(ORDERS_NOT_SENT, TRADING, ERROR);
    assertThat(eventLogRepository.findAll())
        .singleElement()
        .satisfies(sendResult(SENT_AT, "POSTED"));

    runAt(SENT_AT.plus(Duration.ofMinutes(3)));

    then(notificationService).shouldHaveNoMoreInteractions();
  }

  @Test
  void aFailedSendWhoseDirectPostFailsIsPostedOnceByTheRunAfterTwoMinutes_andNotEmailedAgain() {
    given(orderEmailTransport.send(any()))
        .willReturn(new EmailSendResult(FAILED, List.of(), "ConnectException: Connection refused"));
    willThrow(new RestClientException("Slack is down"))
        .willDoNothing()
        .given(notificationService)
        .sendMessage(ORDERS_NOT_SENT, TRADING, ERROR);

    sendAfterTheBatchCommits();
    runAt(SENT_AT.plus(Duration.ofMinutes(1)));

    then(notificationService).should().sendMessage(ORDERS_NOT_SENT, TRADING, ERROR);
    assertThat(eventLogRepository.findAll())
        .singleElement()
        .satisfies(sendResult(SENT_AT, "NOT_POSTED"));

    runAt(SENT_AT.plus(Duration.ofMinutes(3)));
    runAt(SENT_AT.plus(Duration.ofMinutes(4)));

    then(notificationService).should(times(2)).sendMessage(ORDERS_NOT_SENT, TRADING, ERROR);
    then(notificationService).shouldHaveNoMoreInteractions();
    then(orderEmailTransport).should().send(any());
    then(orderEmailTransport).shouldHaveNoMoreInteractions();
    assertThat(eventLogRepository.findAll())
        .singleElement()
        .satisfies(sendResult(SENT_AT, "POSTED"));
  }

  @Test
  void aBatchTheServiceStopsAfterCommittingIsPostedAsUnknownOnce_afterFiveMinutes() {
    new TransactionTemplate(transactionManager).executeWithoutResult(status -> prepareTheSend());

    runAt(FOUR_MINUTES_LATER);
    then(notificationService).shouldHaveNoInteractions();

    runAt(PAST_FIVE_MINUTES);
    runAt(PAST_FIVE_MINUTES.plus(Duration.ofMinutes(1)));

    then(notificationService).should().sendMessage(RESULT_UNKNOWN_POSTED_LATE, TRADING, ERROR);
    then(notificationService).shouldHaveNoMoreInteractions();
    then(orderEmailTransport).shouldHaveNoInteractions();
    assertThat(eventLogRepository.findAll())
        .singleElement()
        .satisfies(row -> assertThat(row.getData()).containsEntry("alert", "POSTED"));
  }

  @Test
  void aSendTheServiceStopsDuringIsPostedAsUnknownOnce_andNotEmailedAgain() {
    given(orderEmailTransport.send(any())).willThrow(new ServiceStopped());

    assertThatThrownBy(this::sendAfterTheBatchCommits).isInstanceOf(ServiceStopped.class);

    runAt(FOUR_MINUTES_LATER);
    then(notificationService).shouldHaveNoInteractions();

    runAt(PAST_FIVE_MINUTES);
    runAt(PAST_FIVE_MINUTES.plus(Duration.ofMinutes(1)));

    then(notificationService).should().sendMessage(RESULT_UNKNOWN_POSTED_LATE, TRADING, ERROR);
    then(notificationService).shouldHaveNoMoreInteractions();
    then(orderEmailTransport).should().send(any());
    then(orderEmailTransport).shouldHaveNoMoreInteractions();
  }

  @Test
  void aNormalSendLeavesNoUnknownPost() {
    given(orderEmailTransport.send(any())).willReturn(new EmailSendResult(SENT, List.of(), null));

    sendAfterTheBatchCommits();
    runAt(PAST_FIVE_MINUTES);
    runAt(SENT_AT.plus(Duration.ofHours(1)));

    then(notificationService)
        .should()
        .sendMessage(
            startsWith("✅ SEB index fund email sent: 1 order, EUR 1,000.00"),
            eq(TRADING),
            eq(INFO));
    then(notificationService).shouldHaveNoMoreInteractions();
    assertThat(eventLogRepository.findAll())
        .singleElement()
        .satisfies(row -> assertThat(row.getData()).containsEntry("alert", "POSTED"));
  }

  @Test
  void theSendAttemptCommitsWithTheBatch_andRollsBackWithIt() {
    new TransactionTemplate(transactionManager)
        .executeWithoutResult(
            status -> {
              prepareTheSend();
              status.setRollbackOnly();
            });

    assertThat(eventLogRepository.findAll()).isEmpty();

    new TransactionTemplate(transactionManager).executeWithoutResult(status -> prepareTheSend());

    assertThat(eventLogRepository.findAll())
        .singleElement()
        .satisfies(row -> assertThat(row.getData()).containsEntry("alert", "SENDING"));
  }

  @Test
  void aRealResultRecordedAfterTheRunReadTheAttemptIsNotOverwritten_andNoUnknownIsPosted() {
    new TransactionTemplate(transactionManager).executeWithoutResult(status -> prepareTheSend());
    var attemptTheRunRead = eventLogRepository.findAll().iterator().next();
    given(orderEmailTransport.send(any()))
        .willReturn(new EmailSendResult(FAILED, List.of(), "ConnectException: Connection refused"));
    given(clock.instant()).willReturn(PAST_FIVE_MINUTES);
    sendTheOrders.get().run();

    var posted =
        alertRows.postIfStillDue(
            attemptTheRunRead,
            PAST_FIVE_MINUTES,
            row -> notificationService.sendMessage("stale UNKNOWN", TRADING, ERROR));

    assertThat(posted).isFalse();
    then(notificationService).should().sendMessage(ORDERS_NOT_SENT, TRADING, ERROR);
    then(notificationService).shouldHaveNoMoreInteractions();
    assertThat(eventLogRepository.findAll())
        .singleElement()
        .satisfies(row -> assertThat(row.getData()).containsEntry("text", ORDERS_NOT_SENT));
  }

  @Test
  void aRealResultArrivingWhileTheRunPostsTheUnknownReplacesItsClaim_andTheClaimsMarkDoesNothing() {
    new TransactionTemplate(transactionManager).executeWithoutResult(status -> prepareTheSend());
    given(orderEmailTransport.send(any()))
        .willReturn(new EmailSendResult(FAILED, List.of(), "ConnectException: Connection refused"));
    willAnswer(
            invocation -> {
              sendTheOrders.get().run();
              return null;
            })
        .given(notificationService)
        .sendMessage(RESULT_UNKNOWN_POSTED_LATE, TRADING, ERROR);

    runAt(PAST_FIVE_MINUTES);

    var slack = inOrder(notificationService);
    then(notificationService).should(slack).sendMessage(RESULT_UNKNOWN_POSTED_LATE, TRADING, ERROR);
    then(notificationService).should(slack).sendMessage(ORDERS_NOT_SENT, TRADING, ERROR);
    assertThat(eventLogRepository.findAll())
        .singleElement()
        .satisfies(
            row ->
                assertThat(row.getData())
                    .isEqualTo(
                        Map.of("text", ORDERS_NOT_SENT, "severity", "ERROR", "alert", "POSTED")));
  }

  @Test
  void aRealResultArrivingAfterTheUnknownWasPostedGetsARowOfItsOwn_andIsPostedToo() {
    new TransactionTemplate(transactionManager).executeWithoutResult(status -> prepareTheSend());
    given(orderEmailTransport.send(any()))
        .willReturn(new EmailSendResult(FAILED, List.of(), "ConnectException: Connection refused"));

    runAt(PAST_FIVE_MINUTES);
    sendTheOrders.get().run();

    var slack = inOrder(notificationService);
    then(notificationService).should(slack).sendMessage(RESULT_UNKNOWN_POSTED_LATE, TRADING, ERROR);
    then(notificationService).should(slack).sendMessage(ORDERS_NOT_SENT, TRADING, ERROR);
    assertThat(eventLogRepository.findAll())
        .extracting(
            row -> row.getData().get("alert"),
            row -> ((String) row.getData().get("text")).lines().findFirst().orElseThrow())
        .containsExactlyInAnyOrder(
            tuple("POSTED", "🔴 SEB index fund email result UNKNOWN: 1 order, EUR 1,000.00"),
            tuple("POSTED", "🔴 SEB index fund email NOT sent: 1 order, EUR 1,000.00"));
  }

  @Test
  void anOrderEmailThatCannotBeBuiltLeavesNoAttempt_andIsPostedAsNotSentAfterTheCommit() {
    willThrow(new IllegalStateException("an export has no file name"))
        .given(messageFactory)
        .create(any(), any());

    sendAfterTheBatchCommits();

    then(orderEmailTransport).shouldHaveNoInteractions();
    then(notificationService).should().sendMessage(ORDERS_NOT_BUILT, TRADING, ERROR);
    then(notificationService).shouldHaveNoMoreInteractions();
    assertThat(eventLogRepository.findAll())
        .singleElement()
        .satisfies(row -> assertThat(row.getData()).containsEntry("alert", "POSTED"));
  }

  @Test
  void
      anOrderEmailThatCannotBeBuiltIsRecordedAsNotSentWithTheBatch_soTheRunPostsItIfTheServiceStopsBeforeTheCommitCallback() {
    willThrow(new IllegalStateException("an export has no file name"))
        .given(messageFactory)
        .create(any(), any());

    new TransactionTemplate(transactionManager).executeWithoutResult(status -> prepareTheSend());

    runAt(SENT_AT.plus(Duration.ofMinutes(1)));
    then(notificationService).shouldHaveNoInteractions();

    runAt(SENT_AT.plus(Duration.ofMinutes(2)).plusSeconds(1));
    runAt(SENT_AT.plus(Duration.ofMinutes(3)));

    then(notificationService).should().sendMessage(ORDERS_NOT_BUILT, TRADING, ERROR);
    then(notificationService).shouldHaveNoMoreInteractions();
    then(orderEmailTransport).shouldHaveNoInteractions();
    assertThat(eventLogRepository.findAll())
        .singleElement()
        .satisfies(
            row ->
                assertThat(row.getData())
                    .isEqualTo(
                        Map.of("text", ORDERS_NOT_BUILT, "severity", "ERROR", "alert", "POSTED")));
  }

  @Test
  void theResultGoesOnTheLatestRowOfTheBatch_evenWithAnOlderOneThere() {
    eventLogRepository.save(
        EventLog.builder()
            .type("TRADE_ORDER_EMAIL_SEND_RESULT")
            .principal(EMAIL_KEY)
            .timestamp(SENT_AT.minus(Duration.ofDays(1)))
            .data(
                Map.of(
                    "text",
                    "an older send of this batch",
                    "severity",
                    "ERROR",
                    "alert",
                    "GIVEN_UP"))
            .build());
    given(orderEmailTransport.send(any()))
        .willReturn(new EmailSendResult(FAILED, List.of(), "ConnectException: Connection refused"));

    sendAfterTheBatchCommits();

    then(notificationService).should().sendMessage(ORDERS_NOT_SENT, TRADING, ERROR);
    assertThat(eventLogRepository.findAll())
        .extracting(row -> row.getData().get("alert"))
        .containsExactlyInAnyOrder("GIVEN_UP", "POSTED");
  }

  static class ServiceStopped extends Error {}

  private void sendAfterTheBatchCommits() {
    new TransactionTemplate(transactionManager)
        .executeWithoutResult(
            status -> {
              prepareTheSend();
              TransactionSynchronizationManager.registerSynchronization(
                  new TransactionSynchronization() {
                    @Override
                    public void afterCommit() {
                      sendTheOrders.get().run();
                    }
                  });
            });
  }

  private void prepareTheSend() {
    sendTheOrders.set(sender.prepareSend(41L, THE_DAY));
  }

  private void runAt(Instant now) {
    given(clock.instant()).willReturn(now);
    alerter.postAlertsNotYetPosted();
  }

  private static Consumer<EventLog> sendResult(Instant at, String alert) {
    return row -> {
      assertThat(row.getType()).isEqualTo("TRADE_ORDER_EMAIL_SEND_RESULT");
      assertThat(row.getPrincipal()).isEqualTo(EMAIL_KEY);
      assertThat(row.getTimestamp()).isEqualTo(at);
      assertThat(row.getData())
          .isEqualTo(Map.of("text", ORDERS_NOT_SENT, "severity", "ERROR", "alert", alert));
    };
  }
}
