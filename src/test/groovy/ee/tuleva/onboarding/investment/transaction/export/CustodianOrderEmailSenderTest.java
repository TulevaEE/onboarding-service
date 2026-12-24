package ee.tuleva.onboarding.investment.transaction.export;

import static ee.tuleva.onboarding.investment.transaction.InstrumentType.ETF;
import static ee.tuleva.onboarding.investment.transaction.InstrumentType.FUND;
import static ee.tuleva.onboarding.investment.transaction.OrderType.MOC;
import static ee.tuleva.onboarding.investment.transaction.OrderType.NAV;
import static ee.tuleva.onboarding.investment.transaction.OrderVenue.FT;
import static ee.tuleva.onboarding.investment.transaction.OrderVenue.SEB;
import static ee.tuleva.onboarding.investment.transaction.TransactionType.BUY;
import static ee.tuleva.onboarding.investment.transaction.export.ExportFile.FT_ETF;
import static ee.tuleva.onboarding.investment.transaction.export.ExportFile.SEB_FUND;
import static ee.tuleva.onboarding.investment.transaction.export.ExportFile.UUID_WORKBOOK;
import static ee.tuleva.onboarding.notification.email.EmailSendResult.Outcome.SENT;
import static ee.tuleva.onboarding.notification.email.EmailSendResult.Outcome.UNKNOWN;
import static ee.tuleva.onboarding.tulevafund.TulevaFund.TUK00;
import static ee.tuleva.onboarding.tulevafund.TulevaFund.TUK75;
import static ee.tuleva.onboarding.tulevafund.TulevaFund.TUV100;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.then;
import static org.mockito.BDDMockito.willThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.spy;

import com.microtripit.mandrillapp.lutung.view.MandrillMessage;
import ee.tuleva.onboarding.investment.transaction.InstrumentType;
import ee.tuleva.onboarding.investment.transaction.OrderSender;
import ee.tuleva.onboarding.investment.transaction.OrderType;
import ee.tuleva.onboarding.investment.transaction.OrderVenue;
import ee.tuleva.onboarding.investment.transaction.TransactionBatchRefusedException;
import ee.tuleva.onboarding.investment.transaction.TransactionOrder;
import ee.tuleva.onboarding.notification.email.AtMostOnceEmailSender;
import ee.tuleva.onboarding.notification.email.EmailSendResult;
import ee.tuleva.onboarding.tulevafund.TulevaFund;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.web.server.ResponseStatusException;

@ExtendWith(MockitoExtension.class)
class CustodianOrderEmailSenderTest {

  private static final String FT_KEY = "FT:12,13";
  private static final String SEB_FUND_KEY = "SEB_FUND:12,13";
  private static final String UUID_KEY = "UUID:12,13";
  private static final BigDecimal ONE_ORDERS_AMOUNT = new BigDecimal("1000");
  private static final OrderEmailSummary FT_SUMMARY =
      new OrderEmailSummary(
          FT_KEY, OrderEmail.FT, 1, 0, ONE_ORDERS_AMOUNT, null, SentLine.PER_EMAIL);
  private static final OrderEmailSummary SEB_FUND_SUMMARY =
      new OrderEmailSummary(
          SEB_FUND_KEY, OrderEmail.SEB_FUND, 1, 0, ONE_ORDERS_AMOUNT, null, SentLine.PER_EMAIL);
  private static final OrderEmailSummary UUID_SUMMARY =
      new OrderEmailSummary(
          UUID_KEY, OrderEmail.UUID, 1, 0, ONE_ORDERS_AMOUNT, null, SentLine.PER_EMAIL);
  private static final String FT_SUBJECT = "Tuleva ETF orders 26.11.2026 – MOC";
  private static final String SEB_FUND_SUBJECT = "Tuleva fund orders 26.11.2026";
  private static final String UUID_SUBJECT = "Tehingukorralduste UUID 26.11.2026";

