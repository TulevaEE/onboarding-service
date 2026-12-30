package ee.tuleva.onboarding.investment.transaction;

import static ee.tuleva.onboarding.investment.position.AccountType.LIABILITY;
import static ee.tuleva.onboarding.investment.position.AccountType.SECURITY;
import static ee.tuleva.onboarding.investment.report.ReportProvider.SEB;
import static ee.tuleva.onboarding.investment.report.ReportType.PENDING_TRANSACTIONS;
import static ee.tuleva.onboarding.investment.transaction.TradePrepPricingFixture.noResolvedPrices;
import static ee.tuleva.onboarding.tulevafund.TulevaFund.TUK75;
import static java.math.BigDecimal.ZERO;
import static org.assertj.core.api.Assertions.assertThat;

import ee.tuleva.onboarding.investment.InvestmentStackConfiguration;
import ee.tuleva.onboarding.investment.position.AccountType;
import ee.tuleva.onboarding.investment.position.FundPosition;
import ee.tuleva.onboarding.investment.position.FundPositionRepository;
import ee.tuleva.onboarding.investment.report.InvestmentReport;
import ee.tuleva.onboarding.investment.report.InvestmentReportRepository;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.context.annotation.Import;

@DataJpaTest
@Import({
  InvestmentStackConfiguration.class,
  PendingOrderImpactService.class,
  FundFillBookingReader.class,
  RegisterCorrectionRepository.class,
  UnsettledTradeReader.class
})
class FundFillsInTheSebReportIT {

  private static final LocalDate PREVIOUS_REPORT_DATE = LocalDate.of(2026, 12, 18);
  private static final LocalDate POSITION_DATE = LocalDate.of(2026, 12, 21);
  private static final LocalDate AS_OF_DATE = LocalDate.of(2026, 12, 22);
  private static final String INDEX_FUND = "IE00BFG1TM61";
  private static final String ETF = "IE000QWCYQT0";
  private static final String INDEX_FUND_REF = "DLA1300752";
  private static final String ETF_REF = "DLA1300753";
  private static final BigDecimal INDEX_FUND_BUY = new BigDecimal("4149013.00");
  private static final BigDecimal ETF_BUY = new BigDecimal("1598052.46");

  @Autowired PendingOrderImpactService service;
  @Autowired FundFillBookingReader reader;
  @Autowired FundPositionRepository fundPositionRepository;
  @Autowired InvestmentReportRepository reportRepository;
  @Autowired TransactionBatchRepository batchRepository;
  @Autowired TransactionOrderRepository orderRepository;
  @Autowired TransactionExecutionRepository executionRepository;
  @Autowired TransactionSettlementRepository settlementRepository;
  @Autowired RegisterCorrectionRepository correctionRepository;

  @BeforeEach
  void anIndexFundBuyFirstListedOnThePositionDate() {
    seedTradeList(
        purchase(INDEX_FUND_REF, INDEX_FUND, INDEX_FUND_BUY), purchase(ETF_REF, ETF, ETF_BUY));
    seedIndexFundBuy("5375.50");
    seedHolding(PREVIOUS_REPORT_DATE, INDEX_FUND, "100000.00");
  }

  @Test
  void aBuyTheReportBooksInItsUnitsAndPayables_reservesNoCashOnTopOfTheReport() {
    seedHolding(POSITION_DATE, INDEX_FUND, "105375.50");
    seedTradePayables(INDEX_FUND_BUY.add(ETF_BUY));

    var impact =
        service.calculate(
            TUK75,
            AS_OF_DATE,
            POSITION_DATE,
            noResolvedPrices(),
            Set.of(),
            reader.read(TUK75, POSITION_DATE, AS_OF_DATE));

    assertThat(impact.pendingBuys()).isEqualByComparingTo(ZERO);
    assertThat(impact.unreportedBuyValues()).isEmpty();
  }

