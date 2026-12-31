package ee.tuleva.onboarding.investment.transaction;

import static ee.tuleva.onboarding.investment.epis.R45TransactionType.Direction.INFLOW;
import static ee.tuleva.onboarding.investment.epis.R45TransactionType.Direction.OUTFLOW;
import static ee.tuleva.onboarding.investment.transaction.InstrumentType.ETF;
import static ee.tuleva.onboarding.investment.transaction.OrderStatus.EXECUTED;
import static ee.tuleva.onboarding.investment.transaction.OrderStatus.SETTLED;
import static ee.tuleva.onboarding.investment.transaction.TransactionType.BUY;
import static ee.tuleva.onboarding.investment.transaction.TransactionType.SELL;
import static ee.tuleva.onboarding.ledger.SystemAccount.FUND_INVESTMENT_CASH_CLEARING;
import static ee.tuleva.onboarding.tulevafund.TulevaFund.TUK00;
import static ee.tuleva.onboarding.tulevafund.TulevaFund.TUK75;
import static ee.tuleva.onboarding.tulevafund.TulevaFund.TUV100;
import static java.util.UUID.randomUUID;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.context.annotation.FilterType.REGEX;

import ee.tuleva.onboarding.comparisons.fundvalue.PositionPriceResolver;
import ee.tuleva.onboarding.investment.epis.R45Row;
import ee.tuleva.onboarding.ledger.FundBankLedger;
import ee.tuleva.onboarding.ledger.TradeSettlementDetails;
import ee.tuleva.onboarding.ledger.UnclassifiedEntryDetails;
import ee.tuleva.onboarding.time.ClockConfig;
import ee.tuleva.onboarding.tulevafund.TulevaFund;
import jakarta.persistence.EntityManager;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.context.annotation.ComponentScan;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

@DataJpaTest
@Import({
  GatewayNettingIT.LedgerWriting.class,
  GatewayNetting.class,
  TradeSettlementsInTheBalanceReader.class,
  PendingOrderImpactService.class,
  ClockConfig.class
})
class GatewayNettingIT {

  @ComponentScan(
      basePackages = "ee.tuleva.onboarding.ledger",
      useDefaultFilters = false,
      includeFilters =
          @ComponentScan.Filter(
              type = REGEX,
              pattern =
                  "ee\\.tuleva\\.onboarding\\.ledger\\.(FundBankLedger|LedgerAccountService"
                      + "|LedgerTransactionService|UserUnitBalanceGuard"
                      + "|RegistrarCashFlowRepository|TradeSettlementBookings)"))
  static class LedgerWriting {}

  private static final String ISIN = "IE00BFG1TM61";
  private static final LocalDate REPORT_DATE = LocalDate.of(2026, 11, 19);
  private static final LocalDate TODAY = LocalDate.of(2026, 11, 20);
  private final Set<UUID> inTodaysReports = new HashSet<>();

  @Autowired GatewayNetting netting;
  @Autowired TradeSettlementsInTheBalanceReader settlementsReader;
  @Autowired PendingOrderImpactService pendingOrderImpactService;
  @MockitoBean PositionPriceResolver positionPriceResolver;
  @Autowired FundBankLedger fundBankLedger;
  @Autowired TransactionBatchRepository batchRepository;
  @Autowired TransactionOrderRepository orderRepository;
  @Autowired TransactionExecutionRepository executionRepository;
  @Autowired EntityManager entityManager;

  @Test
  void theReportsUnsettledTradesDropOnlyWhatTheBankBookedForRegisteredTradesSinceTheReportDate() {
    filled(BUY, "B-1", REPORT_DATE);
    bankBooks(TUK75, "B-1", "-120000.00", TODAY);
    filled(SELL, "S-1", REPORT_DATE);
    bankBooks(TUK75, "S-1", "200000.00", TODAY);
    bankBooks(TUK75, "NO-ORDER", "-30000.00", TODAY);

    var netted =
        settlementsReader
            .read(window(), FundFillBookings.none())
            .net(new UnsettledTrades(new BigDecimal("300000.00"), new BigDecimal("200000.00")));

    assertThat(netted.after().payables()).isEqualByComparingTo("180000.00");
    assertThat(netted.after().receivables()).isEqualByComparingTo("0.00");
    assertThat(netted.before())
        .isEqualTo(new UnsettledTrades(new BigDecimal("300000.00"), new BigDecimal("200000.00")));
  }