  @Mock private AtMostOnceEmailSender orderEmailTransport;
  @Mock private CustodianOrderEmailNotifier notifier;
  @Mock private CustodianOrderMessageFactory brokenFactory;
  @Mock private OrderEmailLedger ledger;

  private static final long ORDER_SEND_ID = 41L;

  private final CustodianOrderEmailProperties properties = configured(true);
  private final CustodianOrderMessageFactory factory =
      spy(new CustodianOrderMessageFactory(properties));

  @Test
  void prepareSend_recordsOneAttemptPerVenueWithOrders_andTheStepAfterTheCommitSendsEachOnce() {
    var sender =
        new CustodianOrderEmailSender(properties, factory, orderEmailTransport, notifier, ledger);
    var accepted = new EmailSendResult(SENT, List.of(), null);
    given(orderEmailTransport.send(any())).willReturn(accepted);

    var sendTheOrders = sender.prepareSend(ORDER_SEND_ID, ftAndFundDay(MOC));

    then(notifier).should().reportSendAttempt(FT_SUMMARY);
    then(notifier).should().reportSendAttempt(SEB_FUND_SUMMARY);
    then(notifier).should().reportSendAttempt(UUID_SUMMARY);
    then(orderEmailTransport).shouldHaveNoInteractions();

    sendTheOrders.run();

    then(orderEmailTransport).should().send(messageWithSubject(FT_SUBJECT));
    then(orderEmailTransport).should().send(messageWithSubject(SEB_FUND_SUBJECT));
    then(orderEmailTransport).should().send(messageWithSubject(UUID_SUBJECT));
    then(notifier)
        .should()
        .reportSendResult(eq(FT_SUMMARY), messageWithSubject(FT_SUBJECT), eq(accepted));
  }

  @Test
  void prepareSend_aVenueWithoutOrdersGetsNoEmail() {
    var sender =
        new CustodianOrderEmailSender(properties, factory, orderEmailTransport, notifier, ledger);
    var fundsOnly =
        new OrderDay(
            List.of(12L, 13L),
            LocalDate.parse("2026-11-26"),
            DayPackage.firstPackage(Instant.parse("2026-11-26T08:50:00Z")),
            FUND_MANAGER,
            List.of(order(TUK00, BUY, FUND, SEB, MOC)),
            Map.of(SEB_FUND, new byte[] {1, 2}));

    sender.prepareSend(ORDER_SEND_ID, fundsOnly);

    then(notifier).should().reportSendAttempt(SEB_FUND_SUMMARY);
    then(notifier).shouldHaveNoMoreInteractions();
  }

  @Test
  void
      prepareSend_recordsNothingAndSendsNothing_whileTheOrderEmailsAreDisabledOrTheDayHasNoFiles() {
    var disabled = configured(false);
    var inert =
        new CustodianOrderEmailSender(
            disabled,
            new CustodianOrderMessageFactory(disabled),
            orderEmailTransport,
            notifier,
            ledger);
    var sender =
        new CustodianOrderEmailSender(properties, factory, orderEmailTransport, notifier, ledger);
    var noFiles =
        new OrderDay(
            List.of(12L),
            LocalDate.parse("2026-11-26"),
            DayPackage.firstPackage(Instant.parse("2026-11-26T08:50:00Z")),
            FUND_MANAGER,
            List.of(),
            Map.of());

    inert.prepareSend(ORDER_SEND_ID, ftAndFundDay(MOC)).run();
    sender.prepareSend(ORDER_SEND_ID, noFiles).run();

    then(notifier).shouldHaveNoInteractions();
    then(orderEmailTransport).shouldHaveNoInteractions();
  }