  @Test
  void aBuyTheReportBooksInNeitherUnitsNorPayables_reservesItsCashAndAddsItsValue() {
    seedHolding(POSITION_DATE, INDEX_FUND, "100000.00");
    seedTradePayables(ETF_BUY);

    var impact =
        service.calculate(
            TUK75,
            AS_OF_DATE,
            POSITION_DATE,
            noResolvedPrices(),
            Set.of(),
            reader.read(TUK75, POSITION_DATE, AS_OF_DATE));

    assertThat(impact.pendingBuys()).isEqualByComparingTo(INDEX_FUND_BUY);
    assertThat(impact.unreportedBuyValues()).containsOnlyKeys(INDEX_FUND);
    assertThat(impact.unreportedBuyValues().get(INDEX_FUND)).isEqualByComparingTo(INDEX_FUND_BUY);
  }

  @Test
  void payablesNoOpenTradeExplains_stillReserveTheBuysCashAndLeaveItsValueToTheReport() {
    seedHolding(POSITION_DATE, INDEX_FUND, "105375.50");
    seedTradePayables(new BigDecimal("5000000.00"));

    var impact =
        service.calculate(
            TUK75,
            AS_OF_DATE,
            POSITION_DATE,
            noResolvedPrices(),
            Set.of(),
            reader.read(TUK75, POSITION_DATE, AS_OF_DATE));

    assertThat(impact.pendingBuys()).isEqualByComparingTo(INDEX_FUND_BUY);
    assertThat(impact.unreportedBuyValues()).isEmpty();
  }

  @Test
  void aBuyWhoseHoldingNeitherReportGivesAQuantityFor_reservesItsCashButAddsNoValue() {
    fundPositionRepository.deleteAllInBatch();
    seedHoldingWithoutQuantity(PREVIOUS_REPORT_DATE, INDEX_FUND);
    seedHoldingWithoutQuantity(POSITION_DATE, INDEX_FUND);
    seedTradePayables(ETF_BUY);

    var impact =
        service.calculate(
            TUK75,
            AS_OF_DATE,
            POSITION_DATE,
            noResolvedPrices(),
            Set.of(),
            reader.read(TUK75, POSITION_DATE, AS_OF_DATE));

    assertThat(impact.pendingBuys()).isEqualByComparingTo(INDEX_FUND_BUY);
    assertThat(impact.unreportedBuyValues()).isEmpty();
  }

  @Test
  void aFillWhoseHoldingThePreviousReportGivesNoQuantityFor_isNotReadAsShown() {
    fundPositionRepository.deleteAllInBatch();
    seedHoldingWithoutQuantity(PREVIOUS_REPORT_DATE, INDEX_FUND);
    seedHolding(POSITION_DATE, INDEX_FUND, "5375.50");
    seedTradePayables(INDEX_FUND_BUY.add(ETF_BUY));
    TransactionExecution fill =
        executionRepository.findByBrokerTransactionId(INDEX_FUND_REF).orElseThrow();

    var bookings = reader.read(TUK75, POSITION_DATE, AS_OF_DATE);

    assertThat(bookings.unitsOf(fill, InPositionReport.SHOWN_SO_THE_REPORT_CARRIES_ITS_CASH))
        .isEqualTo(InPositionReport.MAYBE_SHOWN_SO_A_PURCHASE_IS_RESERVED_AND_A_SALE_NOT_COUNTED);
  }

  @Test
  void aBuyWhoseHoldingAnEarlierDaysFillMayAlsoHaveMoved_reservesItsCashButAddsNoValue() {
    seedIndexFundBuy("DLA1300700", "5000.00", PREVIOUS_REPORT_DATE);
    seedHolding(POSITION_DATE, INDEX_FUND, "100000.00");
    seedTradePayables(ETF_BUY);

    var impact =
        service.calculate(
            TUK75,
            AS_OF_DATE,
            POSITION_DATE,
            noResolvedPrices(),
            Set.of(),
            reader.read(TUK75, POSITION_DATE, AS_OF_DATE));

    assertThat(impact.pendingBuys()).isEqualByComparingTo(INDEX_FUND_BUY);
    assertThat(impact.unreportedBuyValues()).isEmpty();
  }