  @Test
  void aTradeExecutedAfterTheReportDateIsNotInTheReportsRowsSoItsSettlementLeavesThemAlone() {
    filled(BUY, "B-TODAY", TODAY);
    bankBooks(TUK75, "B-TODAY", "-50000.00", TODAY);
    var settledOrder = filled(BUY, "B-SETTLED", TODAY);
    settledOrder.setOrderStatus(SETTLED);
    orderRepository.save(settledOrder);
    bankBooks(TUK75, "B-SETTLED", "-40000.00", TODAY);

    var netted =
        settlementsReader
            .read(window(), FundFillBookings.none())
            .net(new UnsettledTrades(new BigDecimal("300000.00"), new BigDecimal("0.00")));

    assertThat(netted.after().payables()).isEqualByComparingTo("300000.00");
  }

  @Test
  void aFundBuyReportedOnTheReportDateIsReservedByItsOrderSoItsSettlementLeavesTheRowsAlone() {
    var order = filled(BUY, "FUND-BUY", REPORT_DATE);
    order.setInstrumentType(InstrumentType.FUND);
    orderRepository.save(order);
    bankBooks(TUK75, "FUND-BUY", "-60000.00", TODAY);

    var netted =
        settlementsReader
            .read(window(), FundFillBookings.none())
            .net(new UnsettledTrades(new BigDecimal("300000.00"), new BigDecimal("0.00")));

    assertThat(netted.after().payables()).isEqualByComparingTo("300000.00");
  }

  @Test
  void aFundBuyWhosePayableTheReportCarriesIsNettedAgainstThoseRowsOnceTheBankSettlesIt() {
    var order = filled(BUY, "FUND-BUY", REPORT_DATE);
    order.setInstrumentType(InstrumentType.FUND);
    orderRepository.save(order);
    bankBooks(TUK75, "FUND-BUY", "-60000.00", TODAY);
    var bookings = cashOf(order, InPositionReport.SHOWN_SO_THE_REPORT_CARRIES_ITS_CASH);

    var settlements = settlementsReader.read(window(), bookings);
    var pendingOrders =
        pendingOrderImpactService.calculate(
            TUK75,
            TODAY,
            REPORT_DATE,
            TradePrepPricingFixture.noResolvedPrices(),
            settlements.carriedByPendingFills(),
            bookings);

    assertThat(
            settlements
                .net(new UnsettledTrades(new BigDecimal("300000.00"), new BigDecimal("0.00")))
                .after()
                .payables())
        .isEqualByComparingTo("240000.00");
    assertThat(pendingOrders.pendingBuys()).isEqualByComparingTo("0");
  }

  @Test
  void aFundBuyWhosePayableTheReportLacksLeavesTheRowsAloneWhenTheBankSettlesIt() {
    var order = filled(BUY, "FUND-BUY", REPORT_DATE);
    order.setInstrumentType(InstrumentType.FUND);
    orderRepository.save(order);
    bankBooks(TUK75, "FUND-BUY", "-60000.00", TODAY);
    var bookings = cashOf(order, InPositionReport.NOT_YET_SHOWN_SO_THE_ORDER_CARRIES_ITS_CASH);

    var settlements = settlementsReader.read(window(), bookings);
    var pendingOrders =
        pendingOrderImpactService.calculate(
            TUK75,
            TODAY,
            REPORT_DATE,
            TradePrepPricingFixture.noResolvedPrices(),
            settlements.carriedByPendingFills(),
            bookings);

    assertThat(
            settlements
                .net(new UnsettledTrades(new BigDecimal("300000.00"), new BigDecimal("0.00")))
                .after()
                .payables())
        .isEqualByComparingTo("300000.00");
    assertThat(pendingOrders.pendingBuys()).isEqualByComparingTo("0");
    assertThat(pendingOrders.buysInTheBalance()).isEqualByComparingTo("50000");
  }

  @Test
  void aFundSaleWhoseReceivableTheReportLacksLeavesTheRowsAloneWhenTheBankSettlesIt() {
    var order = filled(SELL, "FUND-SELL", REPORT_DATE);
    order.setInstrumentType(InstrumentType.FUND);
    orderRepository.save(order);
    bankBooks(TUK75, "FUND-SELL", "100000.00", TODAY);

    var netted =
        settlementsReader
            .read(
                window(),
                cashOf(order, InPositionReport.NOT_YET_SHOWN_SO_THE_ORDER_CARRIES_ITS_CASH))
            .net(new UnsettledTrades(new BigDecimal("0.00"), new BigDecimal("200000.00")));

    assertThat(netted.after().receivables()).isEqualByComparingTo("200000.00");
  }