  @Test
  void prepareSend_whenEnabled_aVenueWithOrdersButNoRecipients_stopsTheWholeSendBeforeTheCommit() {
    var withoutFtRecipients =
        new CustodianOrderEmailProperties(
            true, List.of("funds@tuleva.ee"), null, null, properties.sebFund(), properties.uuid());
    var sender =
        new CustodianOrderEmailSender(
            withoutFtRecipients,
            new CustodianOrderMessageFactory(withoutFtRecipients),
            orderEmailTransport,
            notifier,
            ledger);

    assertThatThrownBy(() -> sender.prepareSend(ORDER_SEND_ID, ftAndFundDay(MOC)))
        .isInstanceOf(ResponseStatusException.class);
    then(notifier).shouldHaveNoInteractions();
  }

  @Test
  void prepareSend_ftOrdersOfMixedOrderTypes_areRefusedBeforeTheCommit() {
    var sender =
        new CustodianOrderEmailSender(properties, factory, orderEmailTransport, notifier, ledger);
    var mixed =
        new OrderDay(
            List.of(12L, 13L),
            LocalDate.parse("2026-11-26"),
            DayPackage.firstPackage(Instant.parse("2026-11-26T08:50:00Z")),
            FUND_MANAGER,
            List.of(order(TUK75, BUY, ETF, FT, MOC), order(TUV100, BUY, ETF, FT, NAV)),
            Map.of(FT_ETF, new byte[] {5, 6}, UUID_WORKBOOK, new byte[] {7, 8}));

    assertThatThrownBy(() -> sender.prepareSend(ORDER_SEND_ID, mixed))
        .isInstanceOf(TransactionBatchRefusedException.class);
    then(notifier).shouldHaveNoInteractions();
  }

  @Test
  void
      prepareSend_whenAMessageCannotBeBuilt_recordsItAsNotSentWithTheBatches_andPostsItFirstAfterTheCommit() {
    var sender =
        new CustodianOrderEmailSender(
            properties, brokenFactory, orderEmailTransport, notifier, ledger);
    var day = ftOnlyDay();
    given(brokenFactory.create(day, OrderEmail.FT)).willReturn(message(FT_SUBJECT));
    given(brokenFactory.create(day, OrderEmail.UUID))
        .willThrow(new IllegalStateException("the UUID file has no content"));
    given(orderEmailTransport.send(any())).willReturn(new EmailSendResult(SENT, List.of(), null));

    var sendTheOrders = sender.prepareSend(ORDER_SEND_ID, day);

    then(notifier)
        .should()
        .recordNotBuilt(
            UUID_SUMMARY, "java.lang.IllegalStateException: the UUID file has no content");
    then(notifier).should(never()).reportSendAttempt(UUID_SUMMARY);

    sendTheOrders.run();

    var notBuiltPostedBeforeTheSlowSends = inOrder(notifier, orderEmailTransport);
    then(notifier)
        .should(notBuiltPostedBeforeTheSlowSends)
        .postNotBuilt(
            UUID_SUMMARY, "java.lang.IllegalStateException: the UUID file has no content");
    then(orderEmailTransport)
        .should(notBuiltPostedBeforeTheSlowSends)
        .send(messageWithSubject(FT_SUBJECT));
  }

  @Test
  void
      prepareSend_failingToRecordTheAttempt_failsTheBatchTransaction_sinceTheRowIsInTheSameDatabase() {
    var sender =
        new CustodianOrderEmailSender(properties, factory, orderEmailTransport, notifier, ledger);
    willThrow(new DataAccessResourceFailureException("database is down"))
        .given(notifier)
        .reportSendAttempt(FT_SUMMARY);

    assertThatThrownBy(() -> sender.prepareSend(ORDER_SEND_ID, ftOnlyDay()))
        .isInstanceOf(DataAccessResourceFailureException.class);
  }