  @Test
  void aBuyWhoseHoldingAnEarlierAlreadySettledFillMayAlsoHaveMoved_reservesItsCashButAddsNoValue() {
    seedIndexFundBuy(
        "DLA1300700",
        "5375.50",
        PREVIOUS_REPORT_DATE,
        OrderStatus.SETTLED,
        PREVIOUS_REPORT_DATE.plusDays(1));
    seedHolding(POSITION_DATE, INDEX_FUND, "100000.00");
    seedTradePayables(ETF_BUY);

    var impact =
        service.calculate(
            TUK75,
            AS_OF_DATE,
            POSITION_DATE,
            noResolvedPrices(),
            Set.of(),
            reader.read(TUK75, POSITION_DATE, AS_OF_DATE));

    assertThat(impact.pendingBuys()).isEqualByComparingTo(INDEX_FUND_BUY);
    assertThat(impact.unreportedBuyValues()).isEmpty();
  }

  @Test
  void aFillWhoseHoldingAnOlderFillUnsettledAtThePreviousReportMayAlsoHaveMoved_isNotReadAsShown() {
    seedIndexFundBuy(
        "DLA1300699",
        "5375.50",
        PREVIOUS_REPORT_DATE.minusDays(1),
        OrderStatus.EXECUTED,
        PREVIOUS_REPORT_DATE.plusDays(1));
    seedHolding(POSITION_DATE, INDEX_FUND, "105375.50");
    seedTradePayables(INDEX_FUND_BUY.add(ETF_BUY));
    TransactionExecution fill =
        executionRepository.findByBrokerTransactionId(INDEX_FUND_REF).orElseThrow();

    var bookings = reader.read(TUK75, POSITION_DATE, AS_OF_DATE);

    assertThat(bookings.unitsOf(fill, InPositionReport.SHOWN_SO_THE_REPORT_CARRIES_ITS_CASH))
        .isEqualTo(InPositionReport.MAYBE_SHOWN_SO_A_PURCHASE_IS_RESERVED_AND_A_SALE_NOT_COUNTED);
  }

  @Test
  void aFillWhoseOlderFillOfTheSameFundSettledBeforeThePreviousReport_isStillReadAsShown() {
    seedIndexFundBuy(
        "DLA1300699",
        "5375.50",
        PREVIOUS_REPORT_DATE.minusDays(2),
        OrderStatus.SETTLED,
        PREVIOUS_REPORT_DATE.minusDays(1));
    seedSettlement("DLA1300699", PREVIOUS_REPORT_DATE.minusDays(1));
    seedHolding(POSITION_DATE, INDEX_FUND, "105375.50");
    seedTradePayables(INDEX_FUND_BUY.add(ETF_BUY));
    TransactionExecution fill =
        executionRepository.findByBrokerTransactionId(INDEX_FUND_REF).orElseThrow();

    var bookings = reader.read(TUK75, POSITION_DATE, AS_OF_DATE);

    assertThat(
            bookings.unitsOf(
                fill,
                InPositionReport.MAYBE_SHOWN_SO_A_PURCHASE_IS_RESERVED_AND_A_SALE_NOT_COUNTED))
        .isEqualTo(InPositionReport.SHOWN_SO_THE_REPORT_CARRIES_ITS_CASH);
  }

  @Test
  void aFillWhoseOlderFillIsOverdueAndStillUnsettled_isNotReadAsShown() {
    seedIndexFundBuy(
        "DLA1300699",
        "5375.50",
        PREVIOUS_REPORT_DATE.minusDays(2),
        OrderStatus.EXECUTED,
        PREVIOUS_REPORT_DATE.minusDays(1));
    seedHolding(POSITION_DATE, INDEX_FUND, "105375.50");
    seedTradePayables(INDEX_FUND_BUY.add(ETF_BUY));
    TransactionExecution fill =
        executionRepository.findByBrokerTransactionId(INDEX_FUND_REF).orElseThrow();

    var bookings = reader.read(TUK75, POSITION_DATE, AS_OF_DATE);

    assertThat(bookings.unitsOf(fill, InPositionReport.SHOWN_SO_THE_REPORT_CARRIES_ITS_CASH))
        .isEqualTo(InPositionReport.MAYBE_SHOWN_SO_A_PURCHASE_IS_RESERVED_AND_A_SALE_NOT_COUNTED);
  }