  @Test
  void aFundSaleWhoseUnitsTheReportMayStillHoldKeepsItsBankCreditOutOfTheBalance() {
    var order = filled(SELL, "FUND-SELL", REPORT_DATE);
    order.setInstrumentType(InstrumentType.FUND);
    orderRepository.save(order);
    bankBooks(TUK75, "FUND-SELL", "100000.00", TODAY);
    Long executionId =
        executionRepository.findByOrderIdIn(List.of(order.getId())).getFirst().getId();

    var settlements =
        settlementsReader.read(
            window(),
            new FundFillBookings(
                Map.of(executionId, InPositionReport.NOT_YET_SHOWN_SO_THE_ORDER_CARRIES_ITS_CASH),
                Map.of(
                    executionId,
                    InPositionReport
                        .MAYBE_SHOWN_SO_A_PURCHASE_IS_RESERVED_AND_A_SALE_NOT_COUNTED)));

    assertThat(settlements.carriedByPendingFills()).isEmpty();
    assertThat(settlements.unmatchedInflows()).isEqualByComparingTo("100000.00");
    assertThat(settlements.unmatched())
        .singleElement()
        .satisfies(
            withheld -> {
              assertThat(withheld.warning().type())
                  .isEqualTo(CalculationWarningType.UNMATCHED_TRADE_SETTLEMENT);
              assertThat(withheld.payload())
                  .containsEntry("reason", "SOLD_UNITS_MAY_STILL_BE_HELD")
                  .containsEntry("treatment", "EXCLUDED_FROM_THE_BALANCE");
            });
  }

  @Test
  void aFundSaleWhoseCashAndUnitsAreBothUncertainKeepsItsBankCreditOutOfTheBalance() {
    var order = filled(SELL, "FUND-SELL", REPORT_DATE);
    order.setInstrumentType(InstrumentType.FUND);
    orderRepository.save(order);
    bankBooks(TUK75, "FUND-SELL", "100000.00", TODAY);
    Long executionId =
        executionRepository.findByOrderIdIn(List.of(order.getId())).getFirst().getId();
    var uncertain = InPositionReport.MAYBE_SHOWN_SO_A_PURCHASE_IS_RESERVED_AND_A_SALE_NOT_COUNTED;

    var settlements =
        settlementsReader.read(
            window(),
            new FundFillBookings(Map.of(executionId, uncertain), Map.of(executionId, uncertain)));

    assertThat(settlements.unmatchedInflows()).isEqualByComparingTo("100000.00");
    assertThat(
            settlements
                .net(new UnsettledTrades(new BigDecimal("0.00"), new BigDecimal("200000.00")))
                .after()
                .receivables())
        .isEqualByComparingTo("200000.00");
  }

  @Test
  void aSameDayFundSaleTheBankAlreadyCredited_warnsOfNothingBecauseItsProceedsAreInTheBalance() {
    var order = sameDayFundSale();
    bankBooks(TUK75, "FUND-SELL", "50000.00", TODAY);
    var bookings =
        fundFill(
            order,
            InPositionReport.MAYBE_SHOWN_SO_A_PURCHASE_IS_RESERVED_AND_A_SALE_NOT_COUNTED,
            InPositionReport.SHOWN_SO_THE_REPORT_CARRIES_ITS_CASH);

    assertThat(uncertainFundFillWarnings(bookings)).isEmpty();
  }

  @Test
  void aSameDayFundSaleWhoseBankCreditIsKeptOut_warnsOfNothingBecauseTheCreditIsListedApart() {
    var order = sameDayFundSale();
    bankBooks(TUK75, "FUND-SELL", "50000.00", TODAY);
    var bookings =
        fundFill(
            order,
            InPositionReport.NOT_YET_SHOWN_SO_THE_ORDER_CARRIES_ITS_CASH,
            InPositionReport.MAYBE_SHOWN_SO_A_PURCHASE_IS_RESERVED_AND_A_SALE_NOT_COUNTED);

    assertThat(uncertainFundFillWarnings(bookings)).isEmpty();
  }

  @Test
  void aSameDayFundSaleTheBankHasNotCreditedYet_warnsThatItsProceedsAreLeftOut() {
    var order = sameDayFundSale();
    var bookings =
        fundFill(
            order,
            InPositionReport.MAYBE_SHOWN_SO_A_PURCHASE_IS_RESERVED_AND_A_SALE_NOT_COUNTED,
            InPositionReport.SHOWN_SO_THE_REPORT_CARRIES_ITS_CASH);

    assertThat(uncertainFundFillWarnings(bookings))
        .containsExactly(
            new CalculationWarning(
                CalculationWarningType.UNCERTAIN_FUND_FILL,
                "⚠️ The position report may already show this fund sale, its proceeds are left"
                    + " out, so the cash after the trades may be understated by up to the amount:"
                    + " fund=TUK75, isin=IE00BFG1TM61, reference=FUND-SELL,"
                    + " reportedDate=2026-11-19, amount=50000.00"));
  }

