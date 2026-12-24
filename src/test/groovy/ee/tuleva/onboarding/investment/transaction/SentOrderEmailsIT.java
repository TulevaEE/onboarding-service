package ee.tuleva.onboarding.investment.transaction;

import static ee.tuleva.onboarding.investment.transaction.InstrumentType.ETF;
import static ee.tuleva.onboarding.investment.transaction.OrderVenue.FT;
import static ee.tuleva.onboarding.investment.transaction.TransactionType.BUY;
import static ee.tuleva.onboarding.investment.transaction.export.OrderEmailStatus.FAILED;
import static ee.tuleva.onboarding.investment.transaction.export.OrderEmailStatus.MANUAL;
import static ee.tuleva.onboarding.investment.transaction.export.OrderEmailStatus.SENT;
import static ee.tuleva.onboarding.notification.OperationsNotificationService.Channel.TRADING;
import static ee.tuleva.onboarding.notification.OperationsNotificationService.Severity.INFO;
import static ee.tuleva.onboarding.tulevafund.TulevaFund.TUK75;
import static java.util.concurrent.TimeUnit.SECONDS;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.then;
import static org.mockito.Mockito.times;
import static org.springframework.http.HttpStatus.CONFLICT;
import static org.springframework.http.HttpStatus.FORBIDDEN;
import static org.springframework.transaction.annotation.Propagation.NOT_SUPPORTED;

import com.microtripit.mandrillapp.lutung.view.MandrillMessage;
import ee.tuleva.onboarding.investment.transaction.Actor.StatementOperator;
import ee.tuleva.onboarding.investment.transaction.export.CustodianOrderEmailProperties;
import ee.tuleva.onboarding.investment.transaction.export.DayFilesFingerprint;
import ee.tuleva.onboarding.investment.transaction.export.ExportFile;
import ee.tuleva.onboarding.investment.transaction.export.OrderEmail;
import ee.tuleva.onboarding.investment.transaction.export.OrderEmailLedger;
import ee.tuleva.onboarding.investment.transaction.export.OrderEmailSendingConfiguration;
import ee.tuleva.onboarding.investment.transaction.export.OrderEmailState;
import ee.tuleva.onboarding.notification.OperationsNotificationService;
import ee.tuleva.onboarding.notification.email.AtMostOnceEmailSender;
import ee.tuleva.onboarding.notification.email.EmailSendResult;
import ee.tuleva.onboarding.notification.email.EmailSendResult.Outcome;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@DataJpaTest
@Transactional(propagation = NOT_SUPPORTED)
@Import({
  SentOrderEmails.class,
  OrderSends.class,
  OrderEmailSendingConfiguration.class,
  BatchConfirmations.class,
  TwoConfirmationsRule.class,
  AdminTokenAuthenticator.class,
  SentOrderEmailsIT.Settings.class
})
class SentOrderEmailsIT {

  private static final Instant FILES_MADE_AT = Instant.parse("2026-11-02T08:58:00Z");
  private static final Instant NOW = Instant.parse("2026-11-02T10:00:00Z");
  private static final StatementOperator SUBSTITUTE =
      new StatementOperator("staff3@tuleva.ee", "Substitute", "statement-9");
  private static final StatementOperator FIRST_CONFIRMER =
      new StatementOperator("staff2@tuleva.ee", "Portfolio Manager", "statement-8");

  @TestConfiguration
  static class Settings {

    @Bean
    Clock clock() {
      return Clock.fixed(NOW, ZoneOffset.UTC);
    }

    @Bean
    AdminTokenProperties adminTokenProperties() {
      return new AdminTokenProperties("shared-token", "ops-token", Map.of());
    }

    @Bean
    OrderSendAccess orderSendAccess() {
      return operator -> Optional.empty();
    }

    @Bean
    CustodianOrderEmailProperties custodianOrderEmailProperties() {
      return new CustodianOrderEmailProperties(
          true,
          List.of("funds@tuleva.ee"),
          new CustodianOrderEmailProperties.Venue(
              List.of("desk@ft.example"), List.of(), null, null),
          null,
          null,
          new CustodianOrderEmailProperties.Venue(
              List.of("custody@seb.example"), List.of(), null, null));
    }
  }

