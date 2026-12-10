package ee.tuleva.onboarding.investment.transaction.ingest;

import static ee.tuleva.onboarding.investment.report.ReportProvider.SEB;
import static ee.tuleva.onboarding.investment.report.ReportType.PENDING_TRANSACTIONS;
import static ee.tuleva.onboarding.investment.transaction.OrderStatus.CANCELLED;
import static ee.tuleva.onboarding.investment.transaction.OrderStatus.EXECUTED;
import static ee.tuleva.onboarding.investment.transaction.OrderStatus.SENT;
import static ee.tuleva.onboarding.investment.transaction.TransactionType.BUY;
import static ee.tuleva.onboarding.investment.transaction.TransactionType.SELL;
import static ee.tuleva.onboarding.tulevafund.TulevaFund.TKF100;
import static ee.tuleva.onboarding.tulevafund.TulevaFund.TUV100;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.verifyNoInteractions;

import ee.tuleva.onboarding.investment.report.InvestmentReport;
import ee.tuleva.onboarding.investment.report.InvestmentReportService;
import ee.tuleva.onboarding.investment.transaction.OrderStatus;
import ee.tuleva.onboarding.investment.transaction.TransactionExecution;
import ee.tuleva.onboarding.investment.transaction.TransactionExecutionRepository;
import ee.tuleva.onboarding.investment.transaction.TransactionOrder;
import ee.tuleva.onboarding.investment.transaction.TransactionOrderRepository;
import ee.tuleva.onboarding.investment.transaction.TransactionType;
import ee.tuleva.onboarding.tulevafund.TulevaFund;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class UnexecutedPendingTradesTest {

  private static final LocalDate TRADE_DAY = LocalDate.of(2026, 12, 3);
  private static final String TRADED_AT = "2026-12-03T10:09:01Z";
  private static final String AMUNDI_USA = "IE000F60HVH9";
  private static final String VANGUARD_NORTH_AMERICA = "IE000O58J820";
  private static final String BNP_EUROPE = "LU1291099718";

  @Mock private InvestmentReportService reportService;
  @Mock private TransactionOrderRepository orderRepository;
  @Mock private TransactionExecutionRepository executionRepository;

  private final AtomicLong orderIds = new AtomicLong();

  private UnexecutedPendingTrades trades() {
    return new UnexecutedPendingTrades(
        new SebTradeListLookup(reportService),
        new SebPendingTransactionExtractor(),
        new SebClientNameToFundResolver(),
        orderRepository,
        executionRepository);
  }

  @Test
  void buysSebListsWithoutOurRefForSentOrdersWithNoExecution_countAsTheirQuantities() {
    TransactionOrder amundi = ourOrder(TKF100, AMUNDI_USA, BUY, SENT);
    TransactionOrder vanguard = ourOrder(TKF100, VANGUARD_NORTH_AMERICA, BUY, SENT);
    TransactionOrder bnp = ourOrder(TKF100, BNP_EUROPE, BUY, SENT);
    pendingReport(
        TRADE_DAY,
        TRADE_DAY,
        row(vanguard, "16904", TRADED_AT),
        row(bnp, "4853", TRADED_AT),
        row(amundi, "9884", TRADED_AT));
    recorded(amundi);
    recorded(vanguard);
    recorded(bnp);

    assertThat(trades().quantitiesByIsin(TKF100, TRADE_DAY))
        .isEqualTo(
            Map.of(
                AMUNDI_USA, new BigDecimal("9884"),
                VANGUARD_NORTH_AMERICA, new BigDecimal("16904"),
                BNP_EUROPE, new BigDecimal("4853")));
  }

  @Test
  void aPendingReportSentADayLaterThanItsAsOfDate_isStillFound() {
    TransactionOrder amundi = ourOrder(TKF100, AMUNDI_USA, BUY, SENT);
    given(reportService.getReport(SEB, PENDING_TRANSACTIONS, TRADE_DAY))
        .willReturn(Optional.empty());
    pendingReport(TRADE_DAY.plusDays(1), TRADE_DAY, row(amundi, "9884", TRADED_AT));
    recorded(amundi);

    assertThat(trades().quantitiesByIsin(TKF100, TRADE_DAY))
        .isEqualTo(Map.of(AMUNDI_USA, new BigDecimal("9884")));
  }

  @Test
  void aSellSebListsForAnOrderWithNoExecution_countsAsANegativeQuantity() {
    TransactionOrder sale = ourOrder(TUV100, AMUNDI_USA, SELL, SENT);
    pendingReport(TRADE_DAY, TRADE_DAY, row(sale, "1200", TRADED_AT));
    recorded(sale);

    assertThat(trades().quantitiesByIsin(TUV100, TRADE_DAY))
        .isEqualTo(Map.of(AMUNDI_USA, new BigDecimal("-1200")));
  }

  @Test
  void aSellSebListsWithANegativeQuantity_countsTheSameAsAPositiveOne() {
    TransactionOrder sale = ourOrder(TUV100, AMUNDI_USA, SELL, SENT);
    pendingReport(TRADE_DAY, TRADE_DAY, row(sale, "-1200", TRADED_AT));
    recorded(sale);

    assertThat(trades().quantitiesByIsin(TUV100, TRADE_DAY))
        .isEqualTo(Map.of(AMUNDI_USA, new BigDecimal("-1200")));
  }

  @Test
  void piecesOfOneOrder_addUp() {
    TransactionOrder buy = ourOrder(TKF100, AMUNDI_USA, BUY, SENT);
    pendingReport(TRADE_DAY, TRADE_DAY, row(buy, "4000", TRADED_AT), row(buy, "5884", TRADED_AT));
    recorded(buy);

    assertThat(trades().quantitiesByIsin(TKF100, TRADE_DAY))
        .isEqualTo(Map.of(AMUNDI_USA, new BigDecimal("9884")));
  }

  @Test
  void anOrderWithOnePieceRecorded_countsOnlyThePieceNotYetRecorded() {
    TransactionOrder buy = ourOrder(TKF100, AMUNDI_USA, BUY, EXECUTED);
    pendingReport(TRADE_DAY, TRADE_DAY, row(buy, "4000", TRADED_AT), row(buy, "5884", TRADED_AT));
    recorded(buy, "4000");

    assertThat(trades().quantitiesByIsin(TKF100, TRADE_DAY))
        .isEqualTo(Map.of(AMUNDI_USA, new BigDecimal("5884")));
  }

  @Test
  void anOrderWhoseWholeListedQuantityIsRecorded_isNotCountedAgain() {
    TransactionOrder buy = ourOrder(TKF100, AMUNDI_USA, BUY, EXECUTED);
    pendingReport(TRADE_DAY, TRADE_DAY, row(buy, "9884", TRADED_AT));
    recorded(buy, "9884");

    assertThat(trades().quantitiesByIsin(TKF100, TRADE_DAY)).isEmpty();
  }

  @Test
  void aCancelledOrderSebListsAnyway_isNotCounted() {
    TransactionOrder cancelled = ourOrder(TKF100, AMUNDI_USA, BUY, CANCELLED);
    pendingReport(TRADE_DAY, TRADE_DAY, row(cancelled, "9884", TRADED_AT));

    assertThat(trades().quantitiesByIsin(TKF100, TRADE_DAY)).isEmpty();
    verifyNoInteractions(executionRepository);
  }

  @Test
  void aRowWhoseClientNameIsAnotherFund_isNotCountedForTheOrder() {
    TransactionOrder buy = ourOrder(TKF100, AMUNDI_USA, BUY, SENT);
    Map<String, Object> namedForTuv100 = row(buy, "9884", TRADED_AT);
    namedForTuv100.put("Client name", TUV100.getDisplayName());
    Map<String, Object> namedForTkf100 = row(buy, "100", TRADED_AT);
    namedForTkf100.put("Client name", TKF100.getDisplayName());
    pendingReport(TRADE_DAY, TRADE_DAY, namedForTuv100, namedForTkf100);
    recorded(buy);

    assertThat(trades().quantitiesByIsin(TKF100, TRADE_DAY))
        .isEqualTo(Map.of(AMUNDI_USA, new BigDecimal("100")));
  }

  @Test
  void aClientRefThatIsNotOneOfOurOrders_isNotCounted() {
    UUID unknown = UUID.randomUUID();
    pendingReport(TRADE_DAY, TRADE_DAY, row(unknown, AMUNDI_USA, "BUY", "9884", TRADED_AT));
    given(orderRepository.findByOrderUuid(unknown)).willReturn(Optional.empty());

    assertThat(trades().quantitiesByIsin(TKF100, TRADE_DAY)).isEmpty();
  }

  @Test
  void anotherFundsOrder_isNotCountedForThisFund() {
    TransactionOrder tuv100Buy = ourOrder(TUV100, AMUNDI_USA, BUY, SENT);
    pendingReport(TRADE_DAY, TRADE_DAY, row(tuv100Buy, "9884", TRADED_AT));

    assertThat(trades().quantitiesByIsin(TKF100, TRADE_DAY)).isEmpty();
    verifyNoInteractions(executionRepository);
  }

  @Test
  void aRowWhoseIsinOrSideIsNotTheOrders_isNotCounted() {
    TransactionOrder buy = ourOrder(TKF100, AMUNDI_USA, BUY, SENT);
    pendingReport(
        TRADE_DAY,
        TRADE_DAY,
        row(buy.getOrderUuid(), BNP_EUROPE, "BUY", "9884", TRADED_AT),
        row(buy.getOrderUuid(), AMUNDI_USA, "SELL", "9884", TRADED_AT));

    assertThat(trades().quantitiesByIsin(TKF100, TRADE_DAY)).isEmpty();
    verifyNoInteractions(executionRepository);
  }

  @Test
  void aTradeAfterTheReconciledDay_isNotCounted() {
    TransactionOrder buy = order(TKF100, AMUNDI_USA, BUY, SENT);
    pendingReport(TRADE_DAY, TRADE_DAY, row(buy, "9884", "2026-12-03T22:30:00Z"));

    assertThat(trades().quantitiesByIsin(TKF100, TRADE_DAY)).isEmpty();
    verifyNoInteractions(orderRepository);
  }

  @Test
  void aRowWithoutClientRefQuantityOrTradeDate_isNotCounted() {
    TransactionOrder buy = order(TKF100, AMUNDI_USA, BUY, SENT);
    Map<String, Object> noClientRef = row(buy, "9884", TRADED_AT);
    noClientRef.remove("Client ref");
    Map<String, Object> noQuantity = row(buy, "9884", TRADED_AT);
    noQuantity.remove("Quantity");
    Map<String, Object> noTradeDate = row(buy, "9884", TRADED_AT);
    noTradeDate.remove("Trade date");
    pendingReport(TRADE_DAY, TRADE_DAY, noClientRef, noQuantity, noTradeDate);

    assertThat(trades().quantitiesByIsin(TKF100, TRADE_DAY)).isEmpty();
    verifyNoInteractions(orderRepository);
  }

  @Test
  void noPendingReportAsOfTheReconciledDay_explainsNothing() {
    assertThat(trades().quantitiesByIsin(TKF100, TRADE_DAY)).isEmpty();
    verifyNoInteractions(orderRepository);
  }

  @Test
  void aStoredReportWhoseAsOfHeaderIsAnotherDay_explainsNothing() {
    TransactionOrder buy = order(TKF100, AMUNDI_USA, BUY, SENT);
    pendingReport(TRADE_DAY, TRADE_DAY.minusDays(1), row(buy, "9884", TRADED_AT));

    assertThat(trades().quantitiesByIsin(TKF100, TRADE_DAY)).isEmpty();
    verifyNoInteractions(orderRepository);
  }

  private TransactionOrder order(
      TulevaFund fund, String isin, TransactionType side, OrderStatus status) {
    return TransactionOrder.builder()
        .id(orderIds.incrementAndGet())
        .fund(fund)
        .instrumentIsin(isin)
        .transactionType(side)
        .orderStatus(status)
        .orderUuid(UUID.randomUUID())
        .build();
  }

  private TransactionOrder ourOrder(
      TulevaFund fund, String isin, TransactionType side, OrderStatus status) {
    TransactionOrder order = order(fund, isin, side, status);
    given(orderRepository.findByOrderUuid(order.getOrderUuid())).willReturn(Optional.of(order));
    return order;
  }

  private void recorded(TransactionOrder order, String... executedQuantities) {
    given(executionRepository.findAllByOrderId(order.getId()))
        .willReturn(
            List.of(executedQuantities).stream()
                .map(
                    quantity ->
                        TransactionExecution.builder()
                            .orderId(order.getId())
                            .executedQuantity(new BigDecimal(quantity))
                            .build())
                .toList());
  }

  @SafeVarargs
  private void pendingReport(
      LocalDate storedUnder, LocalDate asOfDate, Map<String, Object>... rows) {
    given(reportService.getReport(SEB, PENDING_TRANSACTIONS, storedUnder))
        .willReturn(Optional.of(report(storedUnder, asOfDate, List.of(rows))));
  }

  private static InvestmentReport report(
      LocalDate storedUnder, LocalDate asOfDate, List<Map<String, Object>> rows) {
    return InvestmentReport.builder()
        .provider(SEB)
        .reportType(PENDING_TRANSACTIONS)
        .reportDate(storedUnder)
        .rawData(rows)
        .metadata(Map.of("asOfDate", asOfDate.toString()))
        .createdAt(Instant.parse("2026-12-04T07:00:00Z"))
        .build();
  }

  private static Map<String, Object> row(TransactionOrder order, String quantity, String tradedAt) {
    return row(
        order.getOrderUuid(),
        order.getInstrumentIsin(),
        order.getTransactionType().name(),
        quantity,
        tradedAt);
  }

  private static Map<String, Object> row(
      UUID clientRef, String isin, String side, String quantity, String tradedAt) {
    Map<String, Object> row = new HashMap<>();
    row.put("Client ref", clientRef.toString());
    row.put("Our ref", "");
    row.put("ISIN", isin);
    row.put("Quantity", quantity);
    row.put("Buy/Sell", side);
    row.put("Trade date", tradedAt);
    row.put("Settlement date", "2026-12-07");
    return row;
  }
}