  @Test
  void aSameDayFundSaleSebListedWithoutATotal_warnsOfNothingBecauseNoCashWasHeldBack() {
    var order = sameDayFundSale();
    var fill = executionRepository.findByOrderIdIn(List.of(order.getId())).getFirst();
    fill.setTotalConsideration(null);
    executionRepository.saveAndFlush(fill);
    var bookings =
        fundFill(
            order,
            InPositionReport.MAYBE_SHOWN_SO_A_PURCHASE_IS_RESERVED_AND_A_SALE_NOT_COUNTED,
            InPositionReport.SHOWN_SO_THE_REPORT_CARRIES_ITS_CASH);

    assertThat(uncertainFundFillWarnings(bookings)).isEmpty();
  }

  @Test
  void aCreditedFundSaleTheReportMayLack_warnsHowMuchOfTheOtherReceivablesItsNettingTakes() {
    var order = sameDayFundSale();
    bankBooks(TUK75, "FUND-SELL", "50000.00", TODAY);
    var settlements =
        settlementsReader.read(
            window(),
            fundFill(
                order,
                InPositionReport.MAYBE_SHOWN_SO_A_PURCHASE_IS_RESERVED_AND_A_SALE_NOT_COUNTED,
                InPositionReport.SHOWN_SO_THE_REPORT_CARRIES_ITS_CASH));

    assertThat(
            settlements.uncertainSettlementWarnings(
                new UnsettledTrades(new BigDecimal("0.00"), new BigDecimal("80000.00"))))
        .containsExactly(
            new CalculationWarning(
                CalculationWarningType.UNCERTAIN_FUND_FILL,
                "⚠️ SEB credited a fund sale the position report may not show yet, the credit is"
                    + " netted against the report's receivables anyway, so the cash after the"
                    + " trades may be understated by up to the amount: fund=TUK75,"
                    + " references=[FUND-SELL], amount=50000.00"));
    assertThat(
            settlements.uncertainSettlementWarnings(
                new UnsettledTrades(new BigDecimal("0.00"), new BigDecimal("30000.00"))))
        .extracting(CalculationWarning::message)
        .singleElement()
        .asString()
        .endsWith("amount=30000.00");
    assertThat(
            settlements.uncertainSettlementWarnings(
                new UnsettledTrades(new BigDecimal("0.00"), new BigDecimal("0.00"))))
        .isEmpty();
  }

  @Test
  void aCreditedFundSaleTheReportClearlyShows_warnsOfNothingAboutItsNetting() {
    var order = sameDayFundSale();
    bankBooks(TUK75, "FUND-SELL", "50000.00", TODAY);
    var settlements =
        settlementsReader.read(
            window(),
            fundFill(
                order,
                InPositionReport.SHOWN_SO_THE_REPORT_CARRIES_ITS_CASH,
                InPositionReport.SHOWN_SO_THE_REPORT_CARRIES_ITS_CASH));

    assertThat(
            settlements.uncertainSettlementWarnings(
                new UnsettledTrades(new BigDecimal("0.00"), new BigDecimal("80000.00"))))
        .isEmpty();
  }

  @Test
  void aPaidFundBuyTheReportMayAlreadyCarry_warnsHowMuchOfItsPayableStaysReservedAnyway() {
    var order = sameDayFundBuy();
    bankBooks(TUK75, "FUND-BUY", "-50000.00", TODAY);
    var settlements =
        settlementsReader.read(
            window(),
            fundFill(
                order,
                InPositionReport.MAYBE_SHOWN_SO_A_PURCHASE_IS_RESERVED_AND_A_SALE_NOT_COUNTED,
                InPositionReport.SHOWN_SO_THE_REPORT_CARRIES_ITS_CASH));

    assertThat(
            settlements.uncertainSettlementWarnings(
                new UnsettledTrades(new BigDecimal("80000.00"), new BigDecimal("0.00"))))
        .containsExactly(
            new CalculationWarning(
                CalculationWarningType.UNCERTAIN_FUND_FILL,
                "⚠️ SEB paid a fund purchase the position report may already carry, the report's"
                    + " payables stay reserved anyway, so the cash after the trades may be"
                    + " understated by up to the amount: fund=TUK75, references=[FUND-BUY],"
                    + " amount=50000.00"));
    assertThat(
            settlements.uncertainSettlementWarnings(
                new UnsettledTrades(new BigDecimal("0.00"), new BigDecimal("0.00"))))
        .isEmpty();
  }