  @Test
  void aFillWhoseOlderUnsettledFillHasNoReportedDate_isNotReadAsShown() {
    seedIndexFundBuy(
        "DLA1300699", "5375.50", null, OrderStatus.EXECUTED, PREVIOUS_REPORT_DATE.minusDays(1));
    seedHolding(POSITION_DATE, INDEX_FUND, "105375.50");
    seedTradePayables(INDEX_FUND_BUY.add(ETF_BUY));
    TransactionExecution fill =
        executionRepository.findByBrokerTransactionId(INDEX_FUND_REF).orElseThrow();

    var bookings = reader.read(TUK75, POSITION_DATE, AS_OF_DATE);

    assertThat(bookings.unitsOf(fill, InPositionReport.SHOWN_SO_THE_REPORT_CARRIES_ITS_CASH))
        .isEqualTo(InPositionReport.MAYBE_SHOWN_SO_A_PURCHASE_IS_RESERVED_AND_A_SALE_NOT_COUNTED);
  }

  @Test
  void aFillWhoseOlderFillSettledLaterThanExpectedOnThePreviousReportDate_isNotReadAsShown() {
    seedIndexFundBuy(
        "DLA1300699",
        "5375.50",
        PREVIOUS_REPORT_DATE.minusDays(2),
        OrderStatus.SETTLED,
        PREVIOUS_REPORT_DATE.minusDays(1));
    seedSettlement("DLA1300699", PREVIOUS_REPORT_DATE);
    seedHolding(POSITION_DATE, INDEX_FUND, "105375.50");
    seedTradePayables(INDEX_FUND_BUY.add(ETF_BUY));
    TransactionExecution fill =
        executionRepository.findByBrokerTransactionId(INDEX_FUND_REF).orElseThrow();

    var bookings = reader.read(TUK75, POSITION_DATE, AS_OF_DATE);

    assertThat(bookings.unitsOf(fill, InPositionReport.SHOWN_SO_THE_REPORT_CARRIES_ITS_CASH))
        .isEqualTo(InPositionReport.MAYBE_SHOWN_SO_A_PURCHASE_IS_RESERVED_AND_A_SALE_NOT_COUNTED);
  }

  @Test
  void aFillWhoseOlderFillsSettlementWasCorrectedOntoThePreviousReportDate_isNotReadAsShown() {
    seedIndexFundBuy(
        "DLA1300699",
        "5375.50",
        PREVIOUS_REPORT_DATE.minusDays(2),
        OrderStatus.SETTLED,
        PREVIOUS_REPORT_DATE.minusDays(1));
    seedSettlement("DLA1300699", PREVIOUS_REPORT_DATE.minusDays(1));
    correctActualSettlementDate(
        "DLA1300699", PREVIOUS_REPORT_DATE.minusDays(1), PREVIOUS_REPORT_DATE);
    seedHolding(POSITION_DATE, INDEX_FUND, "105375.50");
    seedTradePayables(INDEX_FUND_BUY.add(ETF_BUY));
    TransactionExecution fill =
        executionRepository.findByBrokerTransactionId(INDEX_FUND_REF).orElseThrow();

    var bookings = reader.read(TUK75, POSITION_DATE, AS_OF_DATE);

    assertThat(bookings.unitsOf(fill, InPositionReport.SHOWN_SO_THE_REPORT_CARRIES_ITS_CASH))
        .isEqualTo(InPositionReport.MAYBE_SHOWN_SO_A_PURCHASE_IS_RESERVED_AND_A_SALE_NOT_COUNTED);
  }

  @Test
  void aFillWhoseOlderFillsSettlementWasCorrectedToBeforeThePreviousReport_isStillReadAsShown() {
    seedIndexFundBuy(
        "DLA1300699",
        "5375.50",
        PREVIOUS_REPORT_DATE.minusDays(2),
        OrderStatus.SETTLED,
        PREVIOUS_REPORT_DATE.minusDays(1));
    seedSettlement("DLA1300699", PREVIOUS_REPORT_DATE);
    correctActualSettlementDate(
        "DLA1300699", PREVIOUS_REPORT_DATE, PREVIOUS_REPORT_DATE.minusDays(1));
    seedHolding(POSITION_DATE, INDEX_FUND, "105375.50");
    seedTradePayables(INDEX_FUND_BUY.add(ETF_BUY));
    TransactionExecution fill =
        executionRepository.findByBrokerTransactionId(INDEX_FUND_REF).orElseThrow();

    var bookings = reader.read(TUK75, POSITION_DATE, AS_OF_DATE);

    assertThat(
            bookings.unitsOf(
                fill,
                InPositionReport.MAYBE_SHOWN_SO_A_PURCHASE_IS_RESERVED_AND_A_SALE_NOT_COUNTED))
        .isEqualTo(InPositionReport.SHOWN_SO_THE_REPORT_CARRIES_ITS_CASH);
  }

