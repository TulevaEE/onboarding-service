package ee.tuleva.onboarding.investment.transaction.ingest;

import static ee.tuleva.onboarding.investment.transaction.InstrumentType.ETF;
import static ee.tuleva.onboarding.investment.transaction.OrderStatus.SENT;
import static ee.tuleva.onboarding.investment.transaction.TransactionType.BUY;
import static ee.tuleva.onboarding.investment.transaction.ingest.MatchedRowInconsistency.Evidence.ANOTHER_BOOKING;
import static ee.tuleva.onboarding.investment.transaction.ingest.MatchedRowInconsistency.Evidence.INCOMPLETE_ROW;
import static ee.tuleva.onboarding.tulevafund.TulevaFund.TKF100;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

import ee.tuleva.onboarding.investment.transaction.OrderVenue;
import ee.tuleva.onboarding.investment.transaction.TransactionAuditEvent;
import ee.tuleva.onboarding.investment.transaction.TransactionAuditEventRepository;
import ee.tuleva.onboarding.investment.transaction.TransactionOrder;
import ee.tuleva.onboarding.investment.transaction.TransactionSettlement;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class ReconciliationAuditRecorderTest {

  private static final MatchedRowInconsistency ANOTHER_INSTRUMENT =
      new MatchedRowInconsistency("ISIN_SIDE_MISMATCH", ANOTHER_BOOKING);
  private static final MatchedRowInconsistency NO_OUR_REF =
      new MatchedRowInconsistency("MISSING_OUR_REF", INCOMPLETE_ROW);

  private static final LocalDate REPORT_DATE = LocalDate.of(2026, 5, 13);
  private static final UUID CLIENT_REF = UUID.fromString("bd83f551-8c79-4193-b92b-18e1dfd0bd29");
  private static final Instant NOW = Instant.parse("2026-05-13T07:00:00Z");

  @Mock private TransactionAuditEventRepository auditEventRepository;

  private ReconciliationAuditRecorder newRecorder() {
    return new ReconciliationAuditRecorder(auditEventRepository, Clock.fixed(NOW, ZoneOffset.UTC));
  }

  @Test
  void recordExecutionMatched_savesEventWithOrderIdAndRowPayload() {
    newRecorder().recordExecutionMatched(sampleOrder(), sampleRow(), REPORT_DATE, null);

    verify(auditEventRepository)
        .save(
            argThat(
                (TransactionAuditEvent event) ->
                    "EXECUTION_MATCHED".equals(event.getEventType())
                        && event.getOrderId().equals(123L)
                        && "system".equals(event.getActor())
                        && NOW.equals(event.getCreatedAt())
                        && "DLA0799512".equals(event.getPayload().get("ourRef"))
                        && CLIENT_REF.toString().equals(event.getPayload().get("clientRef"))
                        && REPORT_DATE.toString().equals(event.getPayload().get("reportDate"))));
  }

  @Test
  void recordExecutionMatched_savesEventWithFullRowPayload() {
    newRecorder().recordExecutionMatched(sampleOrder(), sampleRow(), REPORT_DATE, null);

    verify(auditEventRepository)
        .save(
            argThat(
                (TransactionAuditEvent event) ->
                    new BigDecimal("15007").equals(event.getPayload().get("quantity"))
                        && new BigDecimal("4.7255").equals(event.getPayload().get("price"))
                        && new BigDecimal("70915.58")
                            .equals(event.getPayload().get("settlementAmount"))
                        && new BigDecimal("0.00").equals(event.getPayload().get("brokerFee"))
                        && new BigDecimal("70915.58").equals(event.getPayload().get("total"))
                        && "BUY".equals(event.getPayload().get("side"))
                        && "2026-05-11T10:26:04Z".equals(event.getPayload().get("tradeDate"))
                        && "2026-05-13".equals(event.getPayload().get("settlementDate"))
                        && "Tuleva Täiendav Kogumisfond"
                            .equals(event.getPayload().get("clientName"))
                        && "VP68168".equals(event.getPayload().get("account"))
                        && "ICAV Amundi MSCI USA Screened UCITS ETF"
                            .equals(event.getPayload().get("instrumentName"))));
  }

  @Test
  void recordExecutionMatched_quantitySubstituted_savesSebReportedQuantityBesideStoredQuantity() {
    newRecorder()
        .recordExecutionMatched(
            sampleOrder(), sampleRow(), REPORT_DATE, new BigDecimal("15007.0001"));

    verify(auditEventRepository)
        .save(
            argThat(
                (TransactionAuditEvent event) ->
                    "EXECUTION_MATCHED".equals(event.getEventType())
                        && new BigDecimal("15007").equals(event.getPayload().get("quantity"))
                        && new BigDecimal("15007.0001")
                            .equals(event.getPayload().get("sebReportedQuantity"))
                        && "SEB_REPORTED_PRECISION"
                            .equals(event.getPayload().get("quantitySubstitutionReason"))));
  }

  @Test
  void recordExecutionMatched_quantityNotSubstituted_savesNoSebReportedQuantity() {
    newRecorder().recordExecutionMatched(sampleOrder(), sampleRow(), REPORT_DATE, null);

    verify(auditEventRepository)
        .save(
            argThat(
                (TransactionAuditEvent event) ->
                    "EXECUTION_MATCHED".equals(event.getEventType())
                        && !event.getPayload().containsKey("sebReportedQuantity")
                        && !event.getPayload().containsKey("quantitySubstitutionReason")));
  }

  @Test
  void recordExecutionChange_quantitySubstituted_savesSebReportedQuantityBesideDelta() {
    newRecorder()
        .recordExecutionChange(
            ExecutionChange.EXECUTION_UPDATED,
            sampleOrder(),
            sampleRow(),
            REPORT_DATE,
            Map.of("executedQuantity", "15006"),
            Map.of("executedQuantity", "15007"),
            new BigDecimal("15007.0001"));

    verify(auditEventRepository)
        .save(
            argThat(
                (TransactionAuditEvent event) ->
                    "EXECUTION_UPDATED".equals(event.getEventType())
                        && new BigDecimal("15007.0001")
                            .equals(event.getPayload().get("sebReportedQuantity"))
                        && "SEB_REPORTED_PRECISION"
                            .equals(event.getPayload().get("quantitySubstitutionReason"))
                        && Map.of("executedQuantity", "15007")
                            .equals(event.getPayload().get("after"))));
  }

  @Test
  void recordUnmatched_savesEventWithoutBatchAndOrder() {
    newRecorder().recordUnmatched(sampleRow(), REPORT_DATE);

    verify(auditEventRepository)
        .save(
            argThat(
                (TransactionAuditEvent event) ->
                    "UNMATCHED_SEB_TRANSACTION".equals(event.getEventType())
                        && event.getOrderId() == null
                        && event.getBatch() == null
                        && "2026-05-13|DLA0799512|bd83f551-8c79-4193-b92b-18e1dfd0bd29|IE000F60HVH9"
                            .equals(event.getDedupKey())
                        && "IE000F60HVH9".equals(event.getPayload().get("isin"))
                        && REPORT_DATE.toString().equals(event.getPayload().get("reportDate"))));
  }

  @Test
  void recordUnmatched_skipsDuplicateForSameRowAndReportDate() {
    given(
            auditEventRepository.findByEventTypeAndDedupKey(
                "UNMATCHED_SEB_TRANSACTION",
                "2026-05-13|DLA0799512|bd83f551-8c79-4193-b92b-18e1dfd0bd29|IE000F60HVH9"))
        .willReturn(
            List.of(
                TransactionAuditEvent.builder().eventType("UNMATCHED_SEB_TRANSACTION").build()));

    newRecorder().recordUnmatched(sampleRow(), REPORT_DATE);

    verify(auditEventRepository, never()).save(any());
  }

  @Test
  void recordInconsistentMatchedRow_savesEventWithOrderIdReasonAndRowPayload() {
    newRecorder()
        .recordInconsistentMatchedRow(sampleOrder(), sampleRow(), ANOTHER_INSTRUMENT, REPORT_DATE);

    verify(auditEventRepository)
        .save(
            argThat(
                (TransactionAuditEvent event) ->
                    "INCONSISTENT_MATCHED_ROW".equals(event.getEventType())
                        && event.getOrderId().equals(123L)
                        && "ISIN_SIDE_MISMATCH".equals(event.getPayload().get("reason"))
                        && "ANOTHER_BOOKING".equals(event.getPayload().get("evidence"))
                        && "DLA0799512".equals(event.getPayload().get("ourRef"))
                        && "2026-05-13|123|ISIN_SIDE_MISMATCH".equals(event.getDedupKey())
                        && REPORT_DATE.toString().equals(event.getPayload().get("reportDate"))));
  }

  @Test
  void recordInconsistentMatchedRow_twoDifferentOrdersMissingOurRef_bothRecordedWithDistinctKeys() {
    ReconciliationAuditRecorder recorder = newRecorder();
    TransactionOrder orderA = sampleOrder();
    TransactionOrder orderB = TransactionOrder.builder().id(456L).build();
    SebPendingTransactionRow rowMissingOurRef = rowWithoutOurRef();

    recorder.recordInconsistentMatchedRow(orderA, rowMissingOurRef, NO_OUR_REF, REPORT_DATE);
    recorder.recordInconsistentMatchedRow(orderB, rowMissingOurRef, NO_OUR_REF, REPORT_DATE);

    verify(auditEventRepository)
        .save(
            argThat(
                (TransactionAuditEvent event) ->
                    "INCONSISTENT_MATCHED_ROW".equals(event.getEventType())
                        && "2026-05-13|123|MISSING_OUR_REF".equals(event.getDedupKey())));
    verify(auditEventRepository)
        .save(
            argThat(
                (TransactionAuditEvent event) ->
                    "INCONSISTENT_MATCHED_ROW".equals(event.getEventType())
                        && "2026-05-13|456|MISSING_OUR_REF".equals(event.getDedupKey())));
  }

  @Test
  void recordInconsistentMatchedRow_skipsDuplicateForSameRowReportDateAndReason() {
    given(
            auditEventRepository.findByEventTypeAndDedupKey(
                "INCONSISTENT_MATCHED_ROW", "2026-05-13|123|ISIN_SIDE_MISMATCH"))
        .willReturn(
            List.of(
                TransactionAuditEvent.builder()
                    .eventType("INCONSISTENT_MATCHED_ROW")
                    .payload(Map.of("reason", "ISIN_SIDE_MISMATCH", "evidence", "ANOTHER_BOOKING"))
                    .build()));

    newRecorder()
        .recordInconsistentMatchedRow(sampleOrder(), sampleRow(), ANOTHER_INSTRUMENT, REPORT_DATE);

    verify(auditEventRepository, never()).save(any());
  }

  @Test
  void recordFirstMisbookingAlert_ofAnOrderNotAlertedBefore_savesTheMarkKeyedByTheOrder() {
    boolean first =
        newRecorder().recordFirstMisbookingAlert(sampleOrder(), "ISIN_SIDE_MISMATCH", REPORT_DATE);

    assertThat(first).isTrue();
    verify(auditEventRepository)
        .save(
            TransactionAuditEvent.builder()
                .orderId(123L)
                .eventType("MISBOOKED_ORDER_ALERTED")
                .actor("system")
                .dedupKey("123")
                .payload(Map.of("reason", "ISIN_SIDE_MISMATCH", "reportDate", "2026-05-13"))
                .createdAt(NOW)
                .build());
  }

  @Test
  void recordFirstMisbookingAlert_ofAnOrderAlreadyAlerted_savesNothingAndIsNotTheFirst() {
    given(auditEventRepository.findByEventTypeAndDedupKey("MISBOOKED_ORDER_ALERTED", "123"))
        .willReturn(
            List.of(TransactionAuditEvent.builder().eventType("MISBOOKED_ORDER_ALERTED").build()));

    boolean first =
        newRecorder().recordFirstMisbookingAlert(sampleOrder(), "FUND_MISMATCH", REPORT_DATE);

    assertThat(first).isFalse();
    verify(auditEventRepository, never()).save(any());
  }

  @Test
  void recordQuantityAmountMismatch_savesEventWithOrderIdAndMismatchPayload() {
    newRecorder().recordQuantityAmountMismatch(sampleMismatch());

    verify(auditEventRepository)
        .save(
            argThat(
                (TransactionAuditEvent event) ->
                    "QUANTITY_AMOUNT_MISMATCH".equals(event.getEventType())
                        && event.getOrderId().equals(123L)
                        && "ETF_QUANTITY".equals(event.getPayload().get("kind"))
                        && new BigDecimal("15007").equals(event.getPayload().get("expected"))
                        && new BigDecimal("15007.0003").equals(event.getPayload().get("actual"))
                        && new BigDecimal("0.0003").equals(event.getPayload().get("delta"))
                        && new BigDecimal("0.0001").equals(event.getPayload().get("tolerance"))
                        && new BigDecimal("5").equals(event.getPayload().get("nearMissMultiplier"))
                        && REPORT_DATE.toString().equals(event.getPayload().get("reportDate"))));
  }

  @Test
  void recordQuantityAmountMismatch_skipsDuplicateForSameOrderAndReportDate() {
    given(auditEventRepository.findByOrderIdAndEventType(123L, "QUANTITY_AMOUNT_MISMATCH"))
        .willReturn(
            List.of(
                TransactionAuditEvent.builder()
                    .orderId(123L)
                    .eventType("QUANTITY_AMOUNT_MISMATCH")
                    .payload(Map.of("reportDate", REPORT_DATE.toString()))
                    .build()));

    newRecorder().recordQuantityAmountMismatch(sampleMismatch());

    verify(auditEventRepository, never()).save(any());
  }

  @Test
  void recordQuantityAmountMismatch_sameOrderButDifferentReportDate_isNotADuplicate() {
    given(auditEventRepository.findByOrderIdAndEventType(123L, "QUANTITY_AMOUNT_MISMATCH"))
        .willReturn(
            List.of(
                TransactionAuditEvent.builder()
                    .orderId(123L)
                    .eventType("QUANTITY_AMOUNT_MISMATCH")
                    .payload(Map.of("reportDate", "2026-05-01"))
                    .build()));

    newRecorder().recordQuantityAmountMismatch(sampleMismatch());

    verify(auditEventRepository)
        .save(
            argThat(
                (TransactionAuditEvent event) ->
                    "QUANTITY_AMOUNT_MISMATCH".equals(event.getEventType())
                        && REPORT_DATE.toString().equals(event.getPayload().get("reportDate"))));
  }

  @Test
  void recordSettlementDetected_savesEventWithOrderId() {
    newRecorder().recordSettlementDetected(sampleOrder(), REPORT_DATE);

    verify(auditEventRepository)
        .save(
            argThat(
                (TransactionAuditEvent event) ->
                    "SETTLEMENT_DETECTED".equals(event.getEventType())
                        && event.getOrderId().equals(123L)
                        && REPORT_DATE.toString().equals(event.getPayload().get("reportDate"))
                        && "IE000F60HVH9".equals(event.getPayload().get("isin"))));
  }

  @Test
  void recordSettlementReappeared_savesEventWithSettlementReportDate() {
    newRecorder()
        .recordSettlementReappeared(sampleOrder(), sampleSettlement(), sampleRow(), REPORT_DATE);

    verify(auditEventRepository)
        .save(
            argThat(
                (TransactionAuditEvent event) ->
                    "SETTLEMENT_REAPPEARED".equals(event.getEventType())
                        && event.getOrderId().equals(123L)
                        && REPORT_DATE.toString().equals(event.getPayload().get("reportDate"))
                        && "2026-05-11".equals(event.getPayload().get("settlementReportDate"))));
  }

  @Test
  void recordSettlementReappeared_skipsDuplicateForSameOrderAndReportDate() {
    given(auditEventRepository.findByOrderIdAndEventType(123L, "SETTLEMENT_REAPPEARED"))
        .willReturn(
            List.of(
                TransactionAuditEvent.builder()
                    .orderId(123L)
                    .eventType("SETTLEMENT_REAPPEARED")
                    .payload(Map.of("reportDate", REPORT_DATE.toString()))
                    .build()));

    newRecorder()
        .recordSettlementReappeared(sampleOrder(), sampleSettlement(), sampleRow(), REPORT_DATE);

    verify(auditEventRepository, never()).save(any());
  }

  @Test
  void recordReportReconciled_savesOneReportLevelEventKeyedByItsAsOfDate() {
    newRecorder().recordReportReconciled(REPORT_DATE, LocalDate.of(2026, 5, 12));

    verify(auditEventRepository)
        .save(
            argThat(
                (TransactionAuditEvent event) ->
                    "SEB_PENDING_REPORT_RECONCILED".equals(event.getEventType())
                        && event.getOrderId() == null
                        && event.getBatch() == null
                        && "2026-05-12".equals(event.getDedupKey())
                        && Map.of("reportDate", "2026-05-13", "asOfDate", "2026-05-12")
                            .equals(event.getPayload())));
  }

  @Test
  void
      recordReportReconciled_ofAnAsOfDateAlreadyRecorded_savesNothing_asTheDailyLookbackRereadsIt() {
    given(
            auditEventRepository.findByEventTypeAndDedupKey(
                "SEB_PENDING_REPORT_RECONCILED", "2026-05-12"))
        .willReturn(
            List.of(
                TransactionAuditEvent.builder()
                    .eventType("SEB_PENDING_REPORT_RECONCILED")
                    .build()));

    newRecorder().recordReportReconciled(REPORT_DATE, LocalDate.of(2026, 5, 12));

    verify(auditEventRepository, never()).save(any());
  }

  @Test
  void firstReportReconciledAsOfOrAfter_answersTheEarliestReconciledAsOfDateFromTheGivenDay() {
    given(
            auditEventRepository.findFirstByEventTypeAndDedupKeyGreaterThanEqualOrderByDedupKeyAsc(
                "SEB_PENDING_REPORT_RECONCILED", "2026-05-12"))
        .willReturn(
            Optional.of(
                TransactionAuditEvent.builder()
                    .eventType("SEB_PENDING_REPORT_RECONCILED")
                    .dedupKey("2026-05-14")
                    .build()));

    assertThat(newRecorder().firstReportReconciledAsOfOrAfter(LocalDate.of(2026, 5, 12)))
        .contains(LocalDate.of(2026, 5, 14));
  }

  @Test
  void firstReportReconciledAsOfOrAfter_beforeAnyReportFromThatDayIsReconciled_isEmpty() {
    given(
            auditEventRepository.findFirstByEventTypeAndDedupKeyGreaterThanEqualOrderByDedupKeyAsc(
                "SEB_PENDING_REPORT_RECONCILED", "2026-05-12"))
        .willReturn(Optional.empty());

    assertThat(newRecorder().firstReportReconciledAsOfOrAfter(LocalDate.of(2026, 5, 12))).isEmpty();
  }

  private static TransactionOrder sampleOrder() {
    return TransactionOrder.builder()
        .id(123L)
        .fund(TKF100)
        .instrumentIsin("IE000F60HVH9")
        .transactionType(BUY)
        .instrumentType(ETF)
        .orderQuantity(new BigDecimal("15007"))
        .orderVenue(OrderVenue.SEB)
        .orderUuid(CLIENT_REF)
        .orderStatus(SENT)
        .build();
  }

  private static TransactionSettlement sampleSettlement() {
    return TransactionSettlement.builder()
        .id(7L)
        .orderId(123L)
        .settledAt(Instant.parse("2026-05-11T07:00:00Z"))
        .reportDate(LocalDate.of(2026, 5, 11))
        .build();
  }

  private static SebPendingTransactionRow sampleRow() {
    return new SebPendingTransactionRow(
        CLIENT_REF,
        "DLA0799512",
        "IE000F60HVH9",
        new BigDecimal("15007"),
        new BigDecimal("4.7255"),
        new BigDecimal("70915.58"),
        new BigDecimal("0.00"),
        new BigDecimal("70915.58"),
        BUY,
        Instant.parse("2026-05-11T10:26:04Z"),
        LocalDate.of(2026, 5, 13),
        "Tuleva Täiendav Kogumisfond",
        "VP68168",
        "ICAV Amundi MSCI USA Screened UCITS ETF");
  }

  private static SebPendingTransactionRow rowWithoutOurRef() {
    return new SebPendingTransactionRow(
        CLIENT_REF,
        null,
        "IE000F60HVH9",
        new BigDecimal("15007"),
        new BigDecimal("4.7255"),
        new BigDecimal("70915.58"),
        new BigDecimal("0.00"),
        new BigDecimal("70915.58"),
        BUY,
        Instant.parse("2026-05-11T10:26:04Z"),
        LocalDate.of(2026, 5, 13),
        "Tuleva Täiendav Kogumisfond",
        "VP68168",
        "ICAV Amundi MSCI USA Screened UCITS ETF");
  }

  private QuantityAmountMismatchEvent sampleMismatch() {
    return new QuantityAmountMismatchEvent(
        sampleRow(),
        sampleOrder(),
        QuantityAmountMismatchEvent.MismatchKind.ETF_QUANTITY,
        new BigDecimal("15007"),
        new BigDecimal("15007.0003"),
        new BigDecimal("0.0003"),
        new BigDecimal("0.0001"),
        new BigDecimal("5"),
        REPORT_DATE);
  }
}