  @Test
  void aPaidFundBuyTheReportClearlyLacks_warnsOfNothingAboutItsPayable() {
    var order = sameDayFundBuy();
    bankBooks(TUK75, "FUND-BUY", "-50000.00", TODAY);
    var settlements =
        settlementsReader.read(
            window(),
            fundFill(
                order,
                InPositionReport.NOT_YET_SHOWN_SO_THE_ORDER_CARRIES_ITS_CASH,
                InPositionReport.NOT_YET_SHOWN_SO_THE_ORDER_CARRIES_ITS_CASH));

    assertThat(
            settlements.uncertainSettlementWarnings(
                new UnsettledTrades(new BigDecimal("80000.00"), new BigDecimal("0.00"))))
        .isEmpty();
  }

  private TransactionOrder sameDayFundBuy() {
    var order = filled(BUY, "FUND-BUY", REPORT_DATE);
    order.setInstrumentType(InstrumentType.FUND);
    return orderRepository.save(order);
  }

  private TransactionOrder sameDayFundSale() {
    var order = filled(SELL, "FUND-SELL", REPORT_DATE);
    order.setInstrumentType(InstrumentType.FUND);
    return orderRepository.save(order);
  }

  private FundFillBookings fundFill(
      TransactionOrder order, InPositionReport cash, InPositionReport units) {
    Long executionId =
        executionRepository.findByOrderIdIn(List.of(order.getId())).getFirst().getId();
    return new FundFillBookings(Map.of(executionId, cash), Map.of(executionId, units));
  }

  private List<CalculationWarning> uncertainFundFillWarnings(FundFillBookings bookings) {
    var settlements = settlementsReader.read(window(), bookings);
    return pendingOrderImpactService
        .calculate(
            TUK75,
            TODAY,
            REPORT_DATE,
            TradePrepPricingFixture.noResolvedPrices(),
            settlements.carriedByPendingFills(),
            bookings)
        .warningsExceptFor(settlements.settledByTheBank());
  }

  private FundFillBookings cashOf(TransactionOrder order, InPositionReport cash) {
    Long executionId =
        executionRepository.findByOrderIdIn(List.of(order.getId())).getFirst().getId();
    return new FundFillBookings(Map.of(executionId, cash), Map.of());
  }

  @Test
  void anOrderExecutedTodayWhoseSettlementTheBankBookedBeforeTheRegisterMarkedItIsCountedOnce() {
    filled(BUY, "B-TODAY", TODAY);
    bankBooks(TUK75, "B-TODAY", "-50000.00", TODAY);
    var settlements = settlementsReader.read(window(), FundFillBookings.none());

    var pendingOrders =
        pendingOrderImpactService.calculate(
            TUK75,
            TODAY,
            REPORT_DATE,
            TradePrepPricingFixture.noResolvedPrices(),
            settlements.carriedByPendingFills(),
            FundFillBookings.none());

    assertThat(pendingOrders.pendingBuys()).isEqualByComparingTo("0");
    assertThat(pendingOrders.buysInTheBalance()).isEqualByComparingTo("50000");
    assertThat(
            settlements
                .net(new UnsettledTrades(new BigDecimal("300000.00"), new BigDecimal("0.00")))
                .after()
                .payables())
        .isEqualByComparingTo("300000.00");
  }

  @Test
  void aSettlementBookedTodayFromAReportProcessedAfterTheBalancesIsNotNetted() {
    filled(BUY, "B-1", REPORT_DATE);
    bankBooksAfterTheBalance(TUK75, "B-1", "-120000.00", TODAY);

    var netted =
        settlementsReader
            .read(window(), FundFillBookings.none())
            .net(new UnsettledTrades(new BigDecimal("300000.00"), new BigDecimal("0.00")));

    assertThat(netted.after().payables()).isEqualByComparingTo("300000.00");
  }

  @Test
  void aSentSaleDueTodayStillReservesItsUnits() {
    sentSale("600", TODAY);

    assertThat(unitsReservedForSales()).isEqualByComparingTo("600");
  }

  @Test
  void anOverdueSentSaleStillReservesItsUnits() {
    sentSale("600", TODAY.minusDays(2));

    assertThat(unitsReservedForSales()).isEqualByComparingTo("600");
  }

  @Test
  void anOverdueSentSaleIsValuedAtTheRunsPriceForARowWithoutUnits() {
    sentSale("600", TODAY.minusDays(2));

    assertThat(
            pendingOrderImpactService
                .calculate(
                    TUK75,
                    TODAY,
                    REPORT_DATE,
                    new TradePrepPricing.FreshestPerInstrument(
                        Map.of(
                            ISIN,
                            new TradePrepPrice.ManualPrice(
                                new PriceOverride(ISIN, new BigDecimal("50"), "Issuer's NAV")))),
                    Set.of(),
                    FundFillBookings.none())
                .unreportedSellValues()
                .get(ISIN))
        .isEqualByComparingTo("30000");
  }