  @Test
  void aBuyWhoseHoldingAnotherOrdersSameDayFillMayAlsoHaveMoved_reservesItsCashButAddsNoValue() {
    seedIndexFundBuy("DLA1300701", "5375.50", POSITION_DATE, OrderStatus.SETTLED, POSITION_DATE);
    seedHolding(POSITION_DATE, INDEX_FUND, "100000.00");
    seedTradePayables(ETF_BUY);

    var impact =
        service.calculate(
            TUK75,
            AS_OF_DATE,
            POSITION_DATE,
            noResolvedPrices(),
            Set.of(),
            reader.read(TUK75, POSITION_DATE, AS_OF_DATE));

    assertThat(impact.pendingBuys()).isEqualByComparingTo(INDEX_FUND_BUY);
    assertThat(impact.unreportedBuyValues()).isEmpty();
  }

  @Test
  void aBuyWhoseAmountSebCorrectedAfterTheListing_reservesItsWholeCorrectedCash() {
    BigDecimal corrected = INDEX_FUND_BUY.add(new BigDecimal("100000.00"));
    TransactionExecution fill =
        executionRepository.findByBrokerTransactionId(INDEX_FUND_REF).orElseThrow();
    fill.setTotalConsideration(corrected);
    executionRepository.saveAndFlush(fill);
    seedHolding(POSITION_DATE, INDEX_FUND, "105375.50");
    seedTradePayables(INDEX_FUND_BUY.add(ETF_BUY));

    var impact =
        service.calculate(
            TUK75,
            AS_OF_DATE,
            POSITION_DATE,
            noResolvedPrices(),
            Set.of(),
            reader.read(TUK75, POSITION_DATE, AS_OF_DATE));

    assertThat(impact.pendingBuys()).isEqualByComparingTo(corrected);
    assertThat(impact.unreportedBuyValues()).isEmpty();
  }

  @Test
  void aBuyWhoseAmountSebCorrectedAfterTheListing_warnsHowMuchCashIsReservedOnlyToBeSafe() {
    TransactionExecution fill =
        executionRepository.findByBrokerTransactionId(INDEX_FUND_REF).orElseThrow();
    fill.setTotalConsideration(new BigDecimal("4249013.00"));
    executionRepository.saveAndFlush(fill);
    seedHolding(POSITION_DATE, INDEX_FUND, "105375.50");
    seedTradePayables(INDEX_FUND_BUY.add(ETF_BUY));

    var impact =
        service.calculate(
            TUK75,
            AS_OF_DATE,
            POSITION_DATE,
            noResolvedPrices(),
            Set.of(),
            reader.read(TUK75, POSITION_DATE, AS_OF_DATE));

    assertThat(impact.warningsExceptFor(Set.of()))
        .containsExactly(
            new CalculationWarning(
                CalculationWarningType.UNCERTAIN_FUND_FILL,
                "⚠️ The position report may already carry this fund purchase, its cash is"
                    + " reserved anyway, so the cash after the trades may be understated by up to"
                    + " the amount: fund=TUK75, isin=IE00BFG1TM61, reference=DLA1300752,"
                    + " reportedDate=2026-12-21, amount=4249013.00"));
  }

  @Test
  void buysTheReportClearlyShowsOrLacks_warnOfNothing() {
    seedHolding(POSITION_DATE, INDEX_FUND, "100000.00");
    seedTradePayables(ETF_BUY);

    var impact =
        service.calculate(
            TUK75,
            AS_OF_DATE,
            POSITION_DATE,
            noResolvedPrices(),
            Set.of(),
            reader.read(TUK75, POSITION_DATE, AS_OF_DATE));

    assertThat(impact.warningsExceptFor(Set.of())).isEmpty();
  }