  @Autowired private SentOrderEmails sentOrderEmails;
  @Autowired private OrderSends orderSends;
  @Autowired private OrderEmailLedger ledger;
  @Autowired private TransactionBatchRepository batchRepository;
  @Autowired private TransactionOrderRepository orderRepository;
  @Autowired private TransactionAuditEventRepository auditEventRepository;
  @Autowired private JdbcClient jdbcClient;

  @MockitoBean private AtMostOnceEmailSender transport;
  @MockitoBean private PreTradeCheckGate preTradeCheckGate;
  @MockitoBean private OperationsNotificationService notificationService;

  private Long batchId;
  private long ftEmailId;
  private long uuidEmailId;

  @BeforeEach
  void aDashboardSendWhoseFtEmailFailed() {
    byte[] ftFile = ftWorkbook();
    TransactionBatch batch =
        batchRepository.save(
            TransactionBatch.builder()
                .fund(TUK75)
                .createdBy("operator-1")
                .status(BatchStatus.SENT)
                .metadata(
                    Map.of(
                        ExportFile.FT_ETF.metadataKey(),
                        Base64.getEncoder().encodeToString(ftFile),
                        ExportFile.UUID_WORKBOOK.metadataKey(),
                        Base64.getEncoder().encodeToString(new byte[] {7, 8})))
                .build());
    batchId = batch.getId();
    orderRepository.save(
        TransactionOrder.builder()
            .batch(batch)
            .fund(TUK75)
            .instrumentIsin("IE00FT0000A1")
            .transactionType(BUY)
            .instrumentType(ETF)
            .orderVenue(FT)
            .orderType(OrderType.MOC)
            .orderStatus(OrderStatus.SENT)
            .orderAmount(new BigDecimal("1000.00"))
            .orderQuantity(new BigDecimal("10"))
            .orderUuid(UUID.randomUUID())
            .build());
    long orderSendId =
        orderSends.record(
            new OrderSend(
                LocalDate.parse("2026-11-02"),
                FILES_MADE_AT,
                2,
                DayFilesFingerprint.of(Map.of(ExportFile.FT_ETF, ftFile)).value(),
                new OrderSender("staff1@tuleva.ee", "Fund Manager"),
                List.of(batchId),
                new DashboardPackage("package-17", 3L, "staff2@tuleva.ee", "statement-1"),
                FILES_MADE_AT));
    ftEmailId = emailOfTheSend(orderSendId, OrderEmail.FT, "FAILED");
    uuidEmailId = emailOfTheSend(orderSendId, OrderEmail.UUID, "SENT");
  }

  private long emailOfTheSend(long orderSendId, OrderEmail email, String status) {
    jdbcClient
        .sql(
            "INSERT INTO investment_order_email (order_send_id, email_kind, status, status_at,"
                + " status_by, attempt, version) VALUES (:send, :kind, :status, :at,"
                + " 'staff1@tuleva.ee', 1, 0)")
        .param("send", orderSendId)
        .param("kind", email.name())
        .param("status", status)
        .param("at", java.sql.Timestamp.from(FILES_MADE_AT))
        .update();
    return jdbcClient
        .sql(
            "SELECT id FROM investment_order_email WHERE order_send_id = :send AND email_kind = :kind")
        .param("send", orderSendId)
        .param("kind", email.name())
        .query((row, rowNumber) -> row.getLong("id"))
        .single();
  }

  @AfterEach
  void cleanUp() {
    jdbcClient.sql("DELETE FROM investment_order_email_recipient").update();
    jdbcClient.sql("DELETE FROM investment_order_email").update();
    jdbcClient.sql("DELETE FROM investment_order_send_batch").update();
    jdbcClient.sql("DELETE FROM investment_order_send").update();
    jdbcClient.sql("DELETE FROM event_log WHERE type = 'TRADE_ORDER_EMAIL_SEND_RESULT'").update();
    auditEventRepository.deleteAll();
    orderRepository.deleteAll();
    batchRepository.deleteAll();
  }

