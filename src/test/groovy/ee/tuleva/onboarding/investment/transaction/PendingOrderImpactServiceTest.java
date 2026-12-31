package ee.tuleva.onboarding.investment.transaction;

import static ee.tuleva.onboarding.investment.transaction.CalculationWarningType.UNCERTAIN_FUND_FILL;
import static ee.tuleva.onboarding.investment.transaction.InPositionReport.MAYBE_SHOWN_SO_A_PURCHASE_IS_RESERVED_AND_A_SALE_NOT_COUNTED;
import static ee.tuleva.onboarding.investment.transaction.InPositionReport.NOT_YET_SHOWN_SO_THE_ORDER_CARRIES_ITS_CASH;
import static ee.tuleva.onboarding.investment.transaction.InPositionReport.SHOWN_SO_THE_REPORT_CARRIES_ITS_CASH;
import static ee.tuleva.onboarding.investment.transaction.TradePrepPricingFixture.noResolvedPrices;
import static ee.tuleva.onboarding.tulevafund.TulevaFund.TUV100;
import static java.math.BigDecimal.ZERO;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.verifyNoInteractions;

import ee.tuleva.onboarding.comparisons.fundvalue.PositionPriceResolver;
import ee.tuleva.onboarding.comparisons.fundvalue.ResolvedPrice;
import ee.tuleva.onboarding.investment.transaction.TradePrepPrice.ManualPrice;
import ee.tuleva.onboarding.investment.transaction.TradePrepPricing.FreshestPerInstrument;
import ee.tuleva.onboarding.investment.transaction.TradePrepPricing.OnCommonDate;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class PendingOrderImpactServiceTest {

  private static final ZoneId TALLINN = ZoneId.of("Europe/Tallinn");
  private static final LocalDate AS_OF_DATE = LocalDate.of(2026, 2, 10);
  private static final LocalDate POSITION_DATE = AS_OF_DATE.minusDays(1);

  @Mock private TransactionOrderRepository orderRepository;
  @Mock private TransactionExecutionRepository executionRepository;
  @Mock private PositionPriceResolver positionPriceResolver;

  @InjectMocks private PendingOrderImpactService service;

  @Test
  void withNoUnsettledOrders_hasNoImpact() {
    given(orderRepository.findUnsettledOrders(TUV100, AS_OF_DATE)).willReturn(List.of());

    var impact =
        service.calculate(
            TUV100,
            AS_OF_DATE,
            POSITION_DATE,
            noResolvedPrices(),
            Set.of(),
            FundFillBookings.none());

    assertThat(impact).isEqualTo(PendingOrderImpact.none());
  }

  @Test
  void valuesASentEtfBuyAtTheLatestPriceAndReservesItsCash() {
    given(orderRepository.findUnsettledOrders(TUV100, AS_OF_DATE))
        .willReturn(
            List.of(
                order(
                    1L,
                    "IE00A",
                    TransactionType.BUY,
                    InstrumentType.ETF,
                    OrderStatus.SENT,
                    new BigDecimal("100"),
                    new BigDecimal("4000"))));
    given(executionRepository.findByOrderIdIn(List.of(1L))).willReturn(List.of());
    given(positionPriceResolver.resolve("IE00A", AS_OF_DATE))
        .willReturn(Optional.of(ResolvedPrice.builder().usedPrice(new BigDecimal("50")).build()));

    var impact =
        service.calculate(
            TUV100,
            AS_OF_DATE,
            POSITION_DATE,
            noResolvedPrices(),
            Set.of(),
            FundFillBookings.none());

    assertThat(impact.unreportedBuyValues())
        .containsExactly(Map.entry("IE00A", new BigDecimal("5000")));
    assertThat(impact.unreportedBuyQuantities()).isEmpty();
    assertThat(impact.pendingBuys()).isEqualByComparingTo(new BigDecimal("5000"));
    assertThat(impact.pendingSells()).isEqualByComparingTo(ZERO);
  }

  @Test
  void valuesASentEtfBuyAtTheRunsManualPriceInsteadOfTheIndexPrice() {
    given(orderRepository.findUnsettledOrders(TUV100, AS_OF_DATE))
        .willReturn(
            List.of(
                order(
                    1L,
                    "IE00A",
                    TransactionType.BUY,
                    InstrumentType.ETF,
                    OrderStatus.SENT,
                    new BigDecimal("100"),
                    new BigDecimal("4000"))));
    given(executionRepository.findByOrderIdIn(List.of(1L))).willReturn(List.of());
    var manual = new PriceOverride("IE00A", new BigDecimal("42"), "Issuer's NAV");

    var impact =
        service.calculate(
            TUV100,
            AS_OF_DATE,
            POSITION_DATE,
            new FreshestPerInstrument(Map.of("IE00A", new ManualPrice(manual))),
            Set.of(),
            FundFillBookings.none());

    assertThat(impact.unreportedBuyValues())
        .containsExactly(Map.entry("IE00A", new BigDecimal("4200")));
    assertThat(impact.pendingBuys()).isEqualByComparingTo(new BigDecimal("4200"));
    verifyNoInteractions(positionPriceResolver);
  }

  @Test
  void anInstrumentOnlyAPendingOrderHoldsIsPricedForTheCommandsDateUnderTheCommonDateRule() {
    given(orderRepository.findUnsettledOrders(TUV100, AS_OF_DATE))
        .willReturn(
            List.of(
                order(
                    1L,
                    "IE00A",
                    TransactionType.BUY,
                    InstrumentType.ETF,
                    OrderStatus.SENT,
                    new BigDecimal("100"),
                    new BigDecimal("4000"))));
    given(executionRepository.findByOrderIdIn(List.of(1L))).willReturn(List.of());
    given(positionPriceResolver.resolve("IE00A", AS_OF_DATE))
        .willReturn(Optional.of(ResolvedPrice.builder().usedPrice(new BigDecimal("50")).build()));

    var impact =
        service.calculate(
            TUV100,
            AS_OF_DATE,
            POSITION_DATE,
            new OnCommonDate(Map.of(), AS_OF_DATE.minusDays(10)),
            Set.of(),
            FundFillBookings.none());

    assertThat(impact.pendingBuys()).isEqualByComparingTo(new BigDecimal("5000"));
  }

  @Test
  void valuesASentFundBuyAtItsOrderAmount() {
    given(orderRepository.findUnsettledOrders(TUV100, AS_OF_DATE))
        .willReturn(
            List.of(
                order(
                    1L,
                    "IE00FUND",
                    TransactionType.BUY,
                    InstrumentType.FUND,
                    OrderStatus.SENT,
                    null,
                    new BigDecimal("53000"))));
    given(executionRepository.findByOrderIdIn(List.of(1L))).willReturn(List.of());

    var impact =
        service.calculate(
            TUV100,
            AS_OF_DATE,
            POSITION_DATE,
            noResolvedPrices(),
            Set.of(),
            FundFillBookings.none());

    assertThat(impact.unreportedBuyValues())
        .containsExactly(Map.entry("IE00FUND", new BigDecimal("53000")));
    assertThat(impact.unreportedBuyQuantities()).isEmpty();
    assertThat(impact.pendingBuys()).isEqualByComparingTo(new BigDecimal("53000"));
  }

  @Test
  void recordsASentSellAsAnUnreportedSaleValueAndAnIncomingReceipt() {
    givenASaleInBothQueries(
        order(
            1L,
            "IE00A",
            TransactionType.SELL,
            InstrumentType.ETF,
            OrderStatus.SENT,
            new BigDecimal("20"),
            new BigDecimal("1000")));
    given(executionRepository.findByOrderIdIn(List.of(1L))).willReturn(List.of());
    given(positionPriceResolver.resolve("IE00A", AS_OF_DATE))
        .willReturn(Optional.of(ResolvedPrice.builder().usedPrice(new BigDecimal("50")).build()));

    var impact =
        service.calculate(
            TUV100,
            AS_OF_DATE,
            POSITION_DATE,
            noResolvedPrices(),
            Set.of(),
            FundFillBookings.none());

    assertThat(impact.unreportedSellValues())
        .containsExactly(Map.entry("IE00A", new BigDecimal("1000")));
    assertThat(impact.unreportedBuyValues()).isEmpty();
    assertThat(impact.unreportedBuyQuantities()).isEmpty();
    assertThat(impact.pendingSells()).isEqualByComparingTo(new BigDecimal("1000"));
    assertThat(impact.pendingBuys()).isEqualByComparingTo(ZERO);
  }

  @Test
  void aSentOrderWithNoFillsIsSynthesizedEvenIfItWasPlacedBeforeThePositionReport() {
    given(orderRepository.findUnsettledOrders(TUV100, AS_OF_DATE))
        .willReturn(
            List.of(
                order(
                    1L,
                    "IE00A",
                    TransactionType.BUY,
                    InstrumentType.ETF,
                    OrderStatus.SENT,
                    new BigDecimal("100"),
                    new BigDecimal("5000"),
                    POSITION_DATE)));
    given(executionRepository.findByOrderIdIn(List.of(1L))).willReturn(List.of());

    var impact =
        service.calculate(
            TUV100,
            AS_OF_DATE,
            POSITION_DATE,
            noResolvedPrices(),
            Set.of(),
            FundFillBookings.none());

    assertThat(impact.unreportedBuyValues())
        .containsExactly(Map.entry("IE00A", new BigDecimal("5000")));
    assertThat(impact.unreportedBuyQuantities()).isEmpty();
    assertThat(impact.pendingBuys()).isEqualByComparingTo(new BigDecimal("5000"));
  }

  @Test
  void anExecutedOrderTradedAfterThePositionReportIsSynthesizedLikeAnySentOne() {
    given(orderRepository.findUnsettledOrders(TUV100, AS_OF_DATE))
        .willReturn(
            List.of(
                order(
                    1L,
                    "IE00FUND",
                    TransactionType.BUY,
                    InstrumentType.FUND,
                    OrderStatus.EXECUTED,
                    null,
                    new BigDecimal("300000"),
                    AS_OF_DATE)));
    given(executionRepository.findByOrderIdIn(List.of(1L)))
        .willReturn(
            List.of(
                TransactionExecution.builder()
                    .orderId(1L)
                    .executedQuantity(new BigDecimal("15000"))
                    .totalConsideration(new BigDecimal("300000"))
                    .reportedDate(AS_OF_DATE)
                    .build()));

    var impact =
        service.calculate(
            TUV100,
            AS_OF_DATE,
            POSITION_DATE,
            noResolvedPrices(),
            Set.of(),
            FundFillBookings.none());

    assertThat(impact.unreportedBuyValues())
        .containsExactly(Map.entry("IE00FUND", new BigDecimal("300000")));
    assertThat(impact.pendingBuys()).isEqualByComparingTo(new BigDecimal("300000"));
  }

  @Test
  void anExecutedOrderTheCustodianHasReportedIsLeftEntirelyToTheSebPositionReport() {
    given(orderRepository.findUnsettledOrders(TUV100, AS_OF_DATE))
        .willReturn(
            List.of(
                order(
                    1L,
                    "IE00A",
                    TransactionType.BUY,
                    InstrumentType.ETF,
                    OrderStatus.EXECUTED,
                    new BigDecimal("100"),
                    new BigDecimal("4000"),
                    POSITION_DATE)));
    given(executionRepository.findByOrderIdIn(List.of(1L)))
        .willReturn(
            List.of(
                TransactionExecution.builder()
                    .orderId(1L)
                    .executedQuantity(new BigDecimal("100"))
                    .totalConsideration(new BigDecimal("4123.45"))
                    .reportedDate(POSITION_DATE)
                    .build()));

    var impact =
        service.calculate(
            TUV100,
            AS_OF_DATE,
            POSITION_DATE,
            noResolvedPrices(),
            Set.of(),
            FundFillBookings.none());

    assertThat(impact.pendingBuys()).isEqualByComparingTo(ZERO);
    assertThat(impact.unreportedBuyValues()).isEmpty();
    assertThat(impact.unreportedBuyQuantities()).isEmpty();
  }

  @Test
  void sumsPartialExecutionsOfTheSameOrder() {
    given(orderRepository.findUnsettledOrders(TUV100, AS_OF_DATE))
        .willReturn(
            List.of(
                order(
                    1L,
                    "IE00A",
                    TransactionType.BUY,
                    InstrumentType.ETF,
                    OrderStatus.EXECUTED,
                    new BigDecimal("100"),
                    new BigDecimal("4000"))));
    given(executionRepository.findByOrderIdIn(List.of(1L)))
        .willReturn(
            List.of(
                TransactionExecution.builder()
                    .orderId(1L)
                    .executedQuantity(new BigDecimal("60"))
                    .totalConsideration(new BigDecimal("2000"))
                    .reportedDate(AS_OF_DATE)
                    .build(),
                TransactionExecution.builder()
                    .orderId(1L)
                    .executedQuantity(new BigDecimal("40"))
                    .totalConsideration(new BigDecimal("1500"))
                    .reportedDate(AS_OF_DATE)
                    .build()));

    var impact =
        service.calculate(
            TUV100,
            AS_OF_DATE,
            POSITION_DATE,
            noResolvedPrices(),
            Set.of(),
            FundFillBookings.none());

    assertThat(impact.pendingBuys()).isEqualByComparingTo(new BigDecimal("3500"));
  }

  @Test
  void aPartiallyFilledEtfBuyStillReservesTheUnfilledRemainder() {
    given(orderRepository.findUnsettledOrders(TUV100, AS_OF_DATE))
        .willReturn(
            List.of(
                order(
                    1L,
                    "IE00A",
                    TransactionType.BUY,
                    InstrumentType.ETF,
                    OrderStatus.EXECUTED,
                    new BigDecimal("100"),
                    new BigDecimal("5000"))));
    given(executionRepository.findByOrderIdIn(List.of(1L)))
        .willReturn(
            List.of(
                TransactionExecution.builder()
                    .orderId(1L)
                    .executedQuantity(new BigDecimal("30"))
                    .totalConsideration(new BigDecimal("1500"))
                    .reportedDate(AS_OF_DATE)
                    .build()));
    given(positionPriceResolver.resolve("IE00A", AS_OF_DATE))
        .willReturn(Optional.of(ResolvedPrice.builder().usedPrice(new BigDecimal("50")).build()));

    var impact =
        service.calculate(
            TUV100,
            AS_OF_DATE,
            POSITION_DATE,
            noResolvedPrices(),
            Set.of(),
            FundFillBookings.none());

    assertThat(impact.pendingBuys()).isEqualByComparingTo(new BigDecimal("5000"));
  }

  @Test
  void valuesTheSynthesizedPositionAtExactlyTheCashItReserves() {
    given(orderRepository.findUnsettledOrders(TUV100, AS_OF_DATE))
        .willReturn(
            List.of(
                order(
                    1L,
                    "IE00A",
                    TransactionType.BUY,
                    InstrumentType.ETF,
                    OrderStatus.EXECUTED,
                    new BigDecimal("100"),
                    new BigDecimal("5000"))));
    given(executionRepository.findByOrderIdIn(List.of(1L)))
        .willReturn(
            List.of(
                TransactionExecution.builder()
                    .orderId(1L)
                    .executedQuantity(new BigDecimal("30"))
                    .totalConsideration(new BigDecimal("1200"))
                    .reportedDate(AS_OF_DATE)
                    .build()));
    given(positionPriceResolver.resolve("IE00A", AS_OF_DATE))
        .willReturn(Optional.of(ResolvedPrice.builder().usedPrice(new BigDecimal("50")).build()));

    var impact =
        service.calculate(
            TUV100,
            AS_OF_DATE,
            POSITION_DATE,
            noResolvedPrices(),
            Set.of(),
            FundFillBookings.none());

    assertThat(impact.pendingBuys()).isEqualByComparingTo(new BigDecimal("4700"));
    assertThat(impact.unreportedBuyValues())
        .containsExactly(Map.entry("IE00A", new BigDecimal("4700")));
  }

  @Test
  void aPartiallyFilledFundBuyStillReservesTheUnfilledRemainder() {
    given(orderRepository.findUnsettledOrders(TUV100, AS_OF_DATE))
        .willReturn(
            List.of(
                order(
                    1L,
                    "IE00FUND",
                    TransactionType.BUY,
                    InstrumentType.FUND,
                    OrderStatus.EXECUTED,
                    null,
                    new BigDecimal("100000"))));
    given(executionRepository.findByOrderIdIn(List.of(1L)))
        .willReturn(
            List.of(
                TransactionExecution.builder()
                    .orderId(1L)
                    .totalConsideration(new BigDecimal("30000"))
                    .reportedDate(AS_OF_DATE)
                    .build()));

    var impact =
        service.calculate(
            TUV100,
            AS_OF_DATE,
            POSITION_DATE,
            noResolvedPrices(),
            Set.of(),
            FundFillBookings.none());

    assertThat(impact.pendingBuys()).isEqualByComparingTo(new BigDecimal("100000"));
  }

  @Test
  void fallsBackToTheOrderAmountWhenNoPriceIsAvailable() {
    given(orderRepository.findUnsettledOrders(TUV100, AS_OF_DATE))
        .willReturn(
            List.of(
                order(
                    1L,
                    "IE00A",
                    TransactionType.BUY,
                    InstrumentType.ETF,
                    OrderStatus.SENT,
                    new BigDecimal("100"),
                    new BigDecimal("4000"))));
    given(executionRepository.findByOrderIdIn(List.of(1L))).willReturn(List.of());
    lenient().when(positionPriceResolver.resolve(any(), any())).thenReturn(Optional.empty());

    var impact =
        service.calculate(
            TUV100,
            AS_OF_DATE,
            POSITION_DATE,
            noResolvedPrices(),
            Set.of(),
            FundFillBookings.none());

    assertThat(impact.unreportedBuyValues())
        .containsExactly(Map.entry("IE00A", new BigDecimal("4000")));
  }

  @Test
  void anEtfOrderPlacedInEurosIsValuedAtItsAmountAndContributesNoQuantity() {
    given(orderRepository.findUnsettledOrders(TUV100, AS_OF_DATE))
        .willReturn(
            List.of(
                order(
                    1L,
                    "IE00A",
                    TransactionType.BUY,
                    InstrumentType.ETF,
                    OrderStatus.SENT,
                    null,
                    new BigDecimal("4000"))));
    given(executionRepository.findByOrderIdIn(List.of(1L))).willReturn(List.of());

    var impact =
        service.calculate(
            TUV100,
            AS_OF_DATE,
            POSITION_DATE,
            noResolvedPrices(),
            Set.of(),
            FundFillBookings.none());

    assertThat(impact.unreportedBuyValues())
        .containsExactly(Map.entry("IE00A", new BigDecimal("4000")));
    assertThat(impact.unreportedBuyQuantities()).isEmpty();
  }

  @Test
  void anExecutionWithoutAConsiderationDoesNotDisplaceTheEstimate() {
    given(orderRepository.findUnsettledOrders(TUV100, AS_OF_DATE))
        .willReturn(
            List.of(
                order(
                    1L,
                    "IE00FUND",
                    TransactionType.BUY,
                    InstrumentType.FUND,
                    OrderStatus.SENT,
                    null,
                    new BigDecimal("7000"))));
    given(executionRepository.findByOrderIdIn(List.of(1L)))
        .willReturn(
            List.of(TransactionExecution.builder().orderId(1L).reportedDate(AS_OF_DATE).build()));

    var impact =
        service.calculate(
            TUV100,
            AS_OF_DATE,
            POSITION_DATE,
            noResolvedPrices(),
            Set.of(),
            FundFillBookings.none());

    assertThat(impact.pendingBuys()).isEqualByComparingTo(new BigDecimal("7000"));
  }

  // A zero consideration is a placeholder, not a free trade — the cash still has to be reserved.
  @Test
  void aZeroConsiderationFallsBackToTheEstimatedValue() {
    given(orderRepository.findUnsettledOrders(TUV100, AS_OF_DATE))
        .willReturn(
            List.of(
                order(
                    1L,
                    "IE00FUND",
                    TransactionType.BUY,
                    InstrumentType.FUND,
                    OrderStatus.SENT,
                    null,
                    new BigDecimal("7000"))));
    given(executionRepository.findByOrderIdIn(List.of(1L)))
        .willReturn(
            List.of(
                TransactionExecution.builder()
                    .orderId(1L)
                    .totalConsideration(ZERO)
                    .reportedDate(AS_OF_DATE)
                    .build()));

    var impact =
        service.calculate(
            TUV100,
            AS_OF_DATE,
            POSITION_DATE,
            noResolvedPrices(),
            Set.of(),
            FundFillBookings.none());

    assertThat(impact.pendingBuys()).isEqualByComparingTo(new BigDecimal("7000"));
  }

  @Test
  void anOrderWithNeitherQuantityNorAmountReservesNothing() {
    given(orderRepository.findUnsettledOrders(TUV100, AS_OF_DATE))
        .willReturn(
            List.of(
                order(
                    1L,
                    "IE00FUND",
                    TransactionType.BUY,
                    InstrumentType.FUND,
                    OrderStatus.SENT,
                    null,
                    null)));
    given(executionRepository.findByOrderIdIn(List.of(1L))).willReturn(List.of());

    var impact =
        service.calculate(
            TUV100,
            AS_OF_DATE,
            POSITION_DATE,
            noResolvedPrices(),
            Set.of(),
            FundFillBookings.none());

    assertThat(impact.pendingBuys()).isEqualByComparingTo(ZERO);
    assertThat(impact.unreportedBuyValues()).isEmpty();
  }

  @Test
  void anEtfOrderThatCannotBeValuedContributesNeitherValueNorQuantity() {
    given(orderRepository.findUnsettledOrders(TUV100, AS_OF_DATE))
        .willReturn(
            List.of(
                order(
                    1L,
                    "IE00A",
                    TransactionType.BUY,
                    InstrumentType.ETF,
                    OrderStatus.SENT,
                    new BigDecimal("80"),
                    null)));
    given(executionRepository.findByOrderIdIn(List.of(1L))).willReturn(List.of());
    lenient().when(positionPriceResolver.resolve(any(), any())).thenReturn(Optional.empty());

    var impact =
        service.calculate(
            TUV100,
            AS_OF_DATE,
            POSITION_DATE,
            noResolvedPrices(),
            Set.of(),
            FundFillBookings.none());

    assertThat(impact.pendingBuys()).isEqualByComparingTo(ZERO);
    assertThat(impact.unreportedBuyValues()).isEmpty();
    assertThat(impact.unreportedBuyQuantities()).isEmpty();
  }

  // A resolver that answers zero has not priced the instrument; the order amount is the better
  // estimate.
  @Test
  void aNonPositiveResolvedPriceIsNotUsedForValuation() {
    given(orderRepository.findUnsettledOrders(TUV100, AS_OF_DATE))
        .willReturn(
            List.of(
                order(
                    1L,
                    "IE00A",
                    TransactionType.BUY,
                    InstrumentType.ETF,
                    OrderStatus.SENT,
                    new BigDecimal("100"),
                    new BigDecimal("4000"))));
    given(executionRepository.findByOrderIdIn(List.of(1L))).willReturn(List.of());
    given(positionPriceResolver.resolve("IE00A", AS_OF_DATE))
        .willReturn(Optional.of(ResolvedPrice.builder().usedPrice(ZERO).build()));

    var impact =
        service.calculate(
            TUV100,
            AS_OF_DATE,
            POSITION_DATE,
            noResolvedPrices(),
            Set.of(),
            FundFillBookings.none());

    assertThat(impact.unreportedBuyValues())
        .containsExactly(Map.entry("IE00A", new BigDecimal("4000")));
  }

  @Test
  void onlyTheFillsTheCustodianHasNotYetReportedAreSynthesized() {
    given(orderRepository.findUnsettledOrders(TUV100, AS_OF_DATE))
        .willReturn(
            List.of(
                order(
                    1L,
                    "IE00A",
                    TransactionType.BUY,
                    InstrumentType.ETF,
                    OrderStatus.EXECUTED,
                    new BigDecimal("100"),
                    new BigDecimal("5000"))));
    given(executionRepository.findByOrderIdIn(List.of(1L)))
        .willReturn(
            List.of(
                execution(1L, "60", "3000", POSITION_DATE),
                execution(1L, "40", "2000", POSITION_DATE.plusDays(1))));

    var impact =
        service.calculate(
            TUV100,
            AS_OF_DATE,
            POSITION_DATE,
            noResolvedPrices(),
            Set.of(),
            FundFillBookings.none());

    assertThat(impact.unreportedBuyValues())
        .containsExactly(Map.entry("IE00A", new BigDecimal("2000")));
    assertThat(impact.unreportedBuyQuantities())
        .containsExactly(Map.entry("IE00A", new BigDecimal("40")));
    assertThat(impact.pendingBuys()).isEqualByComparingTo(new BigDecimal("2000"));
  }

  @Test
  void aFillTheCustodianHasAlreadyReportedIsNeitherSynthesizedNorReservedOnTopOfIt() {
    given(orderRepository.findUnsettledOrders(TUV100, AS_OF_DATE))
        .willReturn(
            List.of(
                order(
                    1L,
                    "IE00A",
                    TransactionType.BUY,
                    InstrumentType.ETF,
                    OrderStatus.EXECUTED,
                    new BigDecimal("100"),
                    new BigDecimal("5000"))));
    given(executionRepository.findByOrderIdIn(List.of(1L)))
        .willReturn(List.of(execution(1L, "100", "5000", POSITION_DATE)));

    var impact =
        service.calculate(
            TUV100,
            AS_OF_DATE,
            POSITION_DATE,
            noResolvedPrices(),
            Set.of(),
            FundFillBookings.none());

    assertThat(impact.unreportedBuyValues()).isEmpty();
    assertThat(impact.unreportedBuyQuantities()).isEmpty();
    assertThat(impact.pendingBuys()).isEqualByComparingTo(ZERO);
  }

  @Test
  void theUnfilledRemainderReservesCashButAddsNoUnitsToTheHolding() {
    given(orderRepository.findUnsettledOrders(TUV100, AS_OF_DATE))
        .willReturn(
            List.of(
                order(
                    1L,
                    "IE00A",
                    TransactionType.BUY,
                    InstrumentType.ETF,
                    OrderStatus.EXECUTED,
                    new BigDecimal("100"),
                    new BigDecimal("5000"))));
    given(executionRepository.findByOrderIdIn(List.of(1L)))
        .willReturn(List.of(execution(1L, "60", "3000", POSITION_DATE)));
    given(positionPriceResolver.resolve("IE00A", AS_OF_DATE))
        .willReturn(Optional.of(ResolvedPrice.builder().usedPrice(new BigDecimal("50")).build()));

    var impact =
        service.calculate(
            TUV100,
            AS_OF_DATE,
            POSITION_DATE,
            noResolvedPrices(),
            Set.of(),
            FundFillBookings.none());

    assertThat(impact.unreportedBuyValues())
        .containsExactly(Map.entry("IE00A", new BigDecimal("2000")));
    assertThat(impact.unreportedBuyQuantities()).isEmpty();
    assertThat(impact.pendingBuys()).isEqualByComparingTo(new BigDecimal("2000"));
  }

  @Test
  void aSellPlacedInEurosIsAnUnreportedSaleValue() {
    givenASaleInBothQueries(
        order(
            1L,
            "IE00A",
            TransactionType.SELL,
            InstrumentType.ETF,
            OrderStatus.SENT,
            null,
            new BigDecimal("4000")));
    given(executionRepository.findByOrderIdIn(List.of(1L))).willReturn(List.of());

    var impact =
        service.calculate(
            TUV100,
            AS_OF_DATE,
            POSITION_DATE,
            noResolvedPrices(),
            Set.of(),
            FundFillBookings.none());

    assertThat(impact.unreportedSellValues())
        .containsExactly(Map.entry("IE00A", new BigDecimal("4000")));
    assertThat(impact.unreportedBuyValues()).isEmpty();
    assertThat(impact.unreportedBuyQuantities()).isEmpty();
    assertThat(impact.pendingSells()).isEqualByComparingTo(new BigDecimal("4000"));
  }

  @Test
  void anUnfilledFundSellIsAnUnreportedSaleValue() {
    givenASaleInBothQueries(
        order(
            1L,
            "IE00B",
            TransactionType.SELL,
            InstrumentType.FUND,
            OrderStatus.SENT,
            new BigDecimal("20"),
            new BigDecimal("1000")));
    given(executionRepository.findByOrderIdIn(List.of(1L))).willReturn(List.of());

    var impact =
        service.calculate(
            TUV100,
            AS_OF_DATE,
            POSITION_DATE,
            noResolvedPrices(),
            Set.of(),
            FundFillBookings.none());

    assertThat(impact.unreportedSellValues())
        .containsExactly(Map.entry("IE00B", new BigDecimal("1000")));
    assertThat(impact.unreportedBuyValues()).isEmpty();
    assertThat(impact.unreportedBuyQuantities()).isEmpty();
    assertThat(impact.pendingSells()).isEqualByComparingTo(new BigDecimal("1000"));
  }

  @Test
  void anUnexecutedEtfBuyNeverInflatesTheQuantityAvailableToSell() {
    given(orderRepository.findUnsettledOrders(TUV100, AS_OF_DATE))
        .willReturn(
            List.of(
                order(
                    1L,
                    "IE00A",
                    TransactionType.BUY,
                    InstrumentType.ETF,
                    OrderStatus.SENT,
                    new BigDecimal("100"),
                    new BigDecimal("5000"))));
    given(executionRepository.findByOrderIdIn(List.of(1L))).willReturn(List.of());
    given(positionPriceResolver.resolve("IE00A", AS_OF_DATE))
        .willReturn(Optional.of(ResolvedPrice.builder().usedPrice(new BigDecimal("50")).build()));

    var impact =
        service.calculate(
            TUV100,
            AS_OF_DATE,
            POSITION_DATE,
            noResolvedPrices(),
            Set.of(),
            FundFillBookings.none());

    assertThat(impact.unreportedBuyQuantities()).isEmpty();
    assertThat(impact.unreportedBuyValues())
        .containsExactly(Map.entry("IE00A", new BigDecimal("5000")));
    assertThat(impact.pendingBuys()).isEqualByComparingTo(new BigDecimal("5000"));
  }

  @Test
  void
      anIndexFundBuyFirstReportedOnThePositionDateStillReservesItsCashBecauseTheReportMayBookItADayLater() {
    given(orderRepository.findUnsettledOrders(TUV100, AS_OF_DATE))
        .willReturn(
            List.of(
                order(
                    1L,
                    "IE0009FT4LX4",
                    TransactionType.BUY,
                    InstrumentType.FUND,
                    OrderStatus.EXECUTED,
                    null,
                    new BigDecimal("2716594"),
                    POSITION_DATE.minusDays(3))));
    given(executionRepository.findByOrderIdIn(List.of(1L)))
        .willReturn(List.of(execution(1L, "171871.062", "2716594", POSITION_DATE)));

    var impact =
        service.calculate(
            TUV100,
            AS_OF_DATE,
            POSITION_DATE,
            noResolvedPrices(),
            Set.of(),
            FundFillBookings.none());

    assertThat(impact.unreportedBuyValues()).isEmpty();
    assertThat(impact.pendingBuys()).isEqualByComparingTo(new BigDecimal("2716594"));
  }

  @Test
  void anIndexFundSaleFirstReportedOnThePositionDateIsNotCountedAsIncomingCash() {
    given(orderRepository.findUnsettledOrders(TUV100, AS_OF_DATE))
        .willReturn(
            List.of(
                order(
                    1L,
                    "IE0009FT4LX4",
                    TransactionType.SELL,
                    InstrumentType.FUND,
                    OrderStatus.EXECUTED,
                    null,
                    new BigDecimal("2716594"),
                    POSITION_DATE.minusDays(3))));
    given(executionRepository.findByOrderIdIn(List.of(1L)))
        .willReturn(List.of(execution(1L, "171871.062", "2716594", POSITION_DATE)));

    var impact =
        service.calculate(
            TUV100,
            AS_OF_DATE,
            POSITION_DATE,
            noResolvedPrices(),
            Set.of(),
            FundFillBookings.none());

    assertThat(impact.unreportedBuyValues()).isEmpty();
    assertThat(impact.unreportedSellValues()).isEmpty();
    assertThat(impact.pendingSells()).isEqualByComparingTo(ZERO);
  }

  @Test
  void anIndexFundBuyTheReportAlreadyBooksInItsUnitsAndPayables_reservesNoCashOnTopOfIt() {
    var buy = indexFundOrder(TransactionType.BUY);
    var fill = indexFundFillOn(POSITION_DATE);
    given(orderRepository.findUnsettledOrders(TUV100, AS_OF_DATE)).willReturn(List.of(buy));
    given(executionRepository.findByOrderIdIn(List.of(1L))).willReturn(List.of(fill));
    var bookings =
        bookedAs(SHOWN_SO_THE_REPORT_CARRIES_ITS_CASH, SHOWN_SO_THE_REPORT_CARRIES_ITS_CASH);

    var impact =
        service.calculate(
            TUV100, AS_OF_DATE, POSITION_DATE, noResolvedPrices(), Set.of(), bookings);

    assertThat(impact.pendingBuys()).isEqualByComparingTo(ZERO);
    assertThat(impact.unreportedBuyValues()).isEmpty();
  }

  @Test
  void anIndexFundBuyTheReportBooksInNeitherUnitsNorPayables_reservesItsCashAndAddsItsValue() {
    var buy = indexFundOrder(TransactionType.BUY);
    var fill = indexFundFillOn(POSITION_DATE);
    given(orderRepository.findUnsettledOrders(TUV100, AS_OF_DATE)).willReturn(List.of(buy));
    given(executionRepository.findByOrderIdIn(List.of(1L))).willReturn(List.of(fill));
    var bookings =
        bookedAs(
            NOT_YET_SHOWN_SO_THE_ORDER_CARRIES_ITS_CASH,
            NOT_YET_SHOWN_SO_THE_ORDER_CARRIES_ITS_CASH);

    var impact =
        service.calculate(
            TUV100, AS_OF_DATE, POSITION_DATE, noResolvedPrices(), Set.of(), bookings);

    assertThat(impact.pendingBuys()).isEqualByComparingTo(new BigDecimal("2716594"));
    assertThat(impact.unreportedBuyValues())
        .containsExactly(Map.entry("IE0009FT4LX4", new BigDecimal("2716594")));
    assertThat(impact.unreportedBuyQuantities()).isEmpty();
  }

  @Test
  void anIndexFundBuyWhoseUnitsTheReportBooksButNotItsPayable_reservesItsCashButAddsNoValue() {
    var buy = indexFundOrder(TransactionType.BUY);
    var fill = indexFundFillOn(POSITION_DATE);
    given(orderRepository.findUnsettledOrders(TUV100, AS_OF_DATE)).willReturn(List.of(buy));
    given(executionRepository.findByOrderIdIn(List.of(1L))).willReturn(List.of(fill));
    var bookings =
        bookedAs(NOT_YET_SHOWN_SO_THE_ORDER_CARRIES_ITS_CASH, SHOWN_SO_THE_REPORT_CARRIES_ITS_CASH);

    var impact =
        service.calculate(
            TUV100, AS_OF_DATE, POSITION_DATE, noResolvedPrices(), Set.of(), bookings);

    assertThat(impact.pendingBuys()).isEqualByComparingTo(new BigDecimal("2716594"));
    assertThat(impact.unreportedBuyValues()).isEmpty();
  }

  @Test
  void anIndexFundSaleTheReportBooksInNeitherUnitsNorReceivables_countsItsCashAndDeductsItsUnits() {
    var sale = indexFundOrder(TransactionType.SELL);
    var fill = indexFundFillOn(POSITION_DATE);
    givenASaleInBothQueries(sale);
    given(executionRepository.findByOrderIdIn(List.of(1L))).willReturn(List.of(fill));
    var bookings =
        bookedAs(
            NOT_YET_SHOWN_SO_THE_ORDER_CARRIES_ITS_CASH,
            NOT_YET_SHOWN_SO_THE_ORDER_CARRIES_ITS_CASH);

    var impact =
        service.calculate(
            TUV100, AS_OF_DATE, POSITION_DATE, noResolvedPrices(), Set.of(), bookings);

    assertThat(impact.pendingSells()).isEqualByComparingTo(new BigDecimal("2716594"));
    assertThat(impact.unreportedSellQuantities())
        .containsExactly(Map.entry("IE0009FT4LX4", new BigDecimal("171871.062")));
  }

  @Test
  void anIndexFundSaleWhoseProceedsTheReportLacksButWhoseUnitsItMayStillHold_countsNoProceeds() {
    var sale = indexFundOrder(TransactionType.SELL);
    var fill = indexFundFillOn(POSITION_DATE);
    givenASaleInBothQueries(sale);
    given(executionRepository.findByOrderIdIn(List.of(1L))).willReturn(List.of(fill));
    var bookings =
        bookedAs(
            NOT_YET_SHOWN_SO_THE_ORDER_CARRIES_ITS_CASH,
            InPositionReport.MAYBE_SHOWN_SO_A_PURCHASE_IS_RESERVED_AND_A_SALE_NOT_COUNTED);

    var impact =
        service.calculate(
            TUV100, AS_OF_DATE, POSITION_DATE, noResolvedPrices(), Set.of(), bookings);

    assertThat(impact.pendingSells()).isEqualByComparingTo(ZERO);
    assertThat(impact.unreportedSellQuantities().get("IE0009FT4LX4")).isEqualByComparingTo(ZERO);
  }

  @Test
  void anIndexFundBuyWhosePayableTheReportMayAlreadyCarry_warnsHowMuchCashIsReservedOnlyToBeSafe() {
    var buy = indexFundOrder(TransactionType.BUY);
    var fill = indexFundFillOn(POSITION_DATE);
    given(orderRepository.findUnsettledOrders(TUV100, AS_OF_DATE)).willReturn(List.of(buy));
    given(executionRepository.findByOrderIdIn(List.of(1L))).willReturn(List.of(fill));
    var bookings =
        bookedAs(
            MAYBE_SHOWN_SO_A_PURCHASE_IS_RESERVED_AND_A_SALE_NOT_COUNTED,
            SHOWN_SO_THE_REPORT_CARRIES_ITS_CASH);

    var impact =
        service.calculate(
            TUV100, AS_OF_DATE, POSITION_DATE, noResolvedPrices(), Set.of(), bookings);

    assertThat(impact.pendingBuys()).isEqualByComparingTo(new BigDecimal("2716594"));
    assertThat(impact.warningsExceptFor(Set.of()))
        .containsExactly(
            new CalculationWarning(
                UNCERTAIN_FUND_FILL,
                ("⚠️ The position report may already carry this fund purchase, its cash is"
                        + " reserved anyway, so the cash after the trades may be understated by up"
                        + " to the amount: fund=TUV100, isin=IE0009FT4LX4, reference=DLA1300752,"
                        + " reportedDate=%s, amount=2716594.00")
                    .formatted(POSITION_DATE)));
  }

  @Test
  void
      anIndexFundSaleWhoseUnitsTheReportMayStillHold_warnsHowMuchOfItsProceedsIsLeftOutOnlyToBeSafe() {
    var sale = indexFundOrder(TransactionType.SELL);
    var fill = indexFundFillOn(POSITION_DATE);
    givenASaleInBothQueries(sale);
    given(executionRepository.findByOrderIdIn(List.of(1L))).willReturn(List.of(fill));
    var bookings =
        bookedAs(
            NOT_YET_SHOWN_SO_THE_ORDER_CARRIES_ITS_CASH,
            MAYBE_SHOWN_SO_A_PURCHASE_IS_RESERVED_AND_A_SALE_NOT_COUNTED);

    var impact =
        service.calculate(
            TUV100, AS_OF_DATE, POSITION_DATE, noResolvedPrices(), Set.of(), bookings);

    assertThat(impact.warningsExceptFor(Set.of()))
        .containsExactly(
            new CalculationWarning(
                UNCERTAIN_FUND_FILL,
                ("⚠️ The position report may already show this fund sale, its proceeds are left"
                        + " out, so the cash after the trades may be understated by up to the"
                        + " amount: fund=TUV100, isin=IE0009FT4LX4, reference=DLA1300752,"
                        + " reportedDate=%s, amount=2716594.00")
                    .formatted(POSITION_DATE)));
  }

  @Test
  void anIndexFundSaleWithoutAKnownAmount_warnsOfNothingBecauseNoCashWasHeldBack() {
    var sale = indexFundOrder(TransactionType.SELL);
    var withoutTotal = indexFundFillOn(POSITION_DATE);
    withoutTotal.setTotalConsideration(null);
    var zeroTotal = indexFundFillOn(POSITION_DATE);
    zeroTotal.setTotalConsideration(ZERO);
    givenASaleInBothQueries(sale);
    given(executionRepository.findByOrderIdIn(List.of(1L)))
        .willReturn(List.of(withoutTotal, zeroTotal));
    var bookings =
        bookedAs(
            MAYBE_SHOWN_SO_A_PURCHASE_IS_RESERVED_AND_A_SALE_NOT_COUNTED,
            MAYBE_SHOWN_SO_A_PURCHASE_IS_RESERVED_AND_A_SALE_NOT_COUNTED);

    var impact =
        service.calculate(
            TUV100, AS_OF_DATE, POSITION_DATE, noResolvedPrices(), Set.of(), bookings);

    assertThat(impact.warningsExceptFor(Set.of())).isEmpty();
  }

  @Test
  void anIndexFundSaleWhoseProceedsTheReportCarriesButWhoseUnitsItMayStillHold_warnsOfNothing() {
    var sale = indexFundOrder(TransactionType.SELL);
    var fill = indexFundFillOn(POSITION_DATE);
    givenASaleInBothQueries(sale);
    given(executionRepository.findByOrderIdIn(List.of(1L))).willReturn(List.of(fill));
    var bookings =
        bookedAs(
            SHOWN_SO_THE_REPORT_CARRIES_ITS_CASH,
            MAYBE_SHOWN_SO_A_PURCHASE_IS_RESERVED_AND_A_SALE_NOT_COUNTED);

    var impact =
        service.calculate(
            TUV100, AS_OF_DATE, POSITION_DATE, noResolvedPrices(), Set.of(), bookings);

    assertThat(impact.warningsExceptFor(Set.of())).isEmpty();
  }

  @Test
  void anUncertainIndexFundBuyTheBankAlreadyPaid_leavesItsWarningToTheBankSettlement() {
    var buy = indexFundOrder(TransactionType.BUY);
    var fill = indexFundFillOn(POSITION_DATE);
    given(orderRepository.findUnsettledOrders(TUV100, AS_OF_DATE)).willReturn(List.of(buy));
    given(executionRepository.findByOrderIdIn(List.of(1L))).willReturn(List.of(fill));
    var bookings =
        bookedAs(
            MAYBE_SHOWN_SO_A_PURCHASE_IS_RESERVED_AND_A_SALE_NOT_COUNTED,
            MAYBE_SHOWN_SO_A_PURCHASE_IS_RESERVED_AND_A_SALE_NOT_COUNTED);

    var impact =
        service.calculate(
            TUV100, AS_OF_DATE, POSITION_DATE, noResolvedPrices(), Set.of(11L), bookings);

    assertThat(impact.pendingBuys()).isEqualByComparingTo(ZERO);
    assertThat(impact.warningsExceptFor(Set.of())).isEmpty();
  }

  @Test
  void aHistoricalImportIndexFundFillLeftToTheReport_warnsOfNothingBecauseNoAttributionWasTried() {
    var buy = indexFundOrder(TransactionType.BUY);
    var fill = historicalImportExecution(1L, "171871.062", "2716594", POSITION_DATE);
    given(orderRepository.findUnsettledOrders(TUV100, AS_OF_DATE)).willReturn(List.of(buy));
    given(executionRepository.findByOrderIdIn(List.of(1L))).willReturn(List.of(fill));

    var impact =
        service.calculate(
            TUV100,
            AS_OF_DATE,
            POSITION_DATE,
            noResolvedPrices(),
            Set.of(),
            FundFillBookings.none());

    assertThat(impact.pendingBuys()).isEqualByComparingTo(new BigDecimal("2716594"));
    assertThat(impact.warningsExceptFor(Set.of())).isEmpty();
  }

  @Test
  void anIndexFundFillTheReportClearlyShowsOrLacks_warnsOfNothing() {
    var buy = indexFundOrder(TransactionType.BUY);
    var fill = indexFundFillOn(POSITION_DATE);
    given(orderRepository.findUnsettledOrders(TUV100, AS_OF_DATE)).willReturn(List.of(buy));
    given(executionRepository.findByOrderIdIn(List.of(1L))).willReturn(List.of(fill));
    var bookings =
        bookedAs(
            NOT_YET_SHOWN_SO_THE_ORDER_CARRIES_ITS_CASH,
            NOT_YET_SHOWN_SO_THE_ORDER_CARRIES_ITS_CASH);

    var impact =
        service.calculate(
            TUV100, AS_OF_DATE, POSITION_DATE, noResolvedPrices(), Set.of(), bookings);

    assertThat(impact.warningsExceptFor(Set.of())).isEmpty();
  }

  private TransactionOrder indexFundOrder(TransactionType side) {
    return order(
        1L,
        "IE0009FT4LX4",
        side,
        InstrumentType.FUND,
        OrderStatus.EXECUTED,
        null,
        new BigDecimal("2716594"),
        POSITION_DATE.minusDays(3));
  }

  private TransactionExecution indexFundFillOn(LocalDate reportedDate) {
    TransactionExecution fill = execution(1L, "171871.062", "2716594", reportedDate);
    fill.setId(11L);
    fill.setBrokerTransactionId("DLA1300752");
    return fill;
  }

  private static FundFillBookings bookedAs(InPositionReport cash, InPositionReport units) {
    return new FundFillBookings(Map.of(11L, cash), Map.of(11L, units));
  }

  @Test
  void anIndexFundFillReportedBeforeThePositionDateIsLeftToTheReport() {
    given(orderRepository.findUnsettledOrders(TUV100, AS_OF_DATE))
        .willReturn(
            List.of(
                order(
                    1L,
                    "IE0009FT4LX4",
                    TransactionType.BUY,
                    InstrumentType.FUND,
                    OrderStatus.EXECUTED,
                    null,
                    new BigDecimal("2716594"),
                    POSITION_DATE.minusDays(3))));
    given(executionRepository.findByOrderIdIn(List.of(1L)))
        .willReturn(List.of(execution(1L, "171871.062", "2716594", POSITION_DATE.minusDays(1))));

    var impact =
        service.calculate(
            TUV100,
            AS_OF_DATE,
            POSITION_DATE,
            noResolvedPrices(),
            Set.of(),
            FundFillBookings.none());

    assertThat(impact.unreportedBuyValues()).isEmpty();
    assertThat(impact.pendingBuys()).isEqualByComparingTo(ZERO);
  }

  @Test
  void aFillWithNoReportedDateIsNotSynthesizedButStillReservesItsCash() {
    given(orderRepository.findUnsettledOrders(TUV100, AS_OF_DATE))
        .willReturn(
            List.of(
                order(
                    1L,
                    "IE00A",
                    TransactionType.BUY,
                    InstrumentType.ETF,
                    OrderStatus.EXECUTED,
                    new BigDecimal("100"),
                    new BigDecimal("5000"))));
    given(executionRepository.findByOrderIdIn(List.of(1L)))
        .willReturn(List.of(execution(1L, "100", "5000", null)));

    var impact =
        service.calculate(
            TUV100,
            AS_OF_DATE,
            POSITION_DATE,
            noResolvedPrices(),
            Set.of(),
            FundFillBookings.none());

    assertThat(impact.unreportedBuyValues()).isEmpty();
    assertThat(impact.unreportedBuyQuantities()).isEmpty();
    assertThat(impact.pendingBuys()).isEqualByComparingTo(new BigDecimal("5000"));
  }

  @Test
  void aHistoricalImportFillIsNeverSynthesizedButStillReservesItsCash() {
    given(orderRepository.findUnsettledOrders(TUV100, AS_OF_DATE))
        .willReturn(
            List.of(
                order(
                    1L,
                    "IE00A",
                    TransactionType.BUY,
                    InstrumentType.ETF,
                    OrderStatus.EXECUTED,
                    new BigDecimal("100"),
                    new BigDecimal("5000"))));
    given(executionRepository.findByOrderIdIn(List.of(1L)))
        .willReturn(
            List.of(historicalImportExecution(1L, "100", "5000", POSITION_DATE.plusDays(1))));

    var impact =
        service.calculate(
            TUV100,
            AS_OF_DATE,
            POSITION_DATE,
            noResolvedPrices(),
            Set.of(),
            FundFillBookings.none());

    assertThat(impact.unreportedBuyValues()).isEmpty();
    assertThat(impact.unreportedBuyQuantities()).isEmpty();
    assertThat(impact.pendingBuys()).isEqualByComparingTo(new BigDecimal("5000"));
  }

  @Test
  void aSaleFillWithNoReportedDateIsNotCountedAsIncomingCash() {
    given(orderRepository.findUnsettledOrders(TUV100, AS_OF_DATE))
        .willReturn(List.of(executedSell()));
    given(executionRepository.findByOrderIdIn(List.of(1L)))
        .willReturn(List.of(execution(1L, "20", "1000", null)));

    var impact =
        service.calculate(
            TUV100,
            AS_OF_DATE,
            POSITION_DATE,
            noResolvedPrices(),
            Set.of(),
            FundFillBookings.none());

    assertThat(impact.unreportedBuyValues()).isEmpty();
    assertThat(impact.unreportedSellValues()).isEmpty();
    assertThat(impact.pendingSells()).isEqualByComparingTo(ZERO);
  }

  @Test
  void aHistoricalImportSaleFillIsNotCountedAsIncomingCash() {
    given(orderRepository.findUnsettledOrders(TUV100, AS_OF_DATE))
        .willReturn(List.of(executedSell()));
    given(executionRepository.findByOrderIdIn(List.of(1L)))
        .willReturn(
            List.of(historicalImportExecution(1L, "20", "1000", POSITION_DATE.plusDays(1))));

    var impact =
        service.calculate(
            TUV100,
            AS_OF_DATE,
            POSITION_DATE,
            noResolvedPrices(),
            Set.of(),
            FundFillBookings.none());

    assertThat(impact.unreportedBuyValues()).isEmpty();
    assertThat(impact.unreportedSellValues()).isEmpty();
    assertThat(impact.pendingSells()).isEqualByComparingTo(ZERO);
  }

  @Test
  void anUnfilledSalePlacedByTheReportDateIsAnUnreportedSaleValueButNotIncomingCash() {
    givenASaleInBothQueries(
        order(
            1L,
            "IE00A",
            TransactionType.SELL,
            InstrumentType.ETF,
            OrderStatus.SENT,
            new BigDecimal("20"),
            new BigDecimal("1000"),
            POSITION_DATE));
    given(executionRepository.findByOrderIdIn(List.of(1L))).willReturn(List.of());
    given(positionPriceResolver.resolve("IE00A", AS_OF_DATE))
        .willReturn(Optional.of(ResolvedPrice.builder().usedPrice(new BigDecimal("50")).build()));

    var impact =
        service.calculate(
            TUV100,
            AS_OF_DATE,
            POSITION_DATE,
            noResolvedPrices(),
            Set.of(),
            FundFillBookings.none());

    assertThat(impact.unreportedSellValues())
        .containsExactly(Map.entry("IE00A", new BigDecimal("1000")));
    assertThat(impact.unreportedBuyValues()).isEmpty();
    assertThat(impact.unreportedBuyQuantities()).isEmpty();
    assertThat(impact.pendingSells()).isEqualByComparingTo(ZERO);
  }

  @Test
  void anOverdueSentSaleIsValuedLikeAnUnfilledSaleOnTheCashSide() {
    given(orderRepository.findUnsettledOrders(TUV100, AS_OF_DATE)).willReturn(List.of());
    given(orderRepository.findSalesTheReportMayNotShowYet(TUV100, POSITION_DATE, AS_OF_DATE))
        .willReturn(
            List.of(
                order(
                    1L,
                    "IE00A",
                    TransactionType.SELL,
                    InstrumentType.ETF,
                    OrderStatus.SENT,
                    new BigDecimal("20"),
                    new BigDecimal("1000"))));
    given(executionRepository.findByOrderIdIn(List.of(1L))).willReturn(List.of());
    given(positionPriceResolver.resolve("IE00A", AS_OF_DATE))
        .willReturn(Optional.of(ResolvedPrice.builder().usedPrice(new BigDecimal("45")).build()));

    var impact =
        service.calculate(
            TUV100,
            AS_OF_DATE,
            POSITION_DATE,
            noResolvedPrices(),
            Set.of(),
            FundFillBookings.none());

    assertThat(impact.unreportedSellValues())
        .containsExactly(Map.entry("IE00A", new BigDecimal("900")));
    assertThat(impact.unreportedSellQuantities())
        .containsExactly(Map.entry("IE00A", new BigDecimal("20")));
  }

  @Test
  void anExecutedSaleIsValuedAtTheConsiderationOfTheFillTheReportDoesNotShowYet() {
    given(orderRepository.findUnsettledOrders(TUV100, AS_OF_DATE)).willReturn(List.of());
    given(orderRepository.findSalesTheReportMayNotShowYet(TUV100, POSITION_DATE, AS_OF_DATE))
        .willReturn(List.of(executedSell()));
    given(executionRepository.findByOrderIdIn(List.of(1L)))
        .willReturn(List.of(execution(1L, "20", "540", AS_OF_DATE)));

    var impact =
        service.calculate(
            TUV100,
            AS_OF_DATE,
            POSITION_DATE,
            noResolvedPrices(),
            Set.of(),
            FundFillBookings.none());

    assertThat(impact.unreportedSellValues())
        .containsExactly(Map.entry("IE00A", new BigDecimal("540")));
  }

  @Test
  void anUnfilledBuyAddsNoUnitsSoItsValueIsKeptApartFromTheUnits() {
    given(orderRepository.findUnsettledOrders(TUV100, AS_OF_DATE))
        .willReturn(
            List.of(
                order(
                    1L,
                    "IE00A",
                    TransactionType.BUY,
                    InstrumentType.ETF,
                    OrderStatus.SENT,
                    new BigDecimal("100"),
                    new BigDecimal("4000"))));
    given(executionRepository.findByOrderIdIn(List.of(1L))).willReturn(List.of());
    given(positionPriceResolver.resolve("IE00A", AS_OF_DATE))
        .willReturn(Optional.of(ResolvedPrice.builder().usedPrice(new BigDecimal("50")).build()));

    var impact =
        service.calculate(
            TUV100,
            AS_OF_DATE,
            POSITION_DATE,
            noResolvedPrices(),
            Set.of(),
            FundFillBookings.none());

    assertThat(impact.unreportedBuyValuesWithoutUnits())
        .containsExactly(Map.entry("IE00A", new BigDecimal("5000")));
  }

  @Test
  void anUnreportedEtfFillCarriesItsValueInItsUnitsWhileAFundFillKeepsItsConsideration() {
    given(orderRepository.findUnsettledOrders(TUV100, AS_OF_DATE))
        .willReturn(
            List.of(
                order(
                    1L,
                    "IE00ETF",
                    TransactionType.BUY,
                    InstrumentType.ETF,
                    OrderStatus.EXECUTED,
                    new BigDecimal("200"),
                    new BigDecimal("2800")),
                order(
                    2L,
                    "IE00FUND",
                    TransactionType.BUY,
                    InstrumentType.FUND,
                    OrderStatus.EXECUTED,
                    null,
                    new BigDecimal("300000"))));
    given(executionRepository.findByOrderIdIn(List.of(1L, 2L)))
        .willReturn(
            List.of(
                execution(1L, "200", "2800", AS_OF_DATE),
                execution(2L, "15000", "300000", AS_OF_DATE)));

    var impact =
        service.calculate(
            TUV100,
            AS_OF_DATE,
            POSITION_DATE,
            noResolvedPrices(),
            Set.of(),
            FundFillBookings.none());

    assertThat(impact.unreportedBuyQuantities())
        .containsExactly(Map.entry("IE00ETF", new BigDecimal("200")));
    assertThat(impact.unreportedBuyValuesWithoutUnits())
        .containsExactly(Map.entry("IE00FUND", new BigDecimal("300000")));
  }

  @Test
  void aSaleWhoseFillTheReportAlreadyShowsAddsNoSaleValue() {
    given(orderRepository.findUnsettledOrders(TUV100, AS_OF_DATE)).willReturn(List.of());
    given(orderRepository.findSalesTheReportMayNotShowYet(TUV100, POSITION_DATE, AS_OF_DATE))
        .willReturn(List.of(executedSell()));
    given(executionRepository.findByOrderIdIn(List.of(1L)))
        .willReturn(List.of(execution(1L, "20", "1000", POSITION_DATE)));

    var impact =
        service.calculate(
            TUV100,
            AS_OF_DATE,
            POSITION_DATE,
            noResolvedPrices(),
            Set.of(),
            FundFillBookings.none());

    assertThat(impact.unreportedSellValues()).isEmpty();
  }

  @Test
  void aPartlyFilledSaleInsideItsSettlementWindowReservesTheUnitsStillToBeSold() {
    TransactionOrder sale = partlyFilledSale(AS_OF_DATE.plusDays(1));
    given(orderRepository.findSalesTheReportMayNotShowYet(TUV100, POSITION_DATE, AS_OF_DATE))
        .willReturn(List.of(sale));
    given(executionRepository.findByOrderIdIn(List.of(1L)))
        .willReturn(List.of(execution(1L, "400", "20000", POSITION_DATE.minusDays(1))));
    given(positionPriceResolver.resolve("IE00A", AS_OF_DATE))
        .willReturn(Optional.of(ResolvedPrice.builder().usedPrice(new BigDecimal("50")).build()));

    var impact =
        service.calculate(
            TUV100,
            AS_OF_DATE,
            POSITION_DATE,
            noResolvedPrices(),
            Set.of(),
            FundFillBookings.none());

    assertThat(impact.unreportedSellQuantities())
        .containsExactly(Map.entry("IE00A", new BigDecimal("600")));
    assertThat(impact.unreportedSellValues())
        .containsExactly(Map.entry("IE00A", new BigDecimal("30000")));
  }

  @Test
  void aPartlyFilledSalePastItsSettlementDateNoLongerReservesItsUnfilledUnits() {
    TransactionOrder sale = partlyFilledSale(AS_OF_DATE.minusDays(1));
    given(orderRepository.findSalesTheReportMayNotShowYet(TUV100, POSITION_DATE, AS_OF_DATE))
        .willReturn(List.of(sale));
    given(executionRepository.findByOrderIdIn(List.of(1L)))
        .willReturn(List.of(execution(1L, "400", "20000", AS_OF_DATE)));

    var impact =
        service.calculate(
            TUV100,
            AS_OF_DATE,
            POSITION_DATE,
            noResolvedPrices(),
            Set.of(),
            FundFillBookings.none());

    assertThat(impact.unreportedSellQuantities())
        .containsExactly(Map.entry("IE00A", new BigDecimal("400")));
  }

  private TransactionOrder partlyFilledSale(LocalDate expectedSettlement) {
    TransactionOrder sale =
        order(
            1L,
            "IE00A",
            TransactionType.SELL,
            InstrumentType.ETF,
            OrderStatus.EXECUTED,
            new BigDecimal("1000"),
            new BigDecimal("50000"),
            POSITION_DATE.minusDays(1));
    sale.setExpectedSettlementDate(expectedSettlement);
    return sale;
  }

  @Test
  void anImportedSaleFillDatedAfterTheReportIsDeductedFromTheUnitsThoughItsCashIsNotCounted() {
    TransactionOrder sale = executedSell();
    given(orderRepository.findUnsettledOrders(TUV100, AS_OF_DATE)).willReturn(List.of(sale));
    given(orderRepository.findSalesTheReportMayNotShowYet(TUV100, POSITION_DATE, AS_OF_DATE))
        .willReturn(List.of(sale));
    given(executionRepository.findByOrderIdIn(List.of(1L)))
        .willReturn(List.of(historicalImportExecution(1L, "20", "1000", AS_OF_DATE)));

    var impact =
        service.calculate(
            TUV100,
            AS_OF_DATE,
            POSITION_DATE,
            noResolvedPrices(),
            Set.of(),
            FundFillBookings.none());

    assertThat(impact.unreportedSellQuantities())
        .containsExactly(Map.entry("IE00A", new BigDecimal("20")));
    assertThat(impact.unreportedSellValues())
        .containsExactly(Map.entry("IE00A", new BigDecimal("1000")));
    assertThat(impact.pendingSells()).isEqualByComparingTo(ZERO);
  }

  @Test
  void anUndatedSaleFillComesOffTheUnitsSinceNothingShowsTheReportHoldsIt() {
    TransactionOrder sale =
        order(
            1L,
            "IE00A",
            TransactionType.SELL,
            InstrumentType.ETF,
            OrderStatus.SENT,
            new BigDecimal("20"),
            new BigDecimal("1000"));
    given(orderRepository.findSalesTheReportMayNotShowYet(TUV100, POSITION_DATE, AS_OF_DATE))
        .willReturn(List.of(sale));
    given(executionRepository.findByOrderIdIn(List.of(1L)))
        .willReturn(List.of(historicalImportExecution(1L, "20", "1000", null)));

    var impact =
        service.calculate(
            TUV100,
            AS_OF_DATE,
            POSITION_DATE,
            noResolvedPrices(),
            Set.of(),
            FundFillBookings.none());

    assertThat(impact.unreportedSellQuantities())
        .containsExactly(Map.entry("IE00A", new BigDecimal("20")));
  }

  private void givenASaleInBothQueries(TransactionOrder sale) {
    given(orderRepository.findUnsettledOrders(TUV100, AS_OF_DATE)).willReturn(List.of(sale));
    given(orderRepository.findSalesTheReportMayNotShowYet(TUV100, POSITION_DATE, AS_OF_DATE))
        .willReturn(List.of(sale));
  }

  private TransactionOrder executedSell() {
    return order(
        1L,
        "IE00A",
        TransactionType.SELL,
        InstrumentType.ETF,
        OrderStatus.EXECUTED,
        new BigDecimal("20"),
        new BigDecimal("1000"));
  }

  private TransactionExecution execution(
      Long orderId, String quantity, String consideration, LocalDate reportedDate) {
    return TransactionExecution.builder()
        .orderId(orderId)
        .executedQuantity(new BigDecimal(quantity))
        .totalConsideration(new BigDecimal(consideration))
        .reportedDate(reportedDate)
        .source("SEB_OOTEL")
        .build();
  }

  private TransactionExecution historicalImportExecution(
      Long orderId, String quantity, String consideration, LocalDate reportedDate) {
    TransactionExecution execution = execution(orderId, quantity, consideration, reportedDate);
    execution.setSource("HISTORICAL_IMPORT");
    return execution;
  }

  private TransactionOrder order(
      Long id,
      String isin,
      TransactionType type,
      InstrumentType instrumentType,
      OrderStatus status,
      BigDecimal quantity,
      BigDecimal amount) {
    return order(id, isin, type, instrumentType, status, quantity, amount, AS_OF_DATE);
  }

  private TransactionOrder order(
      Long id,
      String isin,
      TransactionType type,
      InstrumentType instrumentType,
      OrderStatus status,
      BigDecimal quantity,
      BigDecimal amount,
      LocalDate tradeDate) {
    return TransactionOrder.builder()
        .id(id)
        .fund(TUV100)
        .instrumentIsin(isin)
        .transactionType(type)
        .instrumentType(instrumentType)
        .orderStatus(status)
        .orderQuantity(quantity)
        .orderAmount(amount)
        .orderVenue(OrderVenue.SEB)
        .orderTimestamp(tradeDate.atTime(16, 30).atZone(TALLINN).toInstant())
        .expectedSettlementDate(AS_OF_DATE.plusDays(2))
        .build();
  }
}
