package ee.tuleva.onboarding.investment.transaction;

import static ee.tuleva.onboarding.investment.transaction.BatchStatus.DRAFT;
import static ee.tuleva.onboarding.investment.transaction.InstrumentType.ETF;
import static ee.tuleva.onboarding.investment.transaction.OrderStatus.SENT;
import static ee.tuleva.onboarding.investment.transaction.OrderVenue.FT;
import static ee.tuleva.onboarding.investment.transaction.TransactionType.BUY;
import static ee.tuleva.onboarding.investment.transaction.export.ExportFile.FT_ETF;
import static ee.tuleva.onboarding.tulevafund.TulevaFund.TUK75;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.then;
import static org.mockito.Mockito.mock;

import ee.tuleva.onboarding.comparisons.fundvalue.PositionPriceResolver;
import ee.tuleva.onboarding.instrument.InstrumentReferenceRepository;
import ee.tuleva.onboarding.instrument.InstrumentReferenceService;
import ee.tuleva.onboarding.investment.portfolio.ModelPortfolioAllocationRepository;
import ee.tuleva.onboarding.investment.transaction.DayFiles.SendingBatch;
import ee.tuleva.onboarding.investment.transaction.DayFiles.SendingOrder;
import ee.tuleva.onboarding.investment.transaction.export.BrokerFileGenerator;
import ee.tuleva.onboarding.investment.transaction.export.ExportFile;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class DayFilesBuilderTest {

  private static final Instant SENT_AT = Instant.parse("2026-01-15T22:30:00Z");
  private static final LocalDate TRADE_DATE_IN_TALLINN = LocalDate.of(2026, 1, 16);
  private static final LocalDate SETTLEMENT = LocalDate.of(2026, 1, 20);

  @Mock private TransactionOrderRepository orderRepository;
  @Mock private SettlementDateCalculator settlementDateCalculator;
  @Mock private BrokerFileGenerator brokerFileGenerator;
  @Mock private ModelPortfolioAllocationRepository modelPortfolioAllocationRepository;
  @Mock private PositionPriceResolver positionPriceResolver;

  private DayFilesBuilder builder;

  @BeforeEach
  void setUp() {
    builder =
        new DayFilesBuilder(
            orderRepository,
            settlementDateCalculator,
            brokerFileGenerator,
            new InstrumentNamesLookup(
                modelPortfolioAllocationRepository, mock(InstrumentReferenceRepository.class)),
            new TransactionOrderFactory(
                positionPriceResolver, new OrderRouter(mock(InstrumentReferenceService.class))));
  }

  @Test
  void build_makesTheFilesFromTheOrdersAsTheyWouldBeSent_withoutChangingOrSavingTheOrders() {
    var batch =
        TransactionBatch.builder()
            .id(1L)
            .fund(TUK75)
            .status(DRAFT)
            .createdBy("system")
            .metadata(new HashMap<>())
            .build();
    var draftOrder = ftOrder(batch);
    given(orderRepository.findByBatchId(1L)).willReturn(List.of(draftOrder));
    given(settlementDateCalculator.calculateSettlementDate(SENT_AT, ETF, "IE00FT0000A1"))
        .willReturn(SETTLEMENT);
    Map<ExportFile, byte[]> files = Map.of(FT_ETF, new byte[] {4});
    given(brokerFileGenerator.generate(any(), any(), any(), any(), eq(TRADE_DATE_IN_TALLINN)))
        .willReturn(files);

    DayFiles theDay = builder.build(List.of(batch), SENT_AT);

    assertThat(theDay)
        .isEqualTo(
            new DayFiles(
                List.of(new SendingBatch(batch, List.of(new SendingOrder(draftOrder, SETTLEMENT)))),
                files));
    assertThat(draftOrder).isEqualTo(ftOrder(batch));
    var orderAsSent = ftOrder(batch);
    orderAsSent.setOrderTimestamp(SENT_AT);
    orderAsSent.setExpectedSettlementDate(SETTLEMENT);
    orderAsSent.setOrderStatus(SENT);
    then(brokerFileGenerator)
        .should()
        .generate(List.of(orderAsSent), Map.of(), Map.of(), Map.of(), TRADE_DATE_IN_TALLINN);
    then(orderRepository).shouldHaveNoMoreInteractions();
  }

  private static TransactionOrder ftOrder(TransactionBatch batch) {
    return TransactionOrder.builder()
        .batch(batch)
        .fund(TUK75)
        .orderUuid(UUID.fromString("00000000-0000-0000-0000-00000000000a"))
        .instrumentIsin("IE00FT0000A1")
        .transactionType(BUY)
        .instrumentType(ETF)
        .orderVenue(FT)
        .orderAmount(new BigDecimal("200000"))
        .orderQuantity(new BigDecimal("800"))
        .orderStatus(OrderStatus.DRAFT)
        .build();
  }
}
