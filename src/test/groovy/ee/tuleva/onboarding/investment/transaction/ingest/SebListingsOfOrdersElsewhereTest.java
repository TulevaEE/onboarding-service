package ee.tuleva.onboarding.investment.transaction.ingest;

import static ee.tuleva.onboarding.investment.report.ReportProvider.SEB;
import static ee.tuleva.onboarding.investment.report.ReportType.PENDING_TRANSACTIONS;
import static ee.tuleva.onboarding.investment.transaction.InstrumentType.ETF;
import static ee.tuleva.onboarding.investment.transaction.TransactionType.BUY;
import static ee.tuleva.onboarding.tulevafund.TulevaFund.TKF100;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.BDDMockito.given;

import ee.tuleva.onboarding.investment.report.InvestmentReport;
import ee.tuleva.onboarding.investment.report.InvestmentReportService;
import ee.tuleva.onboarding.investment.transaction.TransactionOrder;
import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class SebListingsOfOrdersElsewhereTest {

  private static final UUID ORDER_UUID = UUID.fromString("00000000-0000-0000-0000-000000000702");
  private static final UUID OTHER_ORDER_UUID =
      UUID.fromString("00000000-0000-0000-0000-000000000701");
  private static final String TKF100_CLIENT = "Tuleva Täiendav Kogumisfond";

  @Mock private InvestmentReportService reportService;

  private SebListingsOfOrdersElsewhere listings() {
    return new SebListingsOfOrdersElsewhere(
        reportService, new SebPendingTransactionExtractor(), new SebClientNameToFundResolver());
  }

  private void givenLatestReport(Map<String, Object>... rows) {
    given(reportService.getLatestReport(SEB, PENDING_TRANSACTIONS))
        .willReturn(
            Optional.of(
                InvestmentReport.builder()
                    .reportDate(LocalDate.of(2026, 12, 4))
                    .rawData(List.of(rows))
                    .build()));
  }

  @Test
  void latestReportListsTheOrderOnAnotherInstrument_describesThatListing() {
    givenLatestReport(row(ORDER_UUID, "DLA2", "IE000O58J820", "900", "Buy", TKF100_CLIENT));

    assertThat(listings().latestOf(order()))
        .contains(
            "SEB's pending report of 2026-12-04 lists it as BUY IE000O58J820 900 (Our ref DLA2)");
  }

  @Test
  void largeQuantityReadBackInExponentForm_isDescribedInFull() {
    givenLatestReport(row(ORDER_UUID, "DLA2", "IE000O58J820", "1.0E7", "Buy", TKF100_CLIENT));

    assertThat(listings().latestOf(order()))
        .contains(
            "SEB's pending report of 2026-12-04 lists it as BUY IE000O58J820 10000000"
                + " (Our ref DLA2)");
  }

  @Test
  void latestReportListsTheOrderOnAnotherFundsAccount_namesTheAccountAndTheMissingRef() {
    givenLatestReport(
        row(ORDER_UUID, "", "IE000F60HVH9", "1500", "Buy", "Tuleva III Samba Pensionifond"));

    assertThat(listings().latestOf(order()))
        .contains(
            "SEB's pending report of 2026-12-04 lists it as BUY IE000F60HVH9 1500 on the account"
                + " of Tuleva III Samba Pensionifond (Our ref not given yet)");
  }

  @Test
  void onePieceOnAnotherInstrument_isFoundBesideAPieceThatOnlyLacksOurRef() {
    givenLatestReport(
        row(ORDER_UUID, "", "IE000F60HVH9", "1000", "Buy", TKF100_CLIENT),
        row(ORDER_UUID, "DLA2", "IE000O58J820", "5000", "Buy", TKF100_CLIENT));

    assertThat(listings().latestOf(order()))
        .contains(
            "SEB's pending report of 2026-12-04 lists it as BUY IE000O58J820 5000 (Our ref DLA2)");
  }

  @Test
  void latestReportListsTheOrderedTradeWithoutOurRefYet_isNoListingElsewhere() {
    givenLatestReport(row(ORDER_UUID, "", "IE000F60HVH9", "1500", "Buy", TKF100_CLIENT));

    assertThat(listings().latestOf(order())).isEmpty();
  }

  @Test
  void latestReportListsAnotherOrderOnThisOrdersInstrument_isNoListingOfThisOrder() {
    givenLatestReport(row(OTHER_ORDER_UUID, "DLA1", "IE000O58J820", "1500", "Buy", TKF100_CLIENT));

    assertThat(listings().latestOf(order())).isEmpty();
  }

  @Test
  void latestReportRowWithoutASide_isAnIncompleteRowNotAListingElsewhere() {
    givenLatestReport(row(ORDER_UUID, "DLA2", "IE000F60HVH9", "1500", null, TKF100_CLIENT));

    assertThat(listings().latestOf(order())).isEmpty();
  }

  @Test
  void noPendingReportYet_isNoListingElsewhere() {
    given(reportService.getLatestReport(SEB, PENDING_TRANSACTIONS)).willReturn(Optional.empty());

    assertThat(listings().latestOf(order())).isEmpty();
  }

  private static TransactionOrder order() {
    return TransactionOrder.builder()
        .id(702L)
        .fund(TKF100)
        .instrumentIsin("IE000F60HVH9")
        .transactionType(BUY)
        .instrumentType(ETF)
        .orderUuid(ORDER_UUID)
        .build();
  }

  private static Map<String, Object> row(
      UUID clientRef, String ourRef, String isin, String quantity, String side, String client) {
    Map<String, Object> row = new LinkedHashMap<>();
    row.put("Client ref", clientRef.toString());
    row.put("Our ref", ourRef);
    row.put("ISIN", isin);
    row.put("Quantity", quantity);
    if (side != null) {
      row.put("Buy/Sell", side);
    }
    row.put("Client name", client);
    return row;
  }
}