  @Test
  void theSendStep_reportsAnUnexpectedTransportFailureAsUnknown_sinceTheEmailMayHaveGoneOut() {
    var sender =
        new CustodianOrderEmailSender(properties, factory, orderEmailTransport, notifier, ledger);
    given(orderEmailTransport.send(any())).willThrow(new IllegalStateException("a bug"));

    sender.prepareSend(ORDER_SEND_ID, ftOnlyDay()).run();

    then(notifier)
        .should()
        .reportSendResult(
            eq(FT_SUMMARY),
            messageWithSubject(FT_SUBJECT),
            argThat(result -> result.outcome() == UNKNOWN));
  }

  @Test
  void theSendStep_oneEmailsReportFailing_stillSendsTheNextEmail() {
    var sender =
        new CustodianOrderEmailSender(properties, factory, orderEmailTransport, notifier, ledger);
    given(orderEmailTransport.send(any())).willReturn(new EmailSendResult(SENT, List.of(), null));
    willThrow(new IllegalStateException("a bug in the report"))
        .given(notifier)
        .reportSendResult(eq(FT_SUMMARY), any(), any());

    sender.prepareSend(ORDER_SEND_ID, ftOnlyDay()).run();

    then(orderEmailTransport).should().send(messageWithSubject(UUID_SUBJECT));
  }

  private static final OrderSender FUND_MANAGER =
      new OrderSender("fundmanager@tuleva.ee", "Fund Manager");

  @Test
  void prepareSend_recordsEachEmailAsSendingBeforeTheCommit_andItsOutcomeAfterTheSend() {
    var sender =
        new CustodianOrderEmailSender(properties, factory, orderEmailTransport, notifier, ledger);
    var accepted = new EmailSendResult(SENT, List.of(), null);
    given(orderEmailTransport.send(any())).willReturn(accepted);
    given(
            ledger.recordSending(
                ORDER_SEND_ID, OrderEmail.FT, "The sender's text\n", "fundmanager@tuleva.ee"))
        .willReturn(7L);
    given(ledger.recordSending(ORDER_SEND_ID, OrderEmail.UUID, null, "fundmanager@tuleva.ee"))
        .willReturn(8L);
    var day = ftOnlyDay(Map.of(OrderEmail.FT, "The sender's text\n"));

    var sendTheOrders = sender.prepareSend(ORDER_SEND_ID, day);

    then(ledger)
        .should()
        .recordSending(
            ORDER_SEND_ID, OrderEmail.FT, "The sender's text\n", "fundmanager@tuleva.ee");
    then(ledger).should(never()).recordOutcome(anyLong(), anyInt(), any(), any());

    sendTheOrders.run();

    then(ledger)
        .should()
        .recordOutcome(
            eq(7L),
            eq(1),
            argThat(message -> "The sender's text\nFund Manager\nTuleva".equals(message.getText())),
            eq(accepted));
    then(ledger)
        .should()
        .recordOutcome(eq(8L), eq(1), messageWithSubject(UUID_SUBJECT), eq(accepted));
  }

  @Test
  void prepareSend_anEmailThatCannotBeBuilt_isRecordedAsFailed() {
    var sender =
        new CustodianOrderEmailSender(
            properties, brokenFactory, orderEmailTransport, notifier, ledger);
    var day = ftOnlyDay();
    given(brokenFactory.create(day, OrderEmail.FT)).willReturn(message(FT_SUBJECT));
    given(brokenFactory.create(day, OrderEmail.UUID))
        .willThrow(new IllegalStateException("the UUID file has no content"));

    sender.prepareSend(ORDER_SEND_ID, day);

    then(ledger)
        .should()
        .recordNotBuilt(
            ORDER_SEND_ID,
            OrderEmail.UUID,
            "fundmanager@tuleva.ee",
            "java.lang.IllegalStateException: the UUID file has no content");
  }

  @Test
  void prepareSend_anEmailTextWrittenForAnEmailThePackageDoesNotSend_isRefusedBeforeTheCommit() {
    var sender =
        new CustodianOrderEmailSender(properties, factory, orderEmailTransport, notifier, ledger);

    assertThatThrownBy(
            () -> sender.prepareSend(ORDER_SEND_ID, ftOnlyDay(Map.of(OrderEmail.SEB_FUND, "text"))))
        .isInstanceOf(TransactionBatchRefusedException.class);
    then(ledger).shouldHaveNoInteractions();
    then(notifier).shouldHaveNoInteractions();
  }