  @Test
  void aBuyAlreadyMarkedSettledWhoseCashTheReportCarries_isStillJudgedAgainstTheReport() {
    TransactionExecution fill =
        executionRepository.findByBrokerTransactionId(INDEX_FUND_REF).orElseThrow();
    TransactionOrder order = orderRepository.findById(fill.getOrderId()).orElseThrow();
    order.setOrderStatus(OrderStatus.SETTLED);
    orderRepository.saveAndFlush(order);
    seedHolding(POSITION_DATE, INDEX_FUND, "105375.50");
    seedTradePayables(INDEX_FUND_BUY.add(ETF_BUY));

    var bookings = reader.read(TUK75, POSITION_DATE, AS_OF_DATE);

    assertThat(
            bookings.cashOf(
                fill,
                InPositionReport.MAYBE_SHOWN_SO_A_PURCHASE_IS_RESERVED_AND_A_SALE_NOT_COUNTED))
        .isEqualTo(InPositionReport.SHOWN_SO_THE_REPORT_CARRIES_ITS_CASH);
  }

  @Test
  void aSaleAlreadyMarkedSettledWhoseUnitsTheReportStillHolds_stillReservesTheSoldUnits() {
    String soldFund = "IE00BKPTWY98";
    seedHolding(PREVIOUS_REPORT_DATE, soldFund, "50000.00");
    seedHolding(POSITION_DATE, soldFund, "50000.00");
    seedHolding(POSITION_DATE, INDEX_FUND, "105375.50");
    seedTradePayables(INDEX_FUND_BUY.add(ETF_BUY));
    seedIndexFundFill(
        soldFund,
        TransactionType.SELL,
        "DLA1300760",
        "1000.00",
        POSITION_DATE,
        OrderStatus.SETTLED,
        POSITION_DATE);

    var impact =
        service.calculate(
            TUK75,
            AS_OF_DATE,
            POSITION_DATE,
            noResolvedPrices(),
            Set.of(),
            reader.read(TUK75, POSITION_DATE, AS_OF_DATE));

    assertThat(impact.unreportedSellQuantities().get(soldFund)).isEqualByComparingTo("1000.00");
  }

  private void seedIndexFundBuy(String units) {
    seedIndexFundBuy(INDEX_FUND_REF, units, POSITION_DATE);
  }

  private void seedIndexFundBuy(String reference, String units, LocalDate reportedDate) {
    seedIndexFundBuy(
        reference, units, reportedDate, OrderStatus.EXECUTED, LocalDate.of(2026, 12, 23));
  }

  private void seedIndexFundBuy(
      String reference,
      String units,
      LocalDate reportedDate,
      OrderStatus status,
      LocalDate settlementDate) {
    seedIndexFundFill(
        INDEX_FUND, TransactionType.BUY, reference, units, reportedDate, status, settlementDate);
  }

  private void seedIndexFundFill(
      String isin,
      TransactionType side,
      String reference,
      String units,
      LocalDate reportedDate,
      OrderStatus status,
      LocalDate settlementDate) {
    TransactionBatch batch =
        batchRepository.save(TransactionBatch.builder().fund(TUK75).createdBy("test").build());
    TransactionOrder order =
        orderRepository.save(
            TransactionOrder.builder()
                .batch(batch)
                .fund(TUK75)
                .instrumentIsin(isin)
                .transactionType(side)
                .instrumentType(InstrumentType.FUND)
                .orderAmount(INDEX_FUND_BUY)
                .orderVenue(OrderVenue.SEB)
                .orderStatus(status)
                .orderTimestamp(Instant.parse("2026-12-17T07:58:50Z"))
                .expectedSettlementDate(settlementDate)
                .orderUuid(UUID.randomUUID())
                .build());
    executionRepository.saveAndFlush(
        TransactionExecution.builder()
            .orderId(order.getId())
            .brokerTransactionId(reference)
            .executionTimestamp(Instant.parse("2026-12-17T08:51:09Z"))
            .executedQuantity(new BigDecimal(units))
            .totalConsideration(INDEX_FUND_BUY)
            .scheduledSettlementDate(settlementDate)
            .source("SEB_OOTEL")
            .reportedDate(reportedDate)
            .build());
  }

