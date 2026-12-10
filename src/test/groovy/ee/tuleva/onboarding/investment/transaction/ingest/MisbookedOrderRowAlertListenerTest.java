package ee.tuleva.onboarding.investment.transaction.ingest;

import static ee.tuleva.onboarding.investment.transaction.InstrumentType.ETF;
import static ee.tuleva.onboarding.investment.transaction.TransactionType.BUY;
import static ee.tuleva.onboarding.notification.OperationsNotificationService.Channel.INVESTMENT;
import static ee.tuleva.onboarding.tulevafund.TulevaFund.TKF100;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.willThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

import ee.tuleva.onboarding.investment.transaction.TransactionOrder;
import ee.tuleva.onboarding.notification.OperationsNotificationService;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class MisbookedOrderRowAlertListenerTest {

  private static final UUID ORDER_UUID = UUID.fromString("00000000-0000-0000-0000-000000000702");
  private static final LocalDate REPORT_DATE = LocalDate.of(2026, 12, 3);

  @Mock private OperationsNotificationService notificationService;
  @Mock private ReconciliationAuditRecorder auditRecorder;

  private MisbookedOrderRowAlertListener listener() {
    return new MisbookedOrderRowAlertListener(notificationService, auditRecorder);
  }

  @Test
  void rowOnAnotherInstrument_postsTheOrderTheRowAndWhatToDo() {
    listener()
        .onMisbookedOrderRow(
            new MisbookedOrderRowEvent(
                order(new BigDecimal("1500.000000"), null),
                row(null, "IE000O58J820", "1500", "Tuleva Täiendav Kogumisfond"),
                "ISIN_SIDE_MISMATCH",
                REPORT_DATE));

    verify(notificationService)
        .sendMessage(
            """
            🔴 SEB lists our order 702 (TKF100 BUY IE000F60HVH9 1500) as BUY IE000O58J820 1500 \
            – pending report 2026-12-03, Our ref not given yet
            Cause: SEB booked our order on another instrument or side.
            Action: ask SEB to correct the report; SEB's row is not recorded as the order's \
            execution.""",
            INVESTMENT);
  }

  @Test
  void rowOfAnotherFund_namesTheFundSebBookedItFor() {
    listener()
        .onMisbookedOrderRow(
            new MisbookedOrderRowEvent(
                order(null, new BigDecimal("50000.00")),
                row("DLA0000002", "IE000F60HVH9", "13000", "Tuleva III Samba Pensionifond"),
                "FUND_MISMATCH",
                REPORT_DATE));

    verify(notificationService)
        .sendMessage(
            """
            🔴 SEB lists our order 702 (TKF100 BUY IE000F60HVH9 for 50000.00 EUR) as BUY \
            IE000F60HVH9 13000 for Tuleva III Samba Pensionifond – pending report 2026-12-03, \
            Our ref DLA0000002
            Cause: SEB booked our order on another fund's account.
            Action: ask SEB to correct the report; SEB's row is not recorded as the order's \
            execution.""",
            INVESTMENT);
  }

  @Test
  void missingValuesOnSebsRow_areShownAsMissingNotAsNull() {
    listener()
        .onMisbookedOrderRow(
            new MisbookedOrderRowEvent(
                order(null, null),
                new SebPendingTransactionRow(
                    ORDER_UUID,
                    null,
                    null,
                    null,
                    null,
                    null,
                    null,
                    null,
                    null,
                    null,
                    null,
                    null,
                    null,
                    null),
                "FUND_MISMATCH",
                REPORT_DATE));

    verify(notificationService)
        .sendMessage(
            """
            🔴 SEB lists our order 702 (TKF100 BUY IE000F60HVH9 (no quantity or amount)) as \
            (missing) (missing) (missing) for (missing) – pending report 2026-12-03, Our ref not \
            given yet
            Cause: SEB booked our order on another fund's account.
            Action: ask SEB to correct the report; SEB's row is not recorded as the order's \
            execution.""",
            INVESTMENT);
  }

  @Test
  void largeQuantityOnSebsRow_isShownInFullNotInExponentForm() {
    listener()
        .onMisbookedOrderRow(
            new MisbookedOrderRowEvent(
                order(new BigDecimal("10000000"), null),
                row(null, "IE000O58J820", "1.0E+7", "Tuleva Täiendav Kogumisfond"),
                "ISIN_SIDE_MISMATCH",
                REPORT_DATE));

    verify(notificationService)
        .sendMessage(
            """
            🔴 SEB lists our order 702 (TKF100 BUY IE000F60HVH9 10000000) as BUY IE000O58J820 \
            10000000 – pending report 2026-12-03, Our ref not given yet
            Cause: SEB booked our order on another instrument or side.
            Action: ask SEB to correct the report; SEB's row is not recorded as the order's \
            execution.""",
            INVESTMENT);
  }

  @Test
  void postedAlert_marksTheOrderAlertedSoLaterReconcilesStaySilent() {
    MisbookedOrderRowEvent event = misbooking();

    listener().onMisbookedOrderRow(event);

    verify(auditRecorder).recordMisbookingAlerted(event);
  }

  @Test
  void alertSlackFailedToTake_leavesTheOrderUnmarkedSoTheNextReconcileRaisesItAgain() {
    willThrow(new IllegalStateException("slack down"))
        .given(notificationService)
        .sendMessage(any(), any());

    assertThatCode(() -> listener().onMisbookedOrderRow(misbooking())).doesNotThrowAnyException();
    verify(auditRecorder, never()).recordMisbookingAlerted(any());
  }

  @Test
  void secondMisbookedRowOfAnOrderAlreadyPosted_isNotPostedAgain() {
    MisbookedOrderRowEvent event = misbooking();
    given(auditRecorder.misbookingAlerted(event.order())).willReturn(true);

    listener().onMisbookedOrderRow(event);

    verifyNoInteractions(notificationService);
    verify(auditRecorder, never()).recordMisbookingAlerted(any());
  }

  @Test
  void postedAlertWhoseMarkCannotBeSaved_doesNotPropagate() {
    MisbookedOrderRowEvent event = misbooking();
    willThrow(new IllegalStateException("database down"))
        .given(auditRecorder)
        .recordMisbookingAlerted(event);

    assertThatCode(() -> listener().onMisbookedOrderRow(event)).doesNotThrowAnyException();
  }

  private static MisbookedOrderRowEvent misbooking() {
    return new MisbookedOrderRowEvent(
        order(new BigDecimal("1500"), null),
        row(null, "IE000O58J820", "1500", null),
        "ISIN_SIDE_MISMATCH",
        REPORT_DATE);
  }

  private static TransactionOrder order(BigDecimal quantity, BigDecimal amount) {
    return TransactionOrder.builder()
        .id(702L)
        .fund(TKF100)
        .instrumentIsin("IE000F60HVH9")
        .transactionType(BUY)
        .instrumentType(ETF)
        .orderQuantity(quantity)
        .orderAmount(amount)
        .orderUuid(ORDER_UUID)
        .build();
  }

  private static SebPendingTransactionRow row(
      String ourRef, String isin, String quantity, String clientName) {
    return new SebPendingTransactionRow(
        ORDER_UUID,
        ourRef,
        isin,
        new BigDecimal(quantity),
        null,
        null,
        null,
        null,
        BUY,
        Instant.parse("2026-12-03T15:30:00Z"),
        null,
        clientName,
        null,
        null);
  }
}