  @Test
  void sendAgain_sendsTheOneEmailNowFromTheDaysSender_andRecordsItsOutcomeAgainstTheAttempt() {
    var sender =
        new CustodianOrderEmailSender(properties, factory, orderEmailTransport, notifier, ledger);
    var unknown = new EmailSendResult(UNKNOWN, List.of(), "read timeout");
    given(orderEmailTransport.send(any())).willReturn(unknown);

    sender.sendAgain(ftOnlyDay(), OrderEmail.FT, 7L, 2);

    then(orderEmailTransport).should().send(messageWithSubject(FT_SUBJECT));
    then(orderEmailTransport).shouldHaveNoMoreInteractions();
    then(notifier).should().reportSendAttempt(FT_SUMMARY);
    then(ledger).should().recordOutcome(eq(7L), eq(2), messageWithSubject(FT_SUBJECT), eq(unknown));
  }

  @Test
  void theFirstSendOfADashboardPackage_leavesEachEmailsSentLineToTheDashboard() {
    var sender =
        new CustodianOrderEmailSender(properties, factory, orderEmailTransport, notifier, ledger);

    sender.prepareSend(ORDER_SEND_ID, dashboardFtOnlyDay());

    then(notifier)
        .should()
        .reportSendAttempt(
            argThat(
                summary ->
                    summary.email() == OrderEmail.FT
                        && summary.sentLine() == SentLine.PER_PACKAGE_BY_THE_DASHBOARD));
  }

  @Test
  void sendAgainOfADashboardEmail_postsItsOwnSentLine_sinceTheDashboardPostsOnlyThePackages() {
    var sender =
        new CustodianOrderEmailSender(properties, factory, orderEmailTransport, notifier, ledger);
    var accepted = new EmailSendResult(SENT, List.of(), null);
    given(orderEmailTransport.send(any())).willReturn(accepted);

    sender.sendAgain(dashboardFtOnlyDay(), OrderEmail.FT, 7L, 2);

    then(notifier)
        .should()
        .reportSendResult(
            argThat(summary -> summary.sentLine() == SentLine.PER_EMAIL), any(), eq(accepted));
  }

  @Test
  void sendAgain_anEmailThatCannotBeBuilt_isRecordedAsFailedWithoutSending() {
    var sender =
        new CustodianOrderEmailSender(
            properties, brokenFactory, orderEmailTransport, notifier, ledger);
    var day = ftOnlyDay();
    given(brokenFactory.create(day, OrderEmail.FT)).willThrow(new IllegalStateException("broken"));

    sender.sendAgain(day, OrderEmail.FT, 7L, 2);

    then(orderEmailTransport).shouldHaveNoInteractions();
    then(ledger)
        .should()
        .recordOutcome(
            eq(7L),
            eq(2),
            any(),
            argThat(result -> result.outcome() == EmailSendResult.Outcome.FAILED));
  }

  @Test
  void requireSending_whileTheOrderEmailsAreDisabled_isUnavailable() {
    var disabled = configured(false);
    var inert =
        new CustodianOrderEmailSender(
            disabled,
            new CustodianOrderMessageFactory(disabled),
            orderEmailTransport,
            notifier,
            ledger);

    assertThatThrownBy(inert::requireSending)
        .isInstanceOfSatisfying(
            ResponseStatusException.class,
            exception ->
                org.assertj.core.api.Assertions.assertThat(exception.getStatusCode())
                    .isEqualTo(org.springframework.http.HttpStatus.SERVICE_UNAVAILABLE));
  }