  private void seedSettlement(String reference, LocalDate reportDate) {
    TransactionExecution execution =
        executionRepository.findByBrokerTransactionId(reference).orElseThrow();
    settlementRepository.saveAndFlush(
        TransactionSettlement.builder()
            .orderId(execution.getOrderId())
            .settledAt(reportDate.atTime(12, 0).toInstant(ZoneOffset.UTC))
            .reportDate(reportDate)
            .source(SettlementSource.PENDING_REPORT_ABSENCE)
            .build());
  }

  private void correctActualSettlementDate(String reference, LocalDate from, LocalDate to) {
    TransactionExecution execution =
        executionRepository.findByBrokerTransactionId(reference).orElseThrow();
    Instant approvedAt = AS_OF_DATE.atTime(8, 0).toInstant(ZoneOffset.UTC);
    correctionRepository.save(
        RegisterCorrection.builder()
            .correctionKind(RegisterCorrectionKind.ACTUAL_SETTLEMENT_DATE)
            .orderId(execution.getOrderId())
            .previousDate(from)
            .correctedDate(to)
            .reason("SEB settled on another day")
            .proposedBy("proposer@tuleva.ee")
            .proposedByName("Proposing Operator")
            .proposedAt(approvedAt)
            .approvedBy("approver@tuleva.ee")
            .approvedByName("Approving Operator")
            .approvedAt(approvedAt)
            .dashboardProposalId("proposal-" + reference)
            .operatorStatementId("statement-" + reference)
            .createdAt(approvedAt)
            .build());
  }

  private void seedHolding(LocalDate date, String isin, String units) {
    seedPosition(date, SECURITY, isin, isin, new BigDecimal(units), BigDecimal.ONE);
  }

  private void seedHoldingWithoutQuantity(LocalDate date, String isin) {
    seedPosition(date, SECURITY, isin, isin, null, INDEX_FUND_BUY);
  }

  private void seedTradePayables(BigDecimal payables) {
    seedPosition(
        POSITION_DATE,
        LIABILITY,
        "Total payables of unsettled transactions",
        null,
        null,
        payables.negate());
  }

  private void seedPosition(
      LocalDate date,
      AccountType type,
      String name,
      String isin,
      BigDecimal quantity,
      BigDecimal marketValue) {
    fundPositionRepository.save(
        FundPosition.builder()
            .navDate(date)
            .fund(TUK75)
            .accountType(type)
            .accountName(name)
            .accountId(isin)
            .quantity(quantity)
            .marketValue(marketValue)
            .currency("EUR")
            .createdAt(Instant.now())
            .updatedAt(Instant.now())
            .build());
  }

  @SafeVarargs
  private void seedTradeList(Map<String, Object>... trades) {
    var rawData = new ArrayList<Map<String, Object>>();
    rawData.add(
        Map.of("Fund Management Company:", "As of:", "Tuleva Fondid AS", POSITION_DATE.toString()));
    rawData.addAll(List.of(trades));
    reportRepository.save(
        InvestmentReport.builder()
            .provider(SEB)
            .reportType(PENDING_TRANSACTIONS)
            .reportDate(POSITION_DATE)
            .rawData(rawData)
            .metadata(Map.of())
            .createdAt(AS_OF_DATE.atTime(6, 0).toInstant(ZoneOffset.UTC))
            .build());
  }

  private static Map<String, Object> purchase(String ourRef, String isin, BigDecimal total) {
    var row = new HashMap<String, Object>();
    row.put("Our ref", ourRef);
    row.put("Client name", TUK75.getDisplayName());
    row.put("ISIN", isin);
    row.put("Quantity", new BigDecimal("100"));
    row.put("Price", new BigDecimal("10"));
    row.put("Total", total);
    row.put("Buy/Sell", "Buy");
    row.put("Trade date", "2026-12-17T08:51:09Z");
    row.put("Settlement date", "2026-12-23");
    return row;
  }
}