  @Test
  void anExecutedSaleWhoseFillTheReportDoesNotShowYetReservesTheFill() {
    saleWithFill(OrderStatus.EXECUTED, "600", "300", TODAY);

    assertThat(unitsReservedForSales()).isEqualByComparingTo("300");
  }

  @Test
  void anExecutedSaleWhoseFillTheReportShowsReservesNothing() {
    saleWithFill(OrderStatus.EXECUTED, "600", "300", REPORT_DATE);

    assertThat(unitsReservedForSales()).isEqualByComparingTo("0");
  }

  @Test
  void aPartlyFilledSaleInsideItsSettlementWindowReservesTheUnitsStillToBeSold() {
    saleWithFill(OrderStatus.EXECUTED, "600", "200", REPORT_DATE.minusDays(1), TODAY);

    assertThat(unitsReservedForSales()).isEqualByComparingTo("400");
  }

  @Test
  void aCancelledSaleReservesOnlyTheFillTheReportDoesNotShowYet() {
    saleWithFill(OrderStatus.CANCELLED, "600", "200", TODAY);

    assertThat(unitsReservedForSales()).isEqualByComparingTo("200");
  }

  private void saleWithFill(
      OrderStatus status, String orderQuantity, String fillQuantity, LocalDate reported) {
    saleWithFill(status, orderQuantity, fillQuantity, reported, REPORT_DATE);
  }

  private void saleWithFill(
      OrderStatus status,
      String orderQuantity,
      String fillQuantity,
      LocalDate reported,
      LocalDate expectedSettlement) {
    TransactionBatch batch =
        batchRepository.save(TransactionBatch.builder().fund(TUK75).createdBy("test").build());
    TransactionOrder order =
        orderRepository.save(
            TransactionOrder.builder()
                .batch(batch)
                .fund(TUK75)
                .instrumentIsin(ISIN)
                .transactionType(SELL)
                .instrumentType(InstrumentType.FUND)
                .orderQuantity(new BigDecimal(orderQuantity))
                .orderVenue(OrderVenue.SEB)
                .orderStatus(status)
                .orderTimestamp(Instant.parse("2026-11-18T08:00:00Z"))
                .expectedSettlementDate(expectedSettlement)
                .build());
    executionRepository.save(
        TransactionExecution.builder()
            .orderId(order.getId())
            .brokerTransactionId("FILL-" + status)
            .executionTimestamp(Instant.parse("2026-11-18T10:00:00Z"))
            .executedQuantity(new BigDecimal(fillQuantity))
            .totalConsideration(new BigDecimal("10000"))
            .source("SEB_OOTEL")
            .reportedDate(reported)
            .build());
    entityManager.flush();
  }

  private BigDecimal unitsReservedForSales() {
    return pendingOrderImpactService
        .calculate(
            TUK75,
            TODAY,
            REPORT_DATE,
            TradePrepPricingFixture.noResolvedPrices(),
            Set.of(),
            FundFillBookings.none())
        .unreportedSellQuantities()
        .getOrDefault(ISIN, BigDecimal.ZERO);
  }

  private void sentSale(String quantity, LocalDate expectedSettlement) {
    TransactionBatch batch =
        batchRepository.save(TransactionBatch.builder().fund(TUK75).createdBy("test").build());
    orderRepository.save(
        TransactionOrder.builder()
            .batch(batch)
            .fund(TUK75)
            .instrumentIsin(ISIN)
            .transactionType(SELL)
            .instrumentType(InstrumentType.FUND)
            .orderQuantity(new BigDecimal(quantity))
            .orderVenue(OrderVenue.SEB)
            .orderStatus(OrderStatus.SENT)
            .orderTimestamp(Instant.parse("2026-11-18T08:00:00Z"))
            .expectedSettlementDate(expectedSettlement)
            .build());
    entityManager.flush();
  }

  @Test
  void bookingsOnTheReportDateOrForAnotherFundOrStillPendingAreNotNetted() {
    bankBooks(TUK75, "ON-P", "-10000.00", REPORT_DATE);
    bankBooks(TUK00, "OTHER", "-20000.00", TODAY);
    UUID pending = bankBooks(TUK75, "PENDING", "-30000.00", TODAY);
    var window =
        new NettingWindow(TUK75, REPORT_DATE, TODAY, Set.of(pending), Set.copyOf(inTodaysReports));

    var netted =
        settlementsReader
            .read(window, FundFillBookings.none())
            .net(new UnsettledTrades(new BigDecimal("100000.00"), new BigDecimal("0.00")));

    assertThat(netted.after().payables()).isEqualByComparingTo("100000.00");
  }