  @Test
  void aFailedEmailIsSentAgainWithItsConfirmedFile_fromThePersonWhoAsked() {
    given(transport.send(any())).willReturn(new EmailSendResult(Outcome.SENT, List.of(), null));

    var response = sentOrderEmails.sendAgain(ftEmailId, null, SUBSTITUTE);

    assertThat(response)
        .extracting(
            OrderEmailResponse::status, OrderEmailResponse::attempt, OrderEmailResponse::statusBy)
        .containsExactly("SENT", 2, "staff3@tuleva.ee");
    then(transport)
        .should()
        .send(
            argThat(
                message ->
                    message.getFromEmail().equals("staff3@tuleva.ee")
                        && message.getFromName().equals("Substitute")
                        && message
                            .getAttachments()
                            .getFirst()
                            .getName()
                            .equals("FT_ETF_orders_02112026_2.xlsx")));
    assertThat(auditEventRepository.findByBatchIdAndEventType(batchId, "ORDER_EMAIL_SENT_AGAIN"))
        .singleElement()
        .satisfies(
            event -> {
              assertThat(event.getActor()).isEqualTo("staff3@tuleva.ee");
              assertThat(event.getPayload())
                  .containsEntry("orderEmailId", (int) ftEmailId)
                  .containsEntry("attempt", 2)
                  .containsEntry("operatorStatementId", "statement-9");
            });
  }

  @Test
  void aDashboardEmailSentAgain_postsItsOwnSentLineOnce_sinceTheDashboardPostsOnlyThePackages() {
    given(transport.send(any())).willReturn(new EmailSendResult(Outcome.SENT, List.of(), null));

    sentOrderEmails.sendAgain(ftEmailId, null, SUBSTITUTE);

    then(notificationService)
        .should(times(1))
        .sendMessage(argThat(text -> text.startsWith("✅ FT email sent:")), eq(TRADING), eq(INFO));
  }

  @Test
  void anEmailWithTheSendersOwnText_isSentAgainWithThatText_signedByThePersonWhoAsked() {
    jdbcClient
        .sql("UPDATE investment_order_email SET text_override = :text WHERE id = :id")
        .param("text", "Hello,\n\nThe orders are attached.\n\nKind regards,\n")
        .param("id", ftEmailId)
        .update();
    given(transport.send(any())).willReturn(new EmailSendResult(Outcome.SENT, List.of(), null));

    sentOrderEmails.sendAgain(ftEmailId, null, SUBSTITUTE);

    then(transport)
        .should()
        .send(
            argThat(
                message ->
                    message
                        .getText()
                        .equals(
                            "Hello,\n\nThe orders are attached.\n\nKind regards,\n"
                                + "Substitute\nTuleva")));
  }

  @Test
  void twoConcurrentSendAgainsOfOneEmail_sendItOnce() throws Exception {
    var sending = new CountDownLatch(1);
    var release = new CountDownLatch(1);
    given(transport.send(any()))
        .willAnswer(
            invocation -> {
              sending.countDown();
              release.await(10, SECONDS);
              return new EmailSendResult(Outcome.SENT, List.of(), null);
            });

    try (var threads = Executors.newFixedThreadPool(2)) {
      var first = threads.submit(() -> sentOrderEmails.sendAgain(ftEmailId, null, SUBSTITUTE));
      assertThat(sending.await(10, SECONDS)).isTrue();
      var second = threads.submit(() -> sentOrderEmails.sendAgain(ftEmailId, null, SUBSTITUTE));
      assertThatThrownBy(second::get)
          .hasCauseInstanceOf(ResponseStatusException.class)
          .satisfies(
              thrown ->
                  assertThat(((ResponseStatusException) thrown.getCause()).getStatusCode())
                      .isEqualTo(CONFLICT));
      release.countDown();
      assertThat(first.get().status()).isEqualTo("SENT");
    }
    then(transport).should(times(1)).send(any());
  }

  @Test
  void theFirstConfirmerDoesNotSendAgain() {
    assertRefused(() -> sentOrderEmails.sendAgain(ftEmailId, null, FIRST_CONFIRMER), FORBIDDEN);
    then(transport).shouldHaveNoInteractions();
  }

  @Test
  void storedFilesThatDifferFromTheConfirmedOnes_areNotSentAgain() {
    TransactionBatch batch = batchRepository.findById(batchId).orElseThrow();
    batch.setMetadata(
        Map.of(
            ExportFile.FT_ETF.metadataKey(),
            Base64.getEncoder().encodeToString(ftWorkbookWith("IE00CHANGED01"))));
    batchRepository.save(batch);

    assertRefused(() -> sentOrderEmails.sendAgain(ftEmailId, null, SUBSTITUTE), CONFLICT);
    then(transport).shouldHaveNoInteractions();
    assertThat(ledger.find(ftEmailId)).get().extracting(OrderEmailState::status).isEqualTo(FAILED);
  }