  @Test
  void sendFilesTo_sendsTheEmailsConfirmedFileToTheSenderAlone() {
    var sender =
        new CustodianOrderEmailSender(properties, factory, orderEmailTransport, notifier, ledger);
    var accepted = new EmailSendResult(SENT, List.of(), null);
    given(orderEmailTransport.send(any())).willReturn(accepted);

    var result = sender.sendFilesToTheSender(ftOnlyDay(), OrderEmail.FT);

    org.assertj.core.api.Assertions.assertThat(result).isEqualTo(accepted);
    then(orderEmailTransport)
        .should()
        .send(
            argThat(
                message ->
                    message.getTo().size() == 1
                        && message.getTo().getFirst().getEmail().equals("fundmanager@tuleva.ee")));
    then(ledger).shouldHaveNoInteractions();
  }

  private static CustodianOrderEmailProperties configured(boolean enabled) {
    return new CustodianOrderEmailProperties(
        enabled,
        List.of("funds@tuleva.ee"),
        new CustodianOrderEmailProperties.Venue(List.of("desk@ft.example"), List.of(), null, null),
        null,
        new CustodianOrderEmailProperties.Venue(
            List.of("funds@seb.example"),
            List.of(),
            "Tuleva fund orders {date}",
            "Please find attached Tuleva fund orders. Please confirm the receipt."),
        new CustodianOrderEmailProperties.Venue(
            List.of("custody@seb.example"), List.of(), null, null));
  }

  private static OrderDay ftAndFundDay(OrderType ftOrderType) {
    return new OrderDay(
        List.of(12L, 13L),
        LocalDate.parse("2026-11-26"),
        DayPackage.firstPackage(Instant.parse("2026-11-26T08:50:00Z")),
        FUND_MANAGER,
        List.of(order(TUK75, BUY, ETF, FT, ftOrderType), order(TUK00, BUY, FUND, SEB, MOC)),
        Map.of(
            FT_ETF, new byte[] {5, 6},
            SEB_FUND, new byte[] {1, 2},
            UUID_WORKBOOK, new byte[] {7, 8}));
  }

  private static OrderDay ftOnlyDay() {
    return ftOnlyDay(Map.of());
  }

  private static OrderDay dashboardFtOnlyDay() {
    var day = ftOnlyDay();
    return new OrderDay(
        day.batchIds(),
        day.tradeDate(),
        new DayPackage(day.dayPackage().stamp(), 3L, Map.of()),
        day.sender(),
        day.orders(),
        day.brokerFiles());
  }

  private static OrderDay ftOnlyDay(Map<OrderEmail, String> emailTexts) {
    return new OrderDay(
        List.of(12L, 13L),
        LocalDate.parse("2026-11-26"),
        new DayPackage(
            FileStamp.firstPackage(Instant.parse("2026-11-26T08:50:00Z")), null, emailTexts),
        FUND_MANAGER,
        List.of(order(TUK75, BUY, ETF, FT, MOC)),
        Map.of(FT_ETF, new byte[] {5, 6}, UUID_WORKBOOK, new byte[] {7, 8}));
  }

  private static TransactionOrder order(
      TulevaFund fund,
      ee.tuleva.onboarding.investment.transaction.TransactionType side,
      InstrumentType instrumentType,
      OrderVenue venue,
      OrderType orderType) {
    return TransactionOrder.builder()
        .fund(fund)
        .instrumentIsin("IE00TEST0001")
        .transactionType(side)
        .instrumentType(instrumentType)
        .orderVenue(venue)
        .orderType(orderType)
        .orderAmount(new BigDecimal("1000"))
        .orderUuid(UUID.randomUUID())
        .expectedSettlementDate(LocalDate.parse("2026-11-28"))
        .build();
  }

  private static MandrillMessage message(String subject) {
    var message = new MandrillMessage();
    message.setSubject(subject);
    return message;
  }

  private static MandrillMessage messageWithSubject(String subject) {
    return argThat(message -> message.getSubject().equals(subject));
  }
}