  @Test
  void aSettlementWithNoRegisteredTradeThatFitsItIsNotNettedButListed() {
    bankBooks(TUK75, "NO-ORDER", "-30000.00", TODAY);
    filled(SELL, "WRONG-SIDE", REPORT_DATE);
    bankBooks(TUK75, "WRONG-SIDE", "-20000.00", TODAY);

    var settlements = settlementsReader.read(window(), FundFillBookings.none());

    assertThat(
            settlements
                .net(new UnsettledTrades(new BigDecimal("300000.00"), new BigDecimal("0.00")))
                .after()
                .payables())
        .isEqualByComparingTo("300000.00");
    assertThat(settlements.unmatched())
        .extracting(unmatched -> unmatched.booking().brokerReference())
        .containsExactlyInAnyOrder("NO-ORDER", "WRONG-SIDE");
  }

  @Test
  void aCreditTheLedgerCouldNotClassifyIsLeftOutOfTheBalanceAndListed() {
    bankBooksUnclassified(TUK75, "200000.00", TODAY);
    UUID stillPending = bankBooksUnclassified(TUK75, "50000.00", TODAY);
    bankBooksUnclassified(TUK75, "-10000.00", TODAY);
    bankBooksUnclassified(TUK75, "70000.00", REPORT_DATE);
    var window =
        new NettingWindow(
            TUK75, REPORT_DATE, TODAY, Set.of(stillPending), Set.copyOf(inTodaysReports));

    var settlements = settlementsReader.read(window, FundFillBookings.none());

    assertThat(settlements.unmatchedInflows()).isEqualByComparingTo("200000.00");
    assertThat(settlements.unmatched())
        .singleElement()
        .satisfies(
            unmatched -> {
              assertThat(unmatched.payload())
                  .isEqualTo(
                      Map.of(
                          "bookingDate",
                          TODAY.toString(),
                          "cash",
                          "200000.00",
                          "treatment",
                          "EXCLUDED_FROM_THE_BALANCE",
                          "reason",
                          "NOT_CLASSIFIED"));
              assertThat(unmatched.warning())
                  .isEqualTo(
                      new CalculationWarning(
                          CalculationWarningType.UNCLASSIFIED_BANK_CREDIT,
                          "⚠️ SEB booked a credit the ledger could not classify, its cash is left"
                              + " out of the balance: fund=TUK75, bookingDate=2026-11-20,"
                              + " amount=200000.00"));
            });
  }

  @Test
  void twoBookingsForOneTradeAreBothUnexplainedSoNeitherClearsAPayable() {
    filled(BUY, "A", REPORT_DATE);
    filled(BUY, "B", REPORT_DATE);
    bankBooks(TUK75, "A", "-50000.00", TODAY);
    bankBooks(TUK75, "A", "-50000.00", TODAY);

    var settlements = settlementsReader.read(window(), FundFillBookings.none());

    assertThat(
            settlements
                .net(new UnsettledTrades(new BigDecimal("100000.00"), new BigDecimal("0.00")))
                .after()
                .payables())
        .isEqualByComparingTo("100000.00");
    assertThat(settlements.unmatched()).hasSize(2);
  }

  @Test
  void eachSideStopsAtZeroWhenTheBankBookedMoreThanTheReportShowed() {
    filled(BUY, "BIG-BUY", REPORT_DATE);
    filled(SELL, "BIG-SELL", REPORT_DATE);
    bankBooks(TUK75, "BIG-BUY", "-500000.00", TODAY);
    bankBooks(TUK75, "BIG-SELL", "90000.00", TODAY);

    var netted =
        settlementsReader
            .read(window(), FundFillBookings.none())
            .net(new UnsettledTrades(new BigDecimal("300000.00"), new BigDecimal("50000.00")));

    assertThat(netted.after().payables()).isEqualByComparingTo("0");
    assertThat(netted.after().receivables()).isEqualByComparingTo("0");
  }

