package ee.tuleva.onboarding.investment.transaction.ingest;

import static ee.tuleva.onboarding.investment.report.ReportProvider.SEB;
import static ee.tuleva.onboarding.investment.report.ReportType.PENDING_TRANSACTIONS;
import static ee.tuleva.onboarding.investment.transaction.InstrumentType.ETF;
import static ee.tuleva.onboarding.investment.transaction.OrderStatus.SENT;
import static ee.tuleva.onboarding.investment.transaction.TransactionType.BUY;
import static ee.tuleva.onboarding.investment.transaction.TransactionType.SELL;
import static ee.tuleva.onboarding.investment.transaction.ingest.MatchedRowInconsistency.Evidence.ANOTHER_BOOKING;
import static ee.tuleva.onboarding.investment.transaction.ingest.MatchedRowInconsistency.Evidence.INCOMPLETE_ROW;
import static ee.tuleva.onboarding.investment.transaction.ingest.ReconciliationMode.LIVE;
import static ee.tuleva.onboarding.investment.transaction.ingest.ReconciliationMode.REPLAY;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

import ee.tuleva.onboarding.investment.report.InvestmentReport;
import ee.tuleva.onboarding.investment.report.InvestmentReportService;
import ee.tuleva.onboarding.investment.transaction.OrderVenue;
import ee.tuleva.onboarding.investment.transaction.TransactionAuditEvent;
import ee.tuleva.onboarding.investment.transaction.TransactionAuditEventRepository;
import ee.tuleva.onboarding.investment.transaction.TransactionOrder;
import ee.tuleva.onboarding.investment.transaction.TransactionType;
import ee.tuleva.onboarding.tulevafund.TulevaFund;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class SebMatchedRowConsistencyCheckerTest {

  private static final MatchedRowInconsistency ANOTHER_INSTRUMENT =
      new MatchedRowInconsistency("ISIN_SIDE_MISMATCH", ANOTHER_BOOKING);
  private static final MatchedRowInconsistency ANOTHER_FUND =
      new MatchedRowInconsistency("FUND_MISMATCH", ANOTHER_BOOKING);
  private static final MatchedRowInconsistency NO_OUR_REF =
      new MatchedRowInconsistency("MISSING_OUR_REF", INCOMPLETE_ROW);
  private static final MatchedRowInconsistency NO_ISIN =
      new MatchedRowInconsistency("MISSING_ISIN", INCOMPLETE_ROW);
  private static final MatchedRowInconsistency NO_SIDE =
      new MatchedRowInconsistency("MISSING_SIDE", INCOMPLETE_ROW);

  private static final UUID ORDER_UUID = UUID.fromString("00000000-0000-0000-0000-000000000702");
  private static final LocalDate TRADE_DAY_REPORT = LocalDate.of(2026, 12, 3);
  private static final LocalDate NEXT_DAY_REPORT = LocalDate.of(2026, 12, 4);
  private static final Instant NOW = Instant.parse("2026-12-04T07:55:00Z");
  private static final String ORDERED_ISIN = "IE000F60HVH9";
  private static final String OTHER_ISIN = "IE000O58J820";
  private static final String TKF100_CLIENT_NAME = "Tuleva Täiendav Kogumisfond";
  private static final String TUV100_CLIENT_NAME = "Tuleva III Samba Pensionifond";

  @Mock private ReconciliationAuditRecorder auditRecorder;
  @Mock private TransactionAuditEventRepository auditEventRepository;
  @Mock private InvestmentReportService reportService;

  private final List<ReconciliationAlert> alerts = new ArrayList<>();

  private boolean check(SebPendingTransactionRow row, LocalDate reportDate) {
    return check(row, reportDate, LIVE);
  }

  private boolean check(
      SebPendingTransactionRow row, LocalDate reportDate, ReconciliationMode mode) {
    return new SebMatchedRowConsistencyChecker(
            new SebClientNameToFundResolver(),
            auditRecorder,
            auditEventRepository,
            reportService,
            Clock.fixed(NOW, ZoneOffset.UTC))
        .isConsistent(
            order(),
            row,
            reportDate,
            new ReconciliationRun(mode, alerts::add, new SebReplayListings()));
  }

  @Test
  void tradeDayRowWithoutOurRefOnAnotherInstrument_isAMisbookingAndAlertsTheSameMorning() {
    SebPendingTransactionRow row = row(null, OTHER_ISIN, BUY, "1500", TKF100_CLIENT_NAME);

    boolean consistent = check(row, TRADE_DAY_REPORT);

    assertThat(consistent).isFalse();
    verify(auditRecorder)
        .recordInconsistentMatchedRow(order(), row, ANOTHER_INSTRUMENT, TRADE_DAY_REPORT);
    assertThat(alerts)
        .containsExactly(
            new MisbookedOrderRowEvent(order(), row, "ISIN_SIDE_MISMATCH", TRADE_DAY_REPORT));
  }

  @Test
  void firstAlertOfAnOrder_isMarkedSoItIsNotRaisedAgain() {
    check(row(null, OTHER_ISIN, BUY, "1500", TKF100_CLIENT_NAME), TRADE_DAY_REPORT);

    verify(auditEventRepository)
        .save(
            TransactionAuditEvent.builder()
                .orderId(702L)
                .eventType("MISBOOKED_ORDER_ALERTED")
                .actor("system")
                .dedupKey("702")
                .payload(Map.of("reason", "ISIN_SIDE_MISMATCH", "reportDate", "2026-12-03"))
                .createdAt(NOW)
                .build());
  }

  @Test
  void nextDayRowWithOurRefOnAnotherInstrument_isAMisbookingAndAlerts() {
    SebPendingTransactionRow row = row("DLA0000002", OTHER_ISIN, BUY, "900", TKF100_CLIENT_NAME);

    boolean consistent = check(row, NEXT_DAY_REPORT);

    assertThat(consistent).isFalse();
    assertThat(alerts)
        .containsExactly(
            new MisbookedOrderRowEvent(order(), row, "ISIN_SIDE_MISMATCH", NEXT_DAY_REPORT));
  }

  @Test
  void tradeDayRowWithoutOurRefOnTheOtherSide_isAMisbookingAndAlerts() {
    SebPendingTransactionRow row = row(null, ORDERED_ISIN, SELL, "1500", TKF100_CLIENT_NAME);

    check(row, TRADE_DAY_REPORT);

    assertThat(alerts)
        .containsExactly(
            new MisbookedOrderRowEvent(order(), row, "ISIN_SIDE_MISMATCH", TRADE_DAY_REPORT));
  }

  @Test
  void tradeDayRowWithoutOurRefForAnotherFund_isAMisbookingAndAlerts() {
    SebPendingTransactionRow row = row(null, ORDERED_ISIN, BUY, "1500", TUV100_CLIENT_NAME);

    boolean consistent = check(row, TRADE_DAY_REPORT);

    assertThat(consistent).isFalse();
    verify(auditRecorder)
        .recordInconsistentMatchedRow(order(), row, ANOTHER_FUND, TRADE_DAY_REPORT);
    assertThat(alerts)
        .containsExactly(
            new MisbookedOrderRowEvent(order(), row, "FUND_MISMATCH", TRADE_DAY_REPORT));
  }

  @Test
  void tradeDayRowOfTheOrderedTradeWithoutOurRef_onlyWaitsForOurRefAndDoesNotAlert() {
    SebPendingTransactionRow row = row(null, ORDERED_ISIN, BUY, "1500", TKF100_CLIENT_NAME);

    boolean consistent = check(row, TRADE_DAY_REPORT);

    assertThat(consistent).isFalse();
    verify(auditRecorder).recordInconsistentMatchedRow(order(), row, NO_OUR_REF, TRADE_DAY_REPORT);
    assertThat(alerts).isEmpty();
    verifyNoInteractions(auditEventRepository, reportService);
  }

  @Test
  void tradeDayRowWithoutOurRefOrSide_onlyWaitsForOurRefAndDoesNotAlert() {
    SebPendingTransactionRow row = row(null, ORDERED_ISIN, null, "1500", TKF100_CLIENT_NAME);

    check(row, TRADE_DAY_REPORT);

    verify(auditRecorder).recordInconsistentMatchedRow(order(), row, NO_OUR_REF, TRADE_DAY_REPORT);
    assertThat(alerts).isEmpty();
  }

  @Test
  void rowWithOurRefButNoSide_isRejectedAsMissingSideWithoutAlert() {
    SebPendingTransactionRow row = row("DLA0000002", ORDERED_ISIN, null, "1500", null);

    boolean consistent = check(row, NEXT_DAY_REPORT);

    assertThat(consistent).isFalse();
    verify(auditRecorder).recordInconsistentMatchedRow(order(), row, NO_SIDE, NEXT_DAY_REPORT);
    assertThat(alerts).isEmpty();
  }

  @Test
  void rowWithoutAnIsinOnTheOtherSide_isAnIncompleteRowNotAMisbookingAndDoesNotAlert() {
    SebPendingTransactionRow row = row("DLA0000002", null, SELL, "1500", TKF100_CLIENT_NAME);

    boolean consistent = check(row, NEXT_DAY_REPORT);

    assertThat(consistent).isFalse();
    verify(auditRecorder).recordInconsistentMatchedRow(order(), row, NO_ISIN, NEXT_DAY_REPORT);
    assertThat(alerts).isEmpty();
  }

  @Test
  void rowWithoutAnIsinOnAnotherFundsAccount_isAnIncompleteRowNotAMisbookingAndDoesNotAlert() {
    SebPendingTransactionRow row = row("DLA0000002", "", BUY, "1500", TUV100_CLIENT_NAME);

    boolean consistent = check(row, NEXT_DAY_REPORT);

    assertThat(consistent).isFalse();
    verify(auditRecorder).recordInconsistentMatchedRow(order(), row, NO_ISIN, NEXT_DAY_REPORT);
    assertThat(alerts).isEmpty();
  }

  @Test
  void rowWithOurRefButNoIsin_isRejectedAsMissingIsinWithoutAlert() {
    SebPendingTransactionRow row = row("DLA0000002", null, BUY, "1500", TKF100_CLIENT_NAME);

    boolean consistent = check(row, NEXT_DAY_REPORT);

    assertThat(consistent).isFalse();
    verify(auditRecorder).recordInconsistentMatchedRow(order(), row, NO_ISIN, NEXT_DAY_REPORT);
    assertThat(alerts).isEmpty();
  }

  @Test
  void orderAlreadyAlertedForAMisbooking_isNotAlertedAgain() {
    given(auditEventRepository.findByEventTypeAndDedupKey("MISBOOKED_ORDER_ALERTED", "702"))
        .willReturn(
            List.of(TransactionAuditEvent.builder().eventType("MISBOOKED_ORDER_ALERTED").build()));

    boolean consistent =
        check(row("DLA0000002", OTHER_ISIN, BUY, "900", TKF100_CLIENT_NAME), NEXT_DAY_REPORT);

    assertThat(consistent).isFalse();
    assertThat(alerts).isEmpty();
    verify(auditEventRepository, never()).save(any());
  }

  @Test
  void misbookingInAnOlderReportThanSebsLatest_isRecordedButNeitherAlertedNorMarked() {
    SebPendingTransactionRow row = row(null, OTHER_ISIN, BUY, "1500", TKF100_CLIENT_NAME);
    given(reportService.getLatestReport(SEB, PENDING_TRANSACTIONS))
        .willReturn(Optional.of(InvestmentReport.builder().reportDate(NEXT_DAY_REPORT).build()));

    boolean consistent = check(row, TRADE_DAY_REPORT);

    assertThat(consistent).isFalse();
    verify(auditRecorder)
        .recordInconsistentMatchedRow(order(), row, ANOTHER_INSTRUMENT, TRADE_DAY_REPORT);
    assertThat(alerts).isEmpty();
    verify(auditEventRepository, never()).save(any());
  }

  @Test
  void olderReportReconciledFirst_leavesTheLatestReportsAlert() {
    given(reportService.getLatestReport(SEB, PENDING_TRANSACTIONS))
        .willReturn(Optional.of(InvestmentReport.builder().reportDate(NEXT_DAY_REPORT).build()));
    SebPendingTransactionRow latestRow =
        row("DLA0000002", OTHER_ISIN, BUY, "900", TKF100_CLIENT_NAME);

    check(row(null, OTHER_ISIN, BUY, "1500", TKF100_CLIENT_NAME), TRADE_DAY_REPORT);
    check(latestRow, NEXT_DAY_REPORT);

    assertThat(alerts)
        .containsExactly(
            new MisbookedOrderRowEvent(order(), latestRow, "ISIN_SIDE_MISMATCH", NEXT_DAY_REPORT));
  }

  @Test
  void misbookingSeenByAReplay_isRecordedButNeitherAlertedNorMarked() {
    SebPendingTransactionRow row = row(null, OTHER_ISIN, BUY, "1500", TKF100_CLIENT_NAME);

    boolean consistent = check(row, TRADE_DAY_REPORT, REPLAY);

    assertThat(consistent).isFalse();
    verify(auditRecorder)
        .recordInconsistentMatchedRow(order(), row, ANOTHER_INSTRUMENT, TRADE_DAY_REPORT);
    assertThat(alerts).isEmpty();
    verifyNoInteractions(auditEventRepository, reportService);
  }

  @Test
  void rowOfTheOrderedTrade_isConsistentAndRecordsNothing() {
    SebPendingTransactionRow row = row("DLA0000001", ORDERED_ISIN, BUY, "1500", TKF100_CLIENT_NAME);

    boolean consistent = check(row, NEXT_DAY_REPORT);

    assertThat(consistent).isTrue();
    verify(auditRecorder, never())
        .recordInconsistentMatchedRow(
            any(), any(), argThat(found -> found != null), any(LocalDate.class));
    assertThat(alerts).isEmpty();
  }

  @Test
  void rowOfTheOrderedTradeWithAnUnknownClientName_isConsistent() {
    SebPendingTransactionRow row = row("DLA0000001", ORDERED_ISIN, BUY, "1500", "Unknown client");

    assertThat(check(row, NEXT_DAY_REPORT)).isTrue();
    verifyNoInteractions(auditRecorder, auditEventRepository, reportService);
  }

  private static TransactionOrder order() {
    return TransactionOrder.builder()
        .id(702L)
        .fund(TulevaFund.TKF100)
        .instrumentIsin(ORDERED_ISIN)
        .transactionType(BUY)
        .instrumentType(ETF)
        .orderQuantity(new BigDecimal("1500"))
        .orderVenue(OrderVenue.FT)
        .orderUuid(ORDER_UUID)
        .orderStatus(SENT)
        .build();
  }

  private static SebPendingTransactionRow row(
      String ourRef, String isin, TransactionType side, String quantity, String clientName) {
    return new SebPendingTransactionRow(
        ORDER_UUID,
        ourRef,
        isin,
        new BigDecimal(quantity),
        new BigDecimal("5.00"),
        null,
        null,
        null,
        side,
        Instant.parse("2026-12-03T15:30:00Z"),
        LocalDate.of(2026, 12, 7),
        clientName,
        null,
        null);
  }
}