  @Test
  void anEmailIsMarkedSentByHandWithItsNote_andAnnounced() {
    var response = sentOrderEmails.markSentByHand(ftEmailId, "desk confirmed by phone", SUBSTITUTE);

    assertThat(response)
        .extracting(OrderEmailResponse::status, OrderEmailResponse::note)
        .containsExactly(MANUAL.name(), "desk confirmed by phone");
    then(notificationService)
        .should()
        .sendMessage(
            """
            ✅ FT email marked as sent by hand: 1 order
            Trades 02.11 · package 2 · version 3
            Substitute 12:00: “desk confirmed by phone”.""",
            TRADING,
            INFO);
    assertThat(
            auditEventRepository.findByBatchIdAndEventType(
                batchId, "ORDER_EMAIL_MARKED_SENT_BY_HAND"))
        .singleElement()
        .extracting(TransactionAuditEvent::getActor)
        .isEqualTo("staff3@tuleva.ee");
  }

  @Test
  void theConfirmedFilesGoToTheAskersOwnAddress() {
    given(transport.send(any())).willReturn(new EmailSendResult(Outcome.SENT, List.of(), null));

    var response = sentOrderEmails.sendFilesToTheSender(ftEmailId, null, SUBSTITUTE);

    assertThat(response)
        .isEqualTo(new FilesToSenderResponse(ftEmailId, "staff3@tuleva.ee", "SENT", null));
    then(transport)
        .should()
        .send(
            argThat(
                (MandrillMessage message) ->
                    message.getTo().size() == 1
                        && message.getTo().getFirst().getEmail().equals("staff3@tuleva.ee")));
    assertThat(ledger.find(ftEmailId)).get().extracting(OrderEmailState::status).isEqualTo(FAILED);
    assertThat(
            auditEventRepository.findByBatchIdAndEventType(
                batchId, "ORDER_EMAIL_FILES_SENT_TO_SENDER"))
        .hasSize(1);
  }

  @Test
  void theUuidFileIsDownloadedUnderItsName_andTheDownloadRecorded() {
    var file = sentOrderEmails.uuidFile(uuidEmailId, FIRST_CONFIRMER);

    assertThat(file.fileName()).isEqualTo("Tehingud_UUID_20261102_1058_2.xlsx");
    assertThat(file.content()).isEqualTo(new byte[] {7, 8});
    assertThat(
            auditEventRepository.findByBatchIdAndEventType(
                batchId, "ORDER_EMAIL_UUID_FILE_DOWNLOADED"))
        .singleElement()
        .extracting(TransactionAuditEvent::getActor)
        .isEqualTo("staff2@tuleva.ee");
  }

  @Test
  void anOrderFileIsNotDownloadedFromHere() {
    assertRefused(() -> sentOrderEmails.uuidFile(ftEmailId, SUBSTITUTE), CONFLICT);
  }

  @Test
  void aSentEmailWithoutABounceOrDelayIsNotSentAgain() {
    jdbcClient
        .sql("UPDATE investment_order_email SET status = 'SENT' WHERE id = :id")
        .param("id", ftEmailId)
        .update();

    assertRefused(() -> sentOrderEmails.sendAgain(ftEmailId, null, SUBSTITUTE), CONFLICT);
    assertThat(ledger.find(ftEmailId)).get().extracting(OrderEmailState::status).isEqualTo(SENT);
  }

  private static void assertRefused(ThrowingCallable attempt, HttpStatus status) {
    assertThatThrownBy(attempt)
        .isInstanceOfSatisfying(
            ResponseStatusException.class,
            exception -> assertThat(exception.getStatusCode()).isEqualTo(status));
  }

  private static byte[] ftWorkbook() {
    return ftWorkbookWith("IE00FT0000A1");
  }

  private static byte[] ftWorkbookWith(String isin) {
    try (var workbook = new XSSFWorkbook();
        var out = new ByteArrayOutputStream()) {
      var row = workbook.createSheet("Sheet1").createRow(0);
      row.createCell(0).setCellValue(isin);
      row.createCell(1).setCellValue(10);
      workbook.write(out);
      return out.toByteArray();
    } catch (IOException e) {
      throw new IllegalStateException(e);
    }
  }
}
