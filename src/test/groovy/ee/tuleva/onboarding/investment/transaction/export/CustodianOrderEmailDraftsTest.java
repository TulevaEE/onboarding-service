package ee.tuleva.onboarding.investment.transaction.export;

import static ee.tuleva.onboarding.investment.transaction.InstrumentType.FUND;
import static ee.tuleva.onboarding.investment.transaction.OrderType.MOC;
import static ee.tuleva.onboarding.investment.transaction.OrderVenue.SEB;
import static ee.tuleva.onboarding.investment.transaction.TransactionType.BUY;
import static ee.tuleva.onboarding.investment.transaction.export.ExportFile.GENERIC_ORDERS;
import static ee.tuleva.onboarding.investment.transaction.export.ExportFile.SEB_FUND;
import static ee.tuleva.onboarding.investment.transaction.export.ExportFile.UUID_WORKBOOK;
import static ee.tuleva.onboarding.tulevafund.TulevaFund.TUK00;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

import ee.tuleva.onboarding.investment.transaction.TransactionOrder;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class CustodianOrderEmailDraftsTest {

  private static final CustodianOrderEmailProperties.Venue SEB_FUND_DESK =
      new CustodianOrderEmailProperties.Venue(
          List.of("funds@seb.example"),
          List.of(),
          "Tuleva fund orders {date}",
          "Please find attached Tuleva fund orders.");
  private static final CustodianOrderEmailProperties.Venue SEB_CUSTODY =
      new CustodianOrderEmailProperties.Venue(
          List.of("custody@seb.example"), List.of(), null, null);

  private final DraftDay day =
      new DraftDay(
          LocalDate.parse("2026-11-26"),
          FileStamp.firstPackage(Instant.parse("2026-11-26T08:50:00Z")),
          List.of(
              TransactionOrder.builder()
                  .fund(TUK00)
                  .instrumentIsin("LU00SEB001")
                  .transactionType(BUY)
                  .instrumentType(FUND)
                  .orderVenue(SEB)
                  .orderType(MOC)
                  .orderAmount(new BigDecimal("75000"))
                  .orderUuid(UUID.randomUUID())
                  .build()),
          Map.of(
              GENERIC_ORDERS, new byte[] {9},
              SEB_FUND, new byte[] {1, 2},
              UUID_WORKBOOK, new byte[] {7, 8}));

  @Test
  void draftsEachEmailTheDaysFilesWouldBeSentIn_inSendingOrder_evenWithOrderEmailsSwitchedOff() {
    var switchedOff =
        new CustodianOrderEmailProperties(
            false, List.of("funds@tuleva.ee"), null, null, SEB_FUND_DESK, SEB_CUSTODY);
    var drafts = new CustodianOrderEmailDrafts(new CustodianOrderMessageFactory(switchedOff));

    assertThat(drafts.of(day))
        .extracting(OrderEmailDraft::kind, OrderEmailDraft::to, OrderEmailDraft::problems)
        .containsExactly(
            tuple(OrderEmail.SEB_FUND, List.of("funds@seb.example"), List.of()),
            tuple(OrderEmail.UUID, List.of("custody@seb.example"), List.of()));
  }
}