  @Test
  void r45RowsSettlingTodayReserveTheirWholeOutflowWhateverWasPaidTodayAndTheirInflowsDoNotCount() {
    var window = new NettingWindow(TUV100, REPORT_DATE, TODAY, Set.of(), Set.of());
    payout(TUV100, "70000.00", TODAY, "38888888888, Osakute lunastamine");
    payout(TUV100, "10000.00", TODAY, "38888888888, Osakute vahetamine");
    payout(TUV100, "5000.00", REPORT_DATE, "38888888888, Osakute lunastamine");
    payout(TUV100, "9000.00", TODAY, "38888888888, Fondipensioni maksete lunastamine");

    var netted =
        netting.r45(
            window,
            List.of(
                new R45Row(OUTFLOW, new BigDecimal("100000.00"), TODAY),
                new R45Row(INFLOW, new BigDecimal("40000.00"), TODAY),
                new R45Row(OUTFLOW, new BigDecimal("30000.00"), TODAY.plusDays(3)),
                new R45Row(INFLOW, new BigDecimal("25000.00"), TODAY.plusDays(3)),
                new R45Row(OUTFLOW, new BigDecimal("8000.00"), null),
                new R45Row(INFLOW, new BigDecimal("6000.00"), null),
                new R45Row(OUTFLOW, new BigDecimal("50000.00"), REPORT_DATE)));

    assertThat(netted.before()).isEqualByComparingTo("67000.00");
    assertThat(netted.after()).isEqualByComparingTo("113000.00");
  }

  @Test
  void laterR45RowsReserveOnlyTheOutflowBeyondTheirInflow() {
    var window = new NettingWindow(TUV100, REPORT_DATE, TODAY, Set.of(), Set.of());

    var netted =
        netting.r45(
            window,
            List.of(
                new R45Row(OUTFLOW, new BigDecimal("30000.00"), TODAY.plusDays(1)),
                new R45Row(INFLOW, new BigDecimal("45000.00"), TODAY.plusDays(2))));

    assertThat(netted.after()).isEqualByComparingTo("0");
  }

  private void payout(TulevaFund fund, String amount, LocalDate day, String remittance) {
    fundBankLedger.recordRegistrarPayout(
        fund, new BigDecimal(amount).negate(), randomUUID(), day, remittance);
    entityManager.flush();
  }

  private TransactionOrder filled(
      TransactionType side, String brokerReference, LocalDate reported) {
    TransactionBatch batch =
        batchRepository.save(TransactionBatch.builder().fund(TUK75).createdBy("test").build());
    TransactionOrder order =
        orderRepository.save(
            TransactionOrder.builder()
                .batch(batch)
                .fund(TUK75)
                .instrumentIsin(ISIN)
                .transactionType(side)
                .instrumentType(ETF)
                .orderQuantity(new BigDecimal("1000"))
                .orderVenue(OrderVenue.SEB)
                .orderUuid(UUID.randomUUID())
                .orderStatus(EXECUTED)
                .orderTimestamp(reported.atStartOfDay(java.time.ZoneOffset.UTC).toInstant())
                .expectedSettlementDate(reported.plusDays(2))
                .build());
    executionRepository.save(
        TransactionExecution.builder()
            .orderId(order.getId())
            .brokerTransactionId(brokerReference)
            .executionTimestamp(Instant.parse("2026-11-19T10:00:00Z"))
            .executedQuantity(new BigDecimal("1000"))
            .totalConsideration(new BigDecimal("50000"))
            .source("SEB_OOTEL")
            .reportedDate(reported)
            .build());
    entityManager.flush();
    return order;
  }

  private NettingWindow window() {
    return new NettingWindow(TUK75, REPORT_DATE, TODAY, Set.of(), Set.copyOf(inTodaysReports));
  }

  private UUID bankBooks(TulevaFund fund, String brokerReference, String cash, LocalDate day) {
    UUID externalReference = bankBooksAfterTheBalance(fund, brokerReference, cash, day);
    inTodaysReports.add(externalReference);
    return externalReference;
  }

  private UUID bankBooksUnclassified(TulevaFund fund, String cash, LocalDate day) {
    UUID externalReference = randomUUID();
    fundBankLedger.recordUnclassifiedBankEntry(
        fund,
        new BigDecimal(cash),
        externalReference,
        FUND_INVESTMENT_CASH_CLEARING,
        day,
        new UnclassifiedEntryDetails(null, null, "unreadable remittance", "TRAD"));
    entityManager.flush();
    inTodaysReports.add(externalReference);
    return externalReference;
  }

  private UUID bankBooksAfterTheBalance(
      TulevaFund fund, String brokerReference, String cash, LocalDate day) {
    UUID externalReference = randomUUID();
    fundBankLedger.recordTradeSettlement(
        fund,
        new BigDecimal(cash),
        new BigDecimal("1000"),
        externalReference,
        FUND_INVESTMENT_CASH_CLEARING,
        new TradeSettlementDetails(
            brokerReference, ISIN, "TICK", "test instrument", BigDecimal.ONE),
        day);
    entityManager.flush();
    return externalReference;
  }
}
