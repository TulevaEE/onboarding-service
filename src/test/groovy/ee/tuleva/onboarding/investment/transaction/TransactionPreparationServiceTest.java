package ee.tuleva.onboarding.investment.transaction;

import static ee.tuleva.onboarding.investment.epis.SettlementTimingWarning.Type.PEVA_DEADLINE_MISS;
import static ee.tuleva.onboarding.investment.transaction.BatchStatus.*;
import static ee.tuleva.onboarding.investment.transaction.CommandStatus.*;
import static ee.tuleva.onboarding.investment.transaction.TradePrepPricingFixture.noResolvedPrices;
import static ee.tuleva.onboarding.investment.transaction.TransactionMode.BUY;
import static ee.tuleva.onboarding.investment.transaction.TransactionMode.REBALANCE;
import static ee.tuleva.onboarding.investment.transaction.TransactionMode.SELL;
import static ee.tuleva.onboarding.tulevafund.TulevaFund.TUK75;
import static ee.tuleva.onboarding.tulevafund.TulevaFund.TUV100;
import static java.math.BigDecimal.ZERO;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.then;
import static org.mockito.BDDMockito.willThrow;
import static org.mockito.Mockito.*;

import ee.tuleva.onboarding.comparisons.fundvalue.PositionPriceResolver;
import ee.tuleva.onboarding.comparisons.fundvalue.PriceSource;
import ee.tuleva.onboarding.comparisons.fundvalue.ResolvedPrice;
import ee.tuleva.onboarding.comparisons.fundvalue.ValidationStatus;
import ee.tuleva.onboarding.instrument.InstrumentReferenceService;
import ee.tuleva.onboarding.investment.epis.SettlementTimingWarning;
import ee.tuleva.onboarding.investment.epis.SettlementTimingWarningService;
import ee.tuleva.onboarding.investment.transaction.ModeSuggester.ModeChoice;
import ee.tuleva.onboarding.investment.transaction.calculation.TradeCalculationEngine;
import ee.tuleva.onboarding.ledger.TradeSettlementBooking;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.transaction.UnexpectedRollbackException;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

@ExtendWith(MockitoExtension.class)
class TransactionPreparationServiceTest {

  @Mock private TransactionInputService inputService;
  @Mock private TradeCalculationEngine calculationEngine;
  @Mock private TransactionBatchRepository batchRepository;
  @Mock private TransactionOrderRepository orderRepository;
  @Mock private TransactionAuditEventRepository auditEventRepository;
  @Mock private TransactionCommandRepository commandRepository;
  @Mock private PositionPriceResolver positionPriceResolver;
  @Mock private SettlementTimingWarningService settlementTimingWarningService;
  @Mock private TradePrepInputGates inputGates;
  @Mock private CalculationInputReader calculationInputReader;
  @Mock private PreTradeChecks preTradeChecks;
  @Mock private ModeSuggester modeSuggester;
  @Mock private Clock clock;

  private TransactionPreparationService service;

  @BeforeEach
  void setUp() {
    var orderFactory =
        new TransactionOrderFactory(
            positionPriceResolver, new OrderRouter(mock(InstrumentReferenceService.class)));
    service =
        new TransactionPreparationService(
            inputService,
            batchRepository,
            orderRepository,
            auditEventRepository,
            commandRepository,
            settlementTimingWarningService,
            inputGates,
            preTradeChecks,
            modeSuggester,
            new DraftBatchCalculator(
                calculationInputReader, calculationEngine, orderFactory, clock),
            clock);
    lenient()
        .when(calculationInputReader.read(any(), any(), any()))
        .thenReturn(new CalculationInputs(null, null, null, null, null));
    lenient()
        .when(inputGates.verify(any()))
        .thenReturn(new GateCheck(List.of(), noResolvedPrices(), List.of(), List.of(), List.of()));
    lenient()
        .when(preTradeChecks.onTheDraft(any()))
        .thenReturn(new PreTradeCheckResult(List.of(), null, null));
    lenient()
        .when(modeSuggester.choose(any(), any()))
        .thenAnswer(
            invocation ->
                new ModeChoice(null, invocation.<TransactionCommand>getArgument(0).getMode()));
  }

  private static BigDecimal netInvestable(FundTransactionInput input) {
    return input
        .grossPortfolioValue()
        .subtract(input.cashBuffer())
        .subtract(input.liabilities())
        .add(input.receivables() == null ? ZERO : input.receivables());
  }

  @Test
  void processCommand_createsBatchAndOrders() {
    var command =
        TransactionCommand.builder()
            .id(1L)
            .fund(TUV100)
            .mode(BUY)
            .asOfDate(LocalDate.of(2026, 1, 15))
            .manualAdjustments(Map.of())
            .status(PROCESSING)
            .build();

    var input =
        FundTransactionInput.builder()
            .fund(TUV100)
            .positions(List.of(new PositionSnapshot("IE00A", new BigDecimal("500000"))))
            .modelWeights(List.of(new ModelWeight("IE00A", new BigDecimal("1.00"))))
            .grossPortfolioValue(new BigDecimal("1000000"))
            .cashBuffer(new BigDecimal("50000"))
            .liabilities(ZERO)
            .freeCash(new BigDecimal("100000"))
            .minTransactionThreshold(new BigDecimal("5000"))
            .positionLimits(Map.of())
            .fastSellIsins(Set.of())
            .instrumentTypes(Map.of("IE00A", InstrumentType.ETF))
            .orderVenues(Map.of("IE00A", OrderVenue.SEB))
            .build();

    var trades =
        List.of(
            new TradeCalculation(
                "IE00A", new BigDecimal("100000"), new BigDecimal("0.60"), LimitStatus.OK));

    var calculationResult =
        new FundCalculationResult(
            TUV100, BUY, input, trades, netInvestable(input), null, List.of());

    when(inputService.gatherInput(TUV100, command.getAsOfDate(), Map.of(), noResolvedPrices()))
        .thenReturn(input);
    when(calculationEngine.calculate(input, BUY)).thenReturn(calculationResult);
    when(batchRepository.save(any(TransactionBatch.class)))
        .thenAnswer(
            invocation -> {
              TransactionBatch batch = invocation.getArgument(0);
              batch.setId(1L);
              return batch;
            });

    var result = (ProcessCommandResult) service.processCommand(command);

    assertThat(result.batch().getFund()).isEqualTo(TUV100);
    assertThat(result.batch().getStatus()).isEqualTo(BatchStatus.DRAFT);
    assertThat(result.orders())
        .singleElement()
        .satisfies(
            order -> {
              assertThat(order.getOrderUuid()).isNotNull();
              assertThat(order.getOrderStatus()).isEqualTo(OrderStatus.DRAFT);
            });

    verify(auditEventRepository).save(any(TransactionAuditEvent.class));

    assertThat(command.getStatus()).isEqualTo(CALCULATED);
    assertThat(command.getBatchId()).isNotNull();
  }

  @Test
  void processCommand_withCommandCash_passesCashToInputServiceAndRecordsItsComment() {
    var command =
        TransactionCommand.builder()
            .id(20L)
            .fund(TUV100)
            .mode(BUY)
            .asOfDate(LocalDate.of(2026, 1, 15))
            .manualAdjustments(Map.of())
            .cash(new BigDecimal("40000"))
            .cashComment("Cash line confirmed with the custodian")
            .status(PROCESSING)
            .build();
    var input =
        FundTransactionInput.builder()
            .fund(TUV100)
            .positions(List.of())
            .modelWeights(List.of())
            .grossPortfolioValue(new BigDecimal("1000000"))
            .cashBuffer(ZERO)
            .liabilities(ZERO)
            .freeCash(new BigDecimal("40000"))
            .minTransactionThreshold(new BigDecimal("5000"))
            .positionLimits(Map.of())
            .fastSellIsins(Set.of())
            .cashSection(
                new CashSection(
                    new CashSourceReport(
                        CashSource.OPERATOR_AMOUNT,
                        new GatewayCash.NoCurrentDayReportToday(),
                        null,
                        List.of(),
                        GatewayHold.NONE),
                    List.of(),
                    List.of(),
                    R16Reserve.NONE))
            .build();
    var calculationResult =
        new FundCalculationResult(
            TUV100, BUY, input, List.of(), netInvestable(input), null, List.of());
    given(
            inputService.gatherInput(
                TUV100,
                command.getAsOfDate(),
                Map.of(),
                new BigDecimal("40000"),
                noResolvedPrices()))
        .willReturn(input);
    given(calculationEngine.calculate(input, BUY)).willReturn(calculationResult);
    given(batchRepository.save(any(TransactionBatch.class)))
        .willAnswer(
            invocation -> {
              TransactionBatch batch = invocation.getArgument(0);
              batch.setId(1L);
              return batch;
            });

    service.processCommand(command);

    verify(inputService)
        .gatherInput(
            TUV100, command.getAsOfDate(), Map.of(), new BigDecimal("40000"), noResolvedPrices());
    verify(auditEventRepository)
        .save(
            argThat(
                event ->
                    "CALCULATION_COMPLETED".equals(event.getEventType())
                        && "Cash line confirmed with the custodian"
                            .equals(event.getPayload().get("cashComment"))
                        && Map.of(
                                "source",
                                "OPERATOR_AMOUNT",
                                "gateway",
                                Map.of("status", "NO_CURRENT_DAY_REPORT_TODAY"))
                            .equals(event.getPayload().get("cash"))));
  }

  @Test
  void processCommand_persistsManualAdjustmentsInCalculationSnapshot() {
    var manualAdjustments = Map.<String, Object>of("IE00A", "25000");
    var command =
        TransactionCommand.builder()
            .id(8L)
            .fund(TUV100)
            .mode(BUY)
            .asOfDate(LocalDate.of(2026, 1, 15))
            .manualAdjustments(manualAdjustments)
            .status(PROCESSING)
            .build();

    var input =
        FundTransactionInput.builder()
            .fund(TUV100)
            .positions(List.of(new PositionSnapshot("IE00A", new BigDecimal("500000"))))
            .modelWeights(List.of(new ModelWeight("IE00A", new BigDecimal("1.00"))))
            .grossPortfolioValue(new BigDecimal("1000000"))
            .cashBuffer(new BigDecimal("50000"))
            .liabilities(ZERO)
            .freeCash(new BigDecimal("100000"))
            .minTransactionThreshold(new BigDecimal("5000"))
            .positionLimits(Map.of())
            .fastSellIsins(Set.of())
            .instrumentTypes(Map.of("IE00A", InstrumentType.ETF))
            .orderVenues(Map.of("IE00A", OrderVenue.SEB))
            .build();

    var trades =
        List.of(
            new TradeCalculation(
                "IE00A", new BigDecimal("100000"), new BigDecimal("0.60"), LimitStatus.OK));

    var calculationResult =
        new FundCalculationResult(
            TUV100, BUY, input, trades, netInvestable(input), null, List.of());

    given(
            inputService.gatherInput(
                TUV100, command.getAsOfDate(), manualAdjustments, noResolvedPrices()))
        .willReturn(input);
    given(calculationEngine.calculate(input, BUY)).willReturn(calculationResult);
    given(batchRepository.save(any(TransactionBatch.class)))
        .willAnswer(
            invocation -> {
              TransactionBatch batch = invocation.getArgument(0);
              batch.setId(1L);
              return batch;
            });

    service.processCommand(command);

    var expectedInput = TransactionInputPayloads.serializeInput(input, manualAdjustments);
    verify(auditEventRepository)
        .save(
            argThat(
                event ->
                    "CALCULATION_COMPLETED".equals(event.getEventType())
                        && event.getPayload().get("input").equals(expectedInput)
                        && event.getPayload().containsKey("output")
                        && event.getPayload().containsKey("priceResolutions")
                        && summaryTradeCount(event).equals(1)));
  }

  @SuppressWarnings("unchecked")
  private static Object summaryTradeCount(TransactionAuditEvent event) {
    return ((Map<String, Object>) event.getPayload().get("summary")).get("tradeCount");
  }

  @SuppressWarnings("unchecked")
  private static Object summaryValue(TransactionAuditEvent event, String key) {
    return ((Map<String, Object>) event.getPayload().get("summary")).get(key);
  }

  @SuppressWarnings("unchecked")
  private static List<String> priceResolutionIsins(TransactionAuditEvent event) {
    var priceResolutions = (List<Map<String, Object>>) event.getPayload().get("priceResolutions");
    return priceResolutions.stream().map(entry -> (String) entry.get("isin")).toList();
  }

  @Test
  @SuppressWarnings("unchecked")
  void processCommand_recordsFundScopedSettlementWarnings() {
    var asOfDate = LocalDate.of(2026, 1, 15);
    var command =
        TransactionCommand.builder()
            .id(12L)
            .fund(TUK75)
            .mode(BUY)
            .asOfDate(asOfDate)
            .manualAdjustments(Map.of())
            .status(PROCESSING)
            .build();
    var input =
        FundTransactionInput.builder()
            .fund(TUK75)
            .positions(List.of())
            .modelWeights(List.of())
            .grossPortfolioValue(new BigDecimal("1000000"))
            .cashBuffer(ZERO)
            .liabilities(ZERO)
            .freeCash(ZERO)
            .minTransactionThreshold(new BigDecimal("5000"))
            .positionLimits(Map.of())
            .fastSellIsins(Set.of())
            .build();
    var calculationResult =
        new FundCalculationResult(
            TUK75, BUY, input, List.of(), netInvestable(input), null, List.of());
    given(inputService.gatherInput(TUK75, asOfDate, Map.of(), noResolvedPrices()))
        .willReturn(input);
    given(calculationEngine.calculate(input, BUY)).willReturn(calculationResult);
    given(batchRepository.save(any(TransactionBatch.class)))
        .willAnswer(
            invocation -> {
              TransactionBatch batch = invocation.getArgument(0);
              batch.setId(1L);
              return batch;
            });
    var warning =
        new SettlementTimingWarning(
            PEVA_DEADLINE_MISS,
            TUK75,
            LocalDate.of(2026, 5, 4),
            LocalDate.of(2026, 5, 1),
            "FUND sell settles after execution");
    given(settlementTimingWarningService.activeWarnings(TUK75)).willReturn(List.of(warning));

    service.processCommand(command);

    verify(auditEventRepository)
        .save(
            argThat(
                event -> {
                  var warnings =
                      (List<Map<String, Object>>) event.getPayload().get("settlementWarnings");
                  return warnings.size() == 1
                      && "PEVA_DEADLINE_MISS".equals(warnings.get(0).get("type"))
                      && "TUK75".equals(warnings.get(0).get("fund"))
                      && "2026-05-04".equals(warnings.get(0).get("sellSettlementDate"))
                      && "2026-05-01".equals(warnings.get(0).get("deadlineDate"))
                      && "FUND sell settles after execution".equals(warnings.get(0).get("message"));
                }));
  }

  @Test
  void processCommand_recordsNoTradeReasonInSummaryWhenPresent() {
    var command =
        TransactionCommand.builder()
            .id(13L)
            .fund(TUV100)
            .mode(BUY)
            .asOfDate(LocalDate.of(2026, 1, 15))
            .manualAdjustments(Map.of())
            .status(PROCESSING)
            .build();
    var input =
        FundTransactionInput.builder()
            .fund(TUV100)
            .positions(List.of())
            .modelWeights(List.of())
            .grossPortfolioValue(new BigDecimal("1000000"))
            .cashBuffer(ZERO)
            .liabilities(ZERO)
            .freeCash(new BigDecimal("1000"))
            .minTransactionThreshold(new BigDecimal("5000"))
            .positionLimits(Map.of())
            .fastSellIsins(Set.of())
            .build();
    var calculationResult =
        new FundCalculationResult(
            TUV100,
            BUY,
            input,
            List.of(),
            netInvestable(input),
            "No trades: mode=BUY, reason=freeCashBelowMinTransactionThreshold",
            List.of());
    given(inputService.gatherInput(TUV100, command.getAsOfDate(), Map.of(), noResolvedPrices()))
        .willReturn(input);
    given(calculationEngine.calculate(input, BUY)).willReturn(calculationResult);
    given(batchRepository.save(any(TransactionBatch.class)))
        .willAnswer(
            invocation -> {
              TransactionBatch batch = invocation.getArgument(0);
              batch.setId(1L);
              return batch;
            });

    service.processCommand(command);

    verify(auditEventRepository)
        .save(
            argThat(
                event ->
                    "No trades: mode=BUY, reason=freeCashBelowMinTransactionThreshold"
                        .equals(summaryValue(event, "noTradeReason"))));
  }

  @Test
  void processCommand_usesCommandActorForBatchCreatorAndAuditActor() {
    var command =
        TransactionCommand.builder()
            .id(16L)
            .fund(TUV100)
            .mode(BUY)
            .asOfDate(LocalDate.of(2026, 1, 15))
            .manualAdjustments(Map.of())
            .actor("operator-7")
            .status(PROCESSING)
            .build();
    var input =
        FundTransactionInput.builder()
            .fund(TUV100)
            .positions(List.of())
            .modelWeights(List.of())
            .grossPortfolioValue(new BigDecimal("1000000"))
            .cashBuffer(ZERO)
            .liabilities(ZERO)
            .freeCash(ZERO)
            .minTransactionThreshold(new BigDecimal("5000"))
            .positionLimits(Map.of())
            .fastSellIsins(Set.of())
            .build();
    var calculationResult =
        new FundCalculationResult(
            TUV100, BUY, input, List.of(), netInvestable(input), null, List.of());
    given(inputService.gatherInput(TUV100, command.getAsOfDate(), Map.of(), noResolvedPrices()))
        .willReturn(input);
    given(calculationEngine.calculate(input, BUY)).willReturn(calculationResult);
    given(batchRepository.save(any(TransactionBatch.class)))
        .willAnswer(
            invocation -> {
              TransactionBatch batch = invocation.getArgument(0);
              batch.setId(1L);
              return batch;
            });

    var result = (ProcessCommandResult) service.processCommand(command);

    assertThat(result.batch().getCreatedBy()).isEqualTo("operator-7");
    verify(auditEventRepository).save(argThat(event -> "operator-7".equals(event.getActor())));
  }

  @Test
  void processCommand_actorlessCommandFallsBackToSystemActor() {
    var command =
        TransactionCommand.builder()
            .id(17L)
            .fund(TUV100)
            .mode(BUY)
            .asOfDate(LocalDate.of(2026, 1, 15))
            .manualAdjustments(Map.of())
            .status(PROCESSING)
            .build();
    var input =
        FundTransactionInput.builder()
            .fund(TUV100)
            .positions(List.of())
            .modelWeights(List.of())
            .grossPortfolioValue(new BigDecimal("1000000"))
            .cashBuffer(ZERO)
            .liabilities(ZERO)
            .freeCash(ZERO)
            .minTransactionThreshold(new BigDecimal("5000"))
            .positionLimits(Map.of())
            .fastSellIsins(Set.of())
            .build();
    var calculationResult =
        new FundCalculationResult(
            TUV100, BUY, input, List.of(), netInvestable(input), null, List.of());
    given(inputService.gatherInput(TUV100, command.getAsOfDate(), Map.of(), noResolvedPrices()))
        .willReturn(input);
    given(calculationEngine.calculate(input, BUY)).willReturn(calculationResult);
    given(batchRepository.save(any(TransactionBatch.class)))
        .willAnswer(
            invocation -> {
              TransactionBatch batch = invocation.getArgument(0);
              batch.setId(1L);
              return batch;
            });

    var result = (ProcessCommandResult) service.processCommand(command);

    assertThat(result.batch().getCreatedBy()).isEqualTo("system");
    verify(auditEventRepository).save(argThat(event -> "system".equals(event.getActor())));
  }

  @Test
  void processCommand_recordsNetInvestableInSummary() {
    var command =
        TransactionCommand.builder()
            .id(11L)
            .fund(TUV100)
            .mode(BUY)
            .asOfDate(LocalDate.of(2026, 1, 15))
            .manualAdjustments(Map.of())
            .status(PROCESSING)
            .build();
    var input =
        FundTransactionInput.builder()
            .fund(TUV100)
            .positions(List.of(new PositionSnapshot("IE00A", new BigDecimal("500000"))))
            .modelWeights(List.of(new ModelWeight("IE00A", new BigDecimal("1.00"))))
            .grossPortfolioValue(new BigDecimal("1000000"))
            .cashBuffer(new BigDecimal("50000"))
            .liabilities(ZERO)
            .freeCash(new BigDecimal("100000"))
            .minTransactionThreshold(new BigDecimal("5000"))
            .positionLimits(Map.of())
            .fastSellIsins(Set.of())
            .build();
    var trades = List.<TradeCalculation>of();
    var calculationResult =
        new FundCalculationResult(
            TUV100, BUY, input, trades, new BigDecimal("950000"), null, List.of());
    given(inputService.gatherInput(TUV100, command.getAsOfDate(), Map.of(), noResolvedPrices()))
        .willReturn(input);
    given(calculationEngine.calculate(input, BUY)).willReturn(calculationResult);
    given(batchRepository.save(any(TransactionBatch.class)))
        .willAnswer(
            invocation -> {
              TransactionBatch batch = invocation.getArgument(0);
              batch.setId(1L);
              return batch;
            });

    service.processCommand(command);

    verify(auditEventRepository)
        .save(argThat(event -> "950000".equals(summaryValue(event, "netInvestable"))));
  }

  @Test
  void processCommand_onSuccess_setsProcessedAtUsingClock() {
    var command =
        TransactionCommand.builder()
            .id(18L)
            .fund(TUV100)
            .mode(BUY)
            .asOfDate(LocalDate.of(2026, 1, 15))
            .manualAdjustments(Map.of())
            .status(PROCESSING)
            .build();
    var input =
        FundTransactionInput.builder()
            .fund(TUV100)
            .positions(List.of())
            .modelWeights(List.of())
            .grossPortfolioValue(new BigDecimal("1000000"))
            .cashBuffer(ZERO)
            .liabilities(ZERO)
            .freeCash(ZERO)
            .minTransactionThreshold(new BigDecimal("5000"))
            .positionLimits(Map.of())
            .fastSellIsins(Set.of())
            .build();
    var calculationResult =
        new FundCalculationResult(
            TUV100, BUY, input, List.of(), netInvestable(input), null, List.of());
    var fixedInstant = Instant.parse("2026-01-15T10:00:00Z");
    given(clock.instant()).willReturn(fixedInstant);
    given(inputService.gatherInput(TUV100, command.getAsOfDate(), Map.of(), noResolvedPrices()))
        .willReturn(input);
    given(calculationEngine.calculate(input, BUY)).willReturn(calculationResult);
    given(batchRepository.save(any(TransactionBatch.class)))
        .willAnswer(
            invocation -> {
              TransactionBatch batch = invocation.getArgument(0);
              batch.setId(1L);
              return batch;
            });

    service.processCommand(command);

    assertThat(command.getProcessedAt()).isEqualTo(fixedInstant);
  }

  @Test
  void processCommand_leavesEtfOrderQuantityNullWhenResolvedPriceHasNoUsedPrice() {
    var command = givenSingleEtfBuyCommandPricedAt(null);

    var result = (ProcessCommandResult) service.processCommand(command);

    var order = orderByIsin(result, "IE00ETF");
    assertThat(order.getOrderQuantity()).isNull();
    assertThat(order.getComment()).isNull();
  }

  @Test
  @SuppressWarnings("unchecked")
  void processCommand_enrichesAuditOutputWithOrderDetailsPerIsin() {
    var command =
        TransactionCommand.builder()
            .id(19L)
            .fund(TUV100)
            .mode(BUY)
            .asOfDate(LocalDate.of(2026, 1, 15))
            .manualAdjustments(Map.of())
            .status(PROCESSING)
            .build();
    var input =
        FundTransactionInput.builder()
            .fund(TUV100)
            .positions(List.of(new PositionSnapshot("IE00A", new BigDecimal("500000"))))
            .modelWeights(List.of(new ModelWeight("IE00A", new BigDecimal("1.00"))))
            .grossPortfolioValue(new BigDecimal("1000000"))
            .cashBuffer(new BigDecimal("50000"))
            .liabilities(ZERO)
            .freeCash(new BigDecimal("100000"))
            .minTransactionThreshold(new BigDecimal("5000"))
            .positionLimits(Map.of())
            .fastSellIsins(Set.of())
            .instrumentTypes(Map.of("IE00A", InstrumentType.ETF))
            .orderVenues(Map.of("IE00A", OrderVenue.SEB))
            .build();
    var trades =
        List.of(
            new TradeCalculation(
                "IE00A", new BigDecimal("100000"), new BigDecimal("0.60"), LimitStatus.OK));
    var calculationResult =
        new FundCalculationResult(
            TUV100, BUY, input, trades, netInvestable(input), null, List.of());
    given(inputService.gatherInput(TUV100, command.getAsOfDate(), Map.of(), noResolvedPrices()))
        .willReturn(input);
    given(calculationEngine.calculate(input, BUY)).willReturn(calculationResult);
    given(batchRepository.save(any(TransactionBatch.class)))
        .willAnswer(
            invocation -> {
              TransactionBatch batch = invocation.getArgument(0);
              batch.setId(1L);
              return batch;
            });
    given(positionPriceResolver.resolve("IE00A", command.getAsOfDate()))
        .willReturn(Optional.of(ResolvedPrice.builder().usedPrice(new BigDecimal("2")).build()));

    service.processCommand(command);

    verify(auditEventRepository)
        .save(
            argThat(
                event -> {
                  var output = (List<Map<String, Object>>) event.getPayload().get("output");
                  var trade = output.get(0);
                  return "BUY".equals(trade.get("side"))
                      && "SEB".equals(trade.get("venue"))
                      && "ETF".equals(trade.get("instrumentType"))
                      && "50000".equals(trade.get("quantity"));
                }));
  }

  @Test
  @SuppressWarnings("unchecked")
  void serializeInput_serializesAllFieldsToPlainStrings() {
    var input =
        FundTransactionInput.builder()
            .fund(TUV100)
            .positions(List.of(new PositionSnapshot("IE00A", new BigDecimal("500000"))))
            .modelWeights(List.of(new ModelWeight("IE00A", new BigDecimal("1.00"))))
            .grossPortfolioValue(new BigDecimal("1000000"))
            .cashBuffer(new BigDecimal("50000"))
            .liabilities(ZERO)
            .receivables(ZERO)
            .freeCash(new BigDecimal("100000"))
            .minTransactionThreshold(new BigDecimal("5000"))
            .positionLimits(
                Map.of(
                    "IE00A",
                    new PositionLimitSnapshot(new BigDecimal("0.10"), new BigDecimal("0.15"))))
            .fastSellIsins(Set.of("IE00A"))
            .positionDate(LocalDate.of(2026, 1, 14))
            .modelEffectiveDate(LocalDate.of(2026, 1, 1))
            .build();

    var manualAdjustments = Map.<String, Object>of("IE00A", "10000");

    var result = TransactionInputPayloads.serializeInput(input, manualAdjustments);

    assertThat(result).containsEntry("grossPortfolioValue", "1000000");
    assertThat(result).containsEntry("freeCash", "100000");
    assertThat(result).containsEntry("cashBuffer", "50000");
    assertThat(result).containsEntry("liabilities", "0");
    assertThat(result).containsEntry("receivables", "0");
    assertThat(result).containsEntry("minTransactionThreshold", "5000");
    assertThat(result).containsEntry("positionDate", "2026-01-14");
    assertThat(result).containsEntry("modelEffectiveDate", "2026-01-01");
    assertThat(result).doesNotContainKey("liabilityBreakdown");
    assertThat(result).containsKey("positions");
    assertThat(result).containsKey("fastSellIsins");
    assertThat(result).containsEntry("manualAdjustments", manualAdjustments);

    var modelWeights = (List<Map<String, Object>>) result.get("modelWeights");
    assertThat(modelWeights)
        .singleElement()
        .satisfies(
            weight -> {
              assertThat(weight).containsEntry("isin", "IE00A");
              assertThat(weight).containsEntry("weight", "1.00");
            });

    var positionLimits = (Map<String, Map<String, Object>>) result.get("positionLimits");
    assertThat(positionLimits.get("IE00A"))
        .containsEntry("softLimit", "0.10")
        .containsEntry("hardLimit", "0.15");
  }

  @Test
  @SuppressWarnings("unchecked")
  void serializeInput_serializesPositionQuantityUnitPriceAndCurrentWeight() {
    var input =
        FundTransactionInput.builder()
            .fund(TUV100)
            .positions(
                List.of(
                    new PositionSnapshot(
                        "IE00A",
                        new BigDecimal("500000"),
                        new BigDecimal("1000"),
                        new BigDecimal("500"))))
            .modelWeights(List.of(new ModelWeight("IE00A", new BigDecimal("1.00"))))
            .grossPortfolioValue(new BigDecimal("1000000"))
            .cashBuffer(new BigDecimal("50000"))
            .liabilities(ZERO)
            .receivables(ZERO)
            .freeCash(new BigDecimal("100000"))
            .minTransactionThreshold(new BigDecimal("5000"))
            .positionLimits(Map.of())
            .fastSellIsins(Set.of())
            .build();

    var result = TransactionInputPayloads.serializeInput(input, Map.of());

    var positions = (List<Map<String, Object>>) result.get("positions");
    assertThat(positions)
        .singleElement()
        .satisfies(
            position -> {
              assertThat(position).containsEntry("isin", "IE00A");
              assertThat(position).containsEntry("marketValue", "500000");
              assertThat(position).containsEntry("quantity", "1000");
              assertThat(position).containsEntry("unitPrice", "500");
              assertThat(position).containsEntry("currentWeight", "0.500000");
            });
  }

  @Test
  @SuppressWarnings("unchecked")
  void serializeInput_omitsCurrentWeightWhenGrossPortfolioValueIsZero() {
    var input =
        FundTransactionInput.builder()
            .fund(TUV100)
            .positions(List.of(new PositionSnapshot("IE00A", new BigDecimal("500000"))))
            .modelWeights(List.of())
            .grossPortfolioValue(ZERO)
            .cashBuffer(ZERO)
            .liabilities(ZERO)
            .receivables(ZERO)
            .freeCash(ZERO)
            .minTransactionThreshold(ZERO)
            .positionLimits(Map.of())
            .fastSellIsins(Set.of())
            .build();

    var result = TransactionInputPayloads.serializeInput(input, Map.of());

    var positions = (List<Map<String, Object>>) result.get("positions");
    assertThat(positions)
        .singleElement()
        .satisfies(position -> assertThat(position).doesNotContainKey("currentWeight"));
  }

  @Test
  @SuppressWarnings("unchecked")
  void serializeInput_serializesLiabilityBreakdownAndCashTriple() {
    var input =
        FundTransactionInput.builder()
            .fund(TUV100)
            .positions(List.of())
            .modelWeights(List.of())
            .grossPortfolioValue(new BigDecimal("1000000"))
            .cashBuffer(ZERO)
            .liabilities(new BigDecimal("9000"))
            .receivables(ZERO)
            .freeCash(new BigDecimal("91000"))
            .minTransactionThreshold(new BigDecimal("5000"))
            .positionLimits(Map.of())
            .fastSellIsins(Set.of())
            .liabilityBreakdown(
                new LiabilityBreakdown(
                    new BigDecimal("3000"),
                    new BigDecimal("2000"),
                    new BigDecimal("700"),
                    new BigDecimal("800"),
                    new BigDecimal("-4000"),
                    new BigDecimal("1500"),
                    new BigDecimal("500"),
                    new BigDecimal("1100"),
                    new BigDecimal("350"),
                    new BigDecimal("600"),
                    new BigDecimal("900"),
                    new BigDecimal("400"),
                    new BigDecimal("250"),
                    new BigDecimal("650"),
                    new BigDecimal("450"),
                    new BigDecimal("700")))
            .reportCash(new BigDecimal("100000"))
            .appliedCash(new BigDecimal("100000"))
            .ledgerCash(new BigDecimal("95000"))
            .build();

    var result = TransactionInputPayloads.serializeInput(input, Map.of());

    var breakdown = (Map<String, Object>) result.get("liabilityBreakdown");
    assertThat(breakdown)
        .containsEntry("managementFee", "3000")
        .containsEntry("depotFee", "2000")
        .containsEntry("pevaRava", "700")
        .containsEntry("r16", "800")
        .containsEntry("r45Net", "-4000")
        .containsEntry("pendingBuys", "1500")
        .containsEntry("pendingSells", "500")
        .containsEntry("unsettledTradePayables", "1100")
        .containsEntry("unsettledTradeReceivables", "350")
        .containsEntry("unreconciledBankReceipts", "600")
        .containsEntry("fundUnitsReservedValue", "900")
        .containsEntry("incomingPaymentsClearing", "400")
        .containsEntry("unitReceivable", "250")
        .containsEntry("unitReceivableReported", "650")
        .containsEntry("unitReceivableReceived", "450");
    assertThat(result).containsEntry("reportCash", "100000");
    assertThat(result).containsEntry("appliedCash", "100000");
    assertThat(result).containsEntry("ledgerCash", "95000");
    assertThat(result).containsEntry("cashDifference", "5000");
  }

  @Test
  void serializeTrades_serializesUntradedIsinsWithBaseShape() {
    var trades =
        List.of(
            new TradeCalculation(
                "IE00A", new BigDecimal("100000"), new BigDecimal("0.60"), LimitStatus.OK));

    var result = TransactionAuditPayloads.serializeTrades(trades, Map.of(), Map.of(), List.of());

    assertThat(result)
        .singleElement()
        .satisfies(
            trade -> {
              assertThat(trade)
                  .containsOnlyKeys("isin", "tradeAmount", "projectedWeight", "limitStatus");
              assertThat(trade).containsEntry("isin", "IE00A");
              assertThat(trade).containsEntry("tradeAmount", "100000");
              assertThat(trade).containsEntry("projectedWeight", "0.60");
              assertThat(trade).containsEntry("limitStatus", "OK");
            });
  }

  @Test
  void serializeTrades_enrichesExecutedTradesFromOrders() {
    var trades =
        List.of(
            new TradeCalculation(
                "IE00ETF", new BigDecimal("50000"), new BigDecimal("0.55"), LimitStatus.OK),
            new TradeCalculation("LU00UNTRADED", ZERO, new BigDecimal("0.10"), LimitStatus.OK));
    var order =
        TransactionOrder.builder()
            .instrumentIsin("IE00ETF")
            .transactionType(TransactionType.BUY)
            .instrumentType(InstrumentType.ETF)
            .orderVenue(OrderVenue.SEB)
            .orderQuantity(new BigDecimal("16666.666667"))
            .build();

    var result =
        TransactionAuditPayloads.serializeTrades(
            trades, Map.of("IE00ETF", order), Map.of(), List.of());

    assertThat(result.get(0))
        .containsEntry("isin", "IE00ETF")
        .containsEntry("tradeAmount", "50000")
        .containsEntry("quantity", "16666.666667")
        .containsEntry("side", "BUY")
        .containsEntry("venue", "SEB")
        .containsEntry("instrumentType", "ETF");
    assertThat(result.get(1))
        .containsOnlyKeys("isin", "tradeAmount", "projectedWeight", "limitStatus");
  }

  @Test
  void serializePriceResolutions_serializesResolvedPriceFieldsAndTolersatesNull() {
    var resolved =
        ResolvedPrice.builder()
            .usedPrice(new BigDecimal("12.5"))
            .priceSource(PriceSource.EODHD)
            .validationStatus(ValidationStatus.OK)
            .priceDate(LocalDate.of(2026, 1, 14))
            .build();
    var resolutions = new java.util.LinkedHashMap<String, TradePrepPrice>();
    resolutions.put("IE00ETF", new TradePrepPrice.IndexPrice(resolved));
    resolutions.put("LU00NOPRICE", null);

    var result = TransactionAuditPayloads.serializePriceResolutions(resolutions);

    assertThat(result.get(0))
        .containsEntry("isin", "IE00ETF")
        .containsEntry("price", "12.5")
        .containsEntry("priceDate", "2026-01-14")
        .containsEntry("priceSource", "EODHD")
        .containsEntry("validationStatus", "OK");
    assertThat(result.get(1)).containsOnlyKeys("isin");
  }

  @Test
  void processCommand_onError_setsFailedStatus() {
    var command =
        TransactionCommand.builder()
            .id(1L)
            .fund(TUV100)
            .mode(BUY)
            .asOfDate(LocalDate.of(2026, 1, 15))
            .manualAdjustments(Map.of())
            .status(PROCESSING)
            .build();

    when(clock.instant()).thenReturn(Instant.parse("2026-01-15T10:00:00Z"));
    when(inputService.gatherInput(any(), any(), any(), any()))
        .thenThrow(new IllegalStateException("No position data found"));

    var result = service.processCommand(command);

    assertThat(result).isEqualTo(new CommandOutcome.Failed());
    assertThat(command.getStatus()).isEqualTo(FAILED);
    assertThat(command.getErrorMessage()).isNotNull();
    assertThat(command.getProcessedAt()).isNotNull();
    verify(commandRepository).save(command);
  }

  @Test
  void processCommand_readsTheGatesAndEveryInputFromOneSnapshotSoAReuploadMidRunCannotMixVersions()
      throws NoSuchMethodException {
    Transactional transactional =
        TransactionPreparationService.class
            .getMethod("processCommand", TransactionCommand.class)
            .getAnnotation(Transactional.class);

    assertThat(transactional.isolation()).isEqualTo(Isolation.REPEATABLE_READ);
  }

  @Test
  void processCommand_whenAnInputGateStopsTheFund_failsWithoutGatheringInputOrMakingADraft() {
    var command =
        TransactionCommand.builder()
            .id(17L)
            .fund(TUK75)
            .mode(BUY)
            .asOfDate(LocalDate.of(2026, 11, 18))
            .manualAdjustments(Map.of())
            .status(PROCESSING)
            .build();
    given(clock.instant()).willReturn(Instant.parse("2026-11-18T08:00:00Z"));
    var stop =
        new CommandOutcome.StoppedByInputGates(
            TUK75,
            LocalDate.of(2026, 11, 18),
            List.of(
                new InputGateFailure.StalePositionReport(
                    LocalDate.of(2026, 11, 13), LocalDate.of(2026, 11, 17)),
                new InputGateFailure.MissingR45(
                    LocalDate.of(2026, 11, 18), LocalDate.of(2026, 11, 17))));
    willThrow(new TradePrepInputGateException(stop)).given(inputGates).verify(command);

    var result = service.processCommand(command);

    assertThat(result).isEqualTo(stop);
    assertThat(command.getStatus()).isEqualTo(FAILED);
    assertThat(command.getErrorMessage())
        .isEqualTo(
            "Trade prep inputs missing or stale, no DRAFT made: fund=TUK75, asOfDate=2026-11-18:"
                + " SEB positsiooniraport on 2026-11-13, vaja 2026-11-17: küsi 2026-11-17 raport"
                + " SEB-lt; R45 2026-11-18 puudub (viimane 2026-11-17): lae R45 EPIS-ist");
    assertThat(command.getBatchId()).isNull();
    assertThat(command.getProcessedAt()).isEqualTo(Instant.parse("2026-11-18T08:00:00Z"));
    verifyNoInteractions(inputService, calculationEngine, batchRepository, orderRepository);
    verify(auditEventRepository)
        .save(
            argThat(
                event ->
                    "CALCULATION_FAILED".equals(event.getEventType())
                        && event.getBatch() == null
                        && TradePrepInputGateException.class
                            .getName()
                            .equals(event.getPayload().get("exceptionClass"))
                        && !event.getPayload().containsKey("input")));
  }

  @Test
  void processCommand_whenAnInputGateStopsTheFund_recordsEachFailureByItsKindInTheAuditEvent() {
    var command =
        TransactionCommand.builder()
            .id(18L)
            .fund(TUK75)
            .mode(BUY)
            .asOfDate(LocalDate.of(2026, 11, 18))
            .manualAdjustments(Map.of())
            .status(PROCESSING)
            .build();
    given(clock.instant()).willReturn(Instant.parse("2026-11-18T08:00:00Z"));
    var stalePositions =
        new InputGateFailure.StalePositionReport(
            LocalDate.of(2026, 11, 13), LocalDate.of(2026, 11, 17));
    var noR45 = new InputGateFailure.NoR45Loaded(LocalDate.of(2026, 11, 18));
    willThrow(
            new TradePrepInputGateException(
                new CommandOutcome.StoppedByInputGates(
                    TUK75, LocalDate.of(2026, 11, 18), List.of(stalePositions, noR45))))
        .given(inputGates)
        .verify(command);

    service.processCommand(command);

    verify(auditEventRepository)
        .save(
            argThat(
                event ->
                    "CALCULATION_FAILED".equals(event.getEventType())
                        && List.of(
                                Map.of(
                                    "kind",
                                    "STALE_POSITION_REPORT",
                                    "reason",
                                    stalePositions.slackLine(),
                                    "details",
                                    Map.of(
                                        "reportTypes", List.of("POSITIONS"),
                                        "latestReportDate", "2026-11-13",
                                        "requiredReportDate", "2026-11-17")),
                                Map.of(
                                    "kind",
                                    "NO_R45_LOADED",
                                    "reason",
                                    noR45.slackLine(),
                                    "details",
                                    Map.of(
                                        "reportTypes", List.of("R45"), "reportDate", "2026-11-18")))
                            .equals(event.getPayload().get("inputGateFailures"))));
  }

  @Test
  void processCommand_whenTheCalculationFailsForAnotherReason_recordsNoGateFailures() {
    var command =
        TransactionCommand.builder()
            .id(19L)
            .fund(TUK75)
            .mode(BUY)
            .asOfDate(LocalDate.of(2026, 11, 18))
            .manualAdjustments(Map.of())
            .status(PROCESSING)
            .build();
    given(clock.instant()).willReturn(Instant.parse("2026-11-18T08:00:00Z"));
    willThrow(new IllegalStateException("No positions")).given(inputGates).verify(command);

    service.processCommand(command);

    verify(auditEventRepository)
        .save(
            argThat(
                event ->
                    "CALCULATION_FAILED".equals(event.getEventType())
                        && !event.getPayload().containsKey("inputGateFailures")));
  }

  @Test
  void processCommand_onFailureWithACashOverride_recordsTheCashAndItsComment() {
    var command =
        TransactionCommand.builder()
            .id(15L)
            .fund(TUV100)
            .mode(BUY)
            .asOfDate(LocalDate.of(2026, 1, 15))
            .manualAdjustments(Map.of())
            .cash(new BigDecimal("40000"))
            .cashComment("Cash line confirmed with the custodian")
            .status(PROCESSING)
            .build();

    given(clock.instant()).willReturn(Instant.parse("2026-01-15T10:00:00Z"));
    given(inputService.gatherInput(any(), any(), any(), any(), any()))
        .willThrow(new IllegalStateException("No position data found"));

    service.processCommand(command);

    verify(auditEventRepository)
        .save(
            argThat(
                event ->
                    "CALCULATION_FAILED".equals(event.getEventType())
                        && "40000".equals(event.getPayload().get("cash"))
                        && "Cash line confirmed with the custodian"
                            .equals(event.getPayload().get("cashComment"))));
  }

  @Test
  void processCommand_withACashFigureButNoComment_failsWithoutGatheringInput() {
    var command =
        TransactionCommand.builder()
            .id(16L)
            .fund(TUV100)
            .mode(BUY)
            .asOfDate(LocalDate.of(2026, 1, 15))
            .manualAdjustments(Map.of())
            .cash(new BigDecimal("40000"))
            .status(PROCESSING)
            .build();
    given(clock.instant()).willReturn(Instant.parse("2026-01-15T10:00:00Z"));

    var result = service.processCommand(command);

    assertThat(result).isEqualTo(new CommandOutcome.Failed());
    assertThat(command.getStatus()).isEqualTo(FAILED);
    verifyNoInteractions(inputService, calculationEngine);
    verify(auditEventRepository)
        .save(
            argThat(
                event ->
                    "CALCULATION_FAILED".equals(event.getEventType())
                        && "40000".equals(event.getPayload().get("cash"))
                        && !event.getPayload().containsKey("cashComment")
                        && !event.getPayload().containsKey("input")));
  }

  @Test
  void processCommand_onEarlyFailure_writesCalculationFailedWithoutBatchOrInput() {
    var command =
        TransactionCommand.builder()
            .id(14L)
            .fund(TUV100)
            .mode(BUY)
            .asOfDate(LocalDate.of(2026, 1, 15))
            .manualAdjustments(Map.of("additionalLiabilities", "1000"))
            .status(PROCESSING)
            .build();

    given(clock.instant()).willReturn(Instant.parse("2026-01-15T10:00:00Z"));
    given(inputService.gatherInput(any(), any(), any(), any()))
        .willThrow(new IllegalStateException("No position data found"));

    service.processCommand(command);

    verify(auditEventRepository)
        .save(
            argThat(
                event ->
                    "CALCULATION_FAILED".equals(event.getEventType())
                        && "14".equals(event.getDedupKey())
                        && event.getBatch() == null
                        && "TUV100".equals(event.getPayload().get("fund"))
                        && "2026-01-15".equals(event.getPayload().get("asOfDate"))
                        && "java.lang.IllegalStateException"
                            .equals(event.getPayload().get("exceptionClass"))
                        && "No position data found".equals(event.getPayload().get("errorMessage"))
                        && event.getPayload().containsKey("manualAdjustments")
                        && !event.getPayload().containsKey("input")));
  }

  @Test
  void processCommand_whenReadingTheGatewayCashFails_makesNoDraftNextToTheFailedCommand() {
    var command =
        TransactionCommand.builder()
            .id(16L)
            .fund(TUV100)
            .mode(BUY)
            .asOfDate(LocalDate.of(2026, 1, 15))
            .manualAdjustments(Map.of())
            .status(PROCESSING)
            .build();
    given(clock.instant()).willReturn(Instant.parse("2026-01-15T10:00:00Z"));
    given(inputService.gatherInput(TUV100, command.getAsOfDate(), Map.of(), noResolvedPrices()))
        .willThrow(new IllegalStateException("connection lost"));

    var result = service.processCommand(command);

    assertThat(result).isEqualTo(new CommandOutcome.Failed());
    assertThat(command.getStatus()).isEqualTo(FAILED);
    assertThat(command.getBatchId()).isNull();
    verifyNoInteractions(batchRepository, orderRepository);
  }

  @Test
  void processCommand_onFailureAfterBatchCreated_attachesBatchAndInput() {
    var command =
        TransactionCommand.builder()
            .id(15L)
            .fund(TUV100)
            .mode(BUY)
            .asOfDate(LocalDate.of(2026, 1, 15))
            .manualAdjustments(Map.of())
            .status(PROCESSING)
            .build();
    var input =
        FundTransactionInput.builder()
            .fund(TUV100)
            .positions(List.of(new PositionSnapshot("IE00A", new BigDecimal("500000"))))
            .modelWeights(List.of(new ModelWeight("IE00A", new BigDecimal("1.00"))))
            .grossPortfolioValue(new BigDecimal("1000000"))
            .cashBuffer(new BigDecimal("50000"))
            .liabilities(ZERO)
            .receivables(ZERO)
            .freeCash(new BigDecimal("100000"))
            .minTransactionThreshold(new BigDecimal("5000"))
            .positionLimits(Map.of())
            .fastSellIsins(Set.of())
            .instrumentTypes(Map.of("IE00A", InstrumentType.ETF))
            .orderVenues(Map.of("IE00A", OrderVenue.SEB))
            .build();
    var trades =
        List.of(
            new TradeCalculation(
                "IE00A", new BigDecimal("100000"), new BigDecimal("0.60"), LimitStatus.OK));
    var calculationResult =
        new FundCalculationResult(
            TUV100, BUY, input, trades, netInvestable(input), null, List.of());

    given(clock.instant()).willReturn(Instant.parse("2026-01-15T10:00:00Z"));
    given(inputService.gatherInput(TUV100, command.getAsOfDate(), Map.of(), noResolvedPrices()))
        .willReturn(input);
    given(calculationEngine.calculate(input, BUY)).willReturn(calculationResult);
    given(batchRepository.save(any(TransactionBatch.class)))
        .willAnswer(
            invocation -> {
              TransactionBatch batch = invocation.getArgument(0);
              batch.setId(1L);
              return batch;
            });
    given(orderRepository.saveAll(any())).willThrow(new IllegalStateException("db down"));

    service.processCommand(command);

    verify(auditEventRepository)
        .save(
            argThat(
                event ->
                    "CALCULATION_FAILED".equals(event.getEventType())
                        && event.getBatch() != null
                        && TUV100.equals(event.getBatch().getFund())
                        && event.getPayload().containsKey("input")));
  }

  @Test
  @SuppressWarnings("unchecked")
  void processCommand_onFailure_carriesInputWarningsIntoTheFailedPayload() {
    var command =
        TransactionCommand.builder()
            .id(16L)
            .fund(TUV100)
            .mode(BUY)
            .asOfDate(LocalDate.of(2026, 1, 15))
            .manualAdjustments(Map.of())
            .status(PROCESSING)
            .build();
    var feePolicyWarning =
        new CalculationWarning(
            CalculationWarningType.FEE_POLICY_UNRESOLVED, "Fee policy does not resolve");
    var input =
        FundTransactionInput.builder()
            .fund(TUV100)
            .positions(List.of(new PositionSnapshot("IE00A", new BigDecimal("500000"))))
            .modelWeights(List.of(new ModelWeight("IE00A", new BigDecimal("1.00"))))
            .grossPortfolioValue(new BigDecimal("1000000"))
            .cashBuffer(new BigDecimal("50000"))
            .liabilities(ZERO)
            .receivables(ZERO)
            .freeCash(new BigDecimal("100000"))
            .minTransactionThreshold(new BigDecimal("5000"))
            .positionLimits(Map.of())
            .fastSellIsins(Set.of())
            .inputWarnings(List.of(feePolicyWarning))
            .build();

    given(clock.instant()).willReturn(Instant.parse("2026-01-15T10:00:00Z"));
    given(inputService.gatherInput(TUV100, command.getAsOfDate(), Map.of(), noResolvedPrices()))
        .willReturn(input);
    given(calculationEngine.calculate(input, BUY))
        .willThrow(new IllegalStateException("engine blew up"));
    var savedEvents = new ArrayList<TransactionAuditEvent>();
    given(auditEventRepository.save(any()))
        .willAnswer(
            invocation -> {
              savedEvents.add(invocation.getArgument(0));
              return invocation.getArgument(0);
            });

    service.processCommand(command);

    assertThat(savedEvents)
        .filteredOn(event -> "CALCULATION_FAILED".equals(event.getEventType()))
        .singleElement()
        .extracting(event -> event.getPayload().get("calculationWarnings"))
        .isEqualTo(
            List.of(
                Map.of("type", "FEE_POLICY_UNRESOLVED", "message", "Fee policy does not resolve")));
  }

  @Test
  @SuppressWarnings("unchecked")
  void processCommand_onFailure_carriesTheCashSectionWarningsIntoTheFailedPayload() {
    var command =
        TransactionCommand.builder()
            .id(17L)
            .fund(TUV100)
            .mode(BUY)
            .asOfDate(LocalDate.of(2026, 1, 15))
            .manualAdjustments(Map.of())
            .status(PROCESSING)
            .build();
    var input =
        FundTransactionInput.builder()
            .fund(TUV100)
            .positions(List.of(new PositionSnapshot("IE00A", new BigDecimal("500000"))))
            .modelWeights(List.of(new ModelWeight("IE00A", new BigDecimal("1.00"))))
            .grossPortfolioValue(new BigDecimal("1000000"))
            .cashBuffer(new BigDecimal("50000"))
            .liabilities(ZERO)
            .receivables(ZERO)
            .freeCash(new BigDecimal("100000"))
            .minTransactionThreshold(new BigDecimal("5000"))
            .positionLimits(Map.of())
            .fastSellIsins(Set.of())
            .inputWarnings(
                List.of(
                    new CalculationWarning(
                        CalculationWarningType.FEE_POLICY_UNRESOLVED,
                        "Fee policy does not resolve")))
            .cashSection(
                new CashSection(
                    new CashSourceReport(
                        CashSource.OPERATOR_AMOUNT,
                        new GatewayCash.NoCurrentDayReportToday(),
                        null,
                        List.of(),
                        GatewayHold.NONE),
                    List.of(),
                    List.of(
                        new UnmatchedSettlement(
                            new TradeSettlementBooking(
                                TUV100,
                                null,
                                "SEB-REF-2",
                                "IE00SOLD0002",
                                LocalDate.of(2026, 1, 15),
                                new BigDecimal("70000.00"),
                                new BigDecimal("-1000")),
                            UnmatchedSettlement.Reason.SOLD_UNITS_MAY_STILL_BE_HELD)),
                    R16Reserve.NONE))
            .build();

    given(clock.instant()).willReturn(Instant.parse("2026-01-15T10:00:00Z"));
    given(inputService.gatherInput(TUV100, command.getAsOfDate(), Map.of(), noResolvedPrices()))
        .willReturn(input);
    given(calculationEngine.calculate(input, BUY))
        .willThrow(new IllegalStateException("engine blew up"));
    var savedEvents = new ArrayList<TransactionAuditEvent>();
    given(auditEventRepository.save(any()))
        .willAnswer(
            invocation -> {
              savedEvents.add(invocation.getArgument(0));
              return invocation.getArgument(0);
            });

    service.processCommand(command);

    assertThat(savedEvents)
        .filteredOn(event -> "CALCULATION_FAILED".equals(event.getEventType()))
        .singleElement()
        .extracting(event -> event.getPayload().get("calculationWarnings"))
        .isEqualTo(
            List.of(
                Map.of("type", "FEE_POLICY_UNRESOLVED", "message", "Fee policy does not resolve"),
                Map.of(
                    "type",
                    "UNMATCHED_TRADE_SETTLEMENT",
                    "message",
                    "⚠️ SEB credited a fund sale whose units the position report may still hold,"
                        + " its cash is left out of the balance: fund=TUV100, isin=IE00SOLD0002,"
                        + " bookingDate=2026-01-15, amount=70000.00")));
  }

  @Test
  void processCommand_usesInstrumentTypeAndVenueFromInput() {
    var command =
        TransactionCommand.builder()
            .id(2L)
            .fund(TUV100)
            .mode(BUY)
            .asOfDate(LocalDate.of(2026, 1, 15))
            .manualAdjustments(Map.of())
            .status(PROCESSING)
            .build();

    var input =
        FundTransactionInput.builder()
            .fund(TUV100)
            .positions(
                List.of(
                    new PositionSnapshot("IE00ETF", new BigDecimal("300000")),
                    new PositionSnapshot("LU00FUND", new BigDecimal("200000"))))
            .modelWeights(
                List.of(
                    new ModelWeight("IE00ETF", new BigDecimal("0.60")),
                    new ModelWeight("LU00FUND", new BigDecimal("0.40"))))
            .grossPortfolioValue(new BigDecimal("600000"))
            .cashBuffer(new BigDecimal("10000"))
            .liabilities(ZERO)
            .freeCash(new BigDecimal("90000"))
            .minTransactionThreshold(new BigDecimal("5000"))
            .positionLimits(Map.of())
            .fastSellIsins(Set.of())
            .instrumentTypes(Map.of("IE00ETF", InstrumentType.ETF, "LU00FUND", InstrumentType.FUND))
            .orderVenues(Map.of("IE00ETF", OrderVenue.FT, "LU00FUND", OrderVenue.SEB))
            .build();

    var trades =
        List.of(
            new TradeCalculation(
                "IE00ETF", new BigDecimal("50000"), new BigDecimal("0.58"), LimitStatus.OK),
            new TradeCalculation(
                "LU00FUND", new BigDecimal("40000"), new BigDecimal("0.40"), LimitStatus.OK));

    var calculationResult =
        new FundCalculationResult(
            TUV100, BUY, input, trades, netInvestable(input), null, List.of());

    when(inputService.gatherInput(TUV100, command.getAsOfDate(), Map.of(), noResolvedPrices()))
        .thenReturn(input);
    when(calculationEngine.calculate(input, BUY)).thenReturn(calculationResult);
    when(batchRepository.save(any(TransactionBatch.class)))
        .thenAnswer(
            invocation -> {
              TransactionBatch batch = invocation.getArgument(0);
              batch.setId(1L);
              return batch;
            });

    var result = (ProcessCommandResult) service.processCommand(command);

    assertThat(result.orders()).hasSize(2);

    var etfOrder =
        result.orders().stream()
            .filter(order -> order.getInstrumentIsin().equals("IE00ETF"))
            .findFirst()
            .orElseThrow();
    assertThat(etfOrder.getInstrumentType()).isEqualTo(InstrumentType.ETF);
    assertThat(etfOrder.getOrderVenue()).isEqualTo(OrderVenue.FT);

    var fundOrder =
        result.orders().stream()
            .filter(order -> order.getInstrumentIsin().equals("LU00FUND"))
            .findFirst()
            .orElseThrow();
    assertThat(fundOrder.getInstrumentType()).isEqualTo(InstrumentType.FUND);
    assertThat(fundOrder.getOrderVenue()).isEqualTo(OrderVenue.SEB);
  }

  @Test
  void processCommand_withAVenueOverride_buildsTheEtfOrderForTheChosenVenueAndRecordsTheOverride() {
    var command =
        TransactionCommand.builder()
            .id(3L)
            .fund(TUV100)
            .mode(BUY)
            .asOfDate(LocalDate.of(2026, 1, 15))
            .venueOverrides(List.of(new VenueOverride("IE00ETF", OrderVenue.SEB)))
            .status(PROCESSING)
            .build();
    var input = etfThroughFtAndIndexFundThroughSeb();
    var trades =
        List.of(
            new TradeCalculation(
                "IE00ETF", new BigDecimal("50000"), new BigDecimal("0.58"), LimitStatus.OK),
            new TradeCalculation(
                "LU00FUND", new BigDecimal("40000"), new BigDecimal("0.40"), LimitStatus.OK));
    given(inputService.gatherInput(TUV100, command.getAsOfDate(), Map.of(), noResolvedPrices()))
        .willReturn(input);
    given(calculationEngine.calculate(any(), eq(BUY)))
        .willAnswer(
            invocation -> {
              FundTransactionInput calculated = invocation.getArgument(0);
              return new FundCalculationResult(
                  TUV100, BUY, calculated, trades, netInvestable(calculated), null, List.of());
            });
    given(batchRepository.save(any(TransactionBatch.class)))
        .willAnswer(invocation -> invocation.getArgument(0));

    var result = (ProcessCommandResult) service.processCommand(command);

    assertThat(result.orders())
        .extracting(TransactionOrder::getInstrumentIsin, TransactionOrder::getOrderVenue)
        .containsExactlyInAnyOrder(
            tuple("IE00ETF", OrderVenue.SEB), tuple("LU00FUND", OrderVenue.SEB));
    verify(auditEventRepository)
        .save(
            argThat(
                event ->
                    "CALCULATION_COMPLETED".equals(event.getEventType())
                        && List.of(Map.of("isin", "IE00ETF", "venue", "SEB"))
                            .equals(event.getPayload().get("venueOverrides"))));
  }

  @Test
  void processCommand_withAVenueOverrideForAnIndexFund_failsWithoutADraftAndRecordsTheOverride() {
    var command =
        TransactionCommand.builder()
            .id(4L)
            .fund(TUV100)
            .mode(BUY)
            .asOfDate(LocalDate.of(2026, 1, 15))
            .venueOverrides(List.of(new VenueOverride("LU00FUND", OrderVenue.FT)))
            .status(PROCESSING)
            .build();
    given(inputService.gatherInput(TUV100, command.getAsOfDate(), Map.of(), noResolvedPrices()))
        .willReturn(etfThroughFtAndIndexFundThroughSeb());

    var outcome = service.processCommand(command);

    assertThat(outcome).isEqualTo(new CommandOutcome.Failed());
    assertThat(command.getStatus()).isEqualTo(FAILED);
    verifyNoInteractions(calculationEngine, batchRepository, orderRepository);
    verify(auditEventRepository)
        .save(
            argThat(
                event ->
                    "CALCULATION_FAILED".equals(event.getEventType())
                        && List.of(Map.of("isin", "LU00FUND", "venue", "FT"))
                            .equals(event.getPayload().get("venueOverrides"))));
  }

  private static FundTransactionInput etfThroughFtAndIndexFundThroughSeb() {
    return FundTransactionInput.builder()
        .fund(TUV100)
        .positions(
            List.of(
                new PositionSnapshot("IE00ETF", new BigDecimal("300000")),
                new PositionSnapshot("LU00FUND", new BigDecimal("200000"))))
        .modelWeights(
            List.of(
                new ModelWeight("IE00ETF", new BigDecimal("0.60")),
                new ModelWeight("LU00FUND", new BigDecimal("0.40"))))
        .grossPortfolioValue(new BigDecimal("600000"))
        .cashBuffer(new BigDecimal("10000"))
        .liabilities(ZERO)
        .freeCash(new BigDecimal("90000"))
        .minTransactionThreshold(new BigDecimal("5000"))
        .instrumentTypes(Map.of("IE00ETF", InstrumentType.ETF, "LU00FUND", InstrumentType.FUND))
        .orderVenues(Map.of("IE00ETF", OrderVenue.FT, "LU00FUND", OrderVenue.SEB))
        .build();
  }

  @Test
  void processCommand_setsEtfOrderQuantityFromLatestPriceAndLeavesFundOrderQuantityNull() {
    var command =
        TransactionCommand.builder()
            .id(4L)
            .fund(TUV100)
            .mode(BUY)
            .asOfDate(LocalDate.of(2026, 1, 15))
            .manualAdjustments(Map.of())
            .status(PROCESSING)
            .build();

    var input =
        FundTransactionInput.builder()
            .fund(TUV100)
            .positions(
                List.of(
                    new PositionSnapshot("IE00ETF", new BigDecimal("300000")),
                    new PositionSnapshot(
                        "IE00ETF2",
                        new BigDecimal("100000"),
                        new BigDecimal("12500"),
                        new BigDecimal("8")),
                    new PositionSnapshot("LU00FUND", new BigDecimal("200000"))))
            .sellableUnits(
                Map.of(
                    "IE00ETF", new SellableUnits(new BigDecimal("1000000"), ZERO),
                    "IE00ETF2", new SellableUnits(new BigDecimal("1000000"), ZERO),
                    "LU00FUND", new SellableUnits(new BigDecimal("1000000"), ZERO)))
            .modelWeights(
                List.of(
                    new ModelWeight("IE00ETF", new BigDecimal("0.50")),
                    new ModelWeight("IE00ETF2", new BigDecimal("0.10")),
                    new ModelWeight("LU00FUND", new BigDecimal("0.40"))))
            .grossPortfolioValue(new BigDecimal("600000"))
            .cashBuffer(new BigDecimal("10000"))
            .liabilities(ZERO)
            .freeCash(new BigDecimal("90000"))
            .minTransactionThreshold(new BigDecimal("5000"))
            .positionLimits(Map.of())
            .fastSellIsins(Set.of())
            .instrumentTypes(
                Map.of(
                    "IE00ETF", InstrumentType.ETF,
                    "IE00ETF2", InstrumentType.ETF,
                    "LU00FUND", InstrumentType.FUND))
            .orderVenues(Map.of("IE00ETF", OrderVenue.SEB, "IE00ETF2", OrderVenue.SEB))
            .build();

    var trades =
        List.of(
            new TradeCalculation(
                "IE00ETF", new BigDecimal("50000"), new BigDecimal("0.55"), LimitStatus.OK),
            new TradeCalculation(
                "IE00ETF2", new BigDecimal("-30000"), new BigDecimal("0.08"), LimitStatus.OK),
            new TradeCalculation(
                "LU00FUND", new BigDecimal("40000"), new BigDecimal("0.40"), LimitStatus.OK));

    var calculationResult =
        new FundCalculationResult(
            TUV100, BUY, input, trades, netInvestable(input), null, List.of());

    when(inputService.gatherInput(TUV100, command.getAsOfDate(), Map.of(), noResolvedPrices()))
        .thenReturn(input);
    when(calculationEngine.calculate(input, BUY)).thenReturn(calculationResult);
    when(batchRepository.save(any(TransactionBatch.class)))
        .thenAnswer(
            invocation -> {
              TransactionBatch batch = invocation.getArgument(0);
              batch.setId(1L);
              return batch;
            });
    when(positionPriceResolver.resolve("IE00ETF", LocalDate.of(2026, 1, 15)))
        .thenReturn(Optional.of(ResolvedPrice.builder().usedPrice(new BigDecimal("3")).build()));
    when(positionPriceResolver.resolve("IE00ETF2", LocalDate.of(2026, 1, 15)))
        .thenReturn(Optional.of(ResolvedPrice.builder().usedPrice(new BigDecimal("8")).build()));

    var result = (ProcessCommandResult) service.processCommand(command);

    var etfBuyOrder = orderByIsin(result, "IE00ETF");
    assertThat(etfBuyOrder.getOrderQuantity()).isEqualTo(new BigDecimal("16666"));

    var etfSellOrder = orderByIsin(result, "IE00ETF2");
    assertThat(etfSellOrder.getOrderQuantity()).isEqualTo(new BigDecimal("3750"));

    var fundOrder = orderByIsin(result, "LU00FUND");
    assertThat(fundOrder.getOrderQuantity()).isNull();
    assertThat(etfBuyOrder.getComment()).isNull();

    verify(auditEventRepository)
        .save(argThat(event -> priceResolutionIsins(event).equals(List.of("IE00ETF", "IE00ETF2"))));
  }

  @Test
  void processCommand_leavesEtfOrderQuantityNullWhenNoPriceAvailable() {
    var command =
        TransactionCommand.builder()
            .id(5L)
            .fund(TUV100)
            .mode(BUY)
            .asOfDate(LocalDate.of(2026, 1, 15))
            .manualAdjustments(Map.of())
            .status(PROCESSING)
            .build();

    var input =
        FundTransactionInput.builder()
            .fund(TUV100)
            .positions(List.of(new PositionSnapshot("IE00ETF", new BigDecimal("300000"))))
            .modelWeights(List.of(new ModelWeight("IE00ETF", new BigDecimal("1.00"))))
            .grossPortfolioValue(new BigDecimal("600000"))
            .cashBuffer(new BigDecimal("10000"))
            .liabilities(ZERO)
            .freeCash(new BigDecimal("90000"))
            .minTransactionThreshold(new BigDecimal("5000"))
            .positionLimits(Map.of())
            .fastSellIsins(Set.of())
            .instrumentTypes(Map.of("IE00ETF", InstrumentType.ETF))
            .orderVenues(Map.of("IE00ETF", OrderVenue.SEB))
            .build();

    var trades =
        List.of(
            new TradeCalculation(
                "IE00ETF", new BigDecimal("50000"), new BigDecimal("0.55"), LimitStatus.OK));

    var calculationResult =
        new FundCalculationResult(
            TUV100, BUY, input, trades, netInvestable(input), null, List.of());

    when(inputService.gatherInput(TUV100, command.getAsOfDate(), Map.of(), noResolvedPrices()))
        .thenReturn(input);
    when(calculationEngine.calculate(input, BUY)).thenReturn(calculationResult);
    when(batchRepository.save(any(TransactionBatch.class)))
        .thenAnswer(
            invocation -> {
              TransactionBatch batch = invocation.getArgument(0);
              batch.setId(1L);
              return batch;
            });
    when(positionPriceResolver.resolve("IE00ETF", LocalDate.of(2026, 1, 15)))
        .thenReturn(Optional.empty());

    var result = (ProcessCommandResult) service.processCommand(command);

    var etfOrder = orderByIsin(result, "IE00ETF");
    assertThat(etfOrder.getOrderQuantity()).isNull();
  }

  @Test
  void processCommand_leavesEtfOrderQuantityNullWhenPriceIsZero() {
    var command = givenSingleEtfBuyCommandPricedAt(ZERO);

    var result = (ProcessCommandResult) service.processCommand(command);

    assertThat(orderByIsin(result, "IE00ETF").getOrderQuantity()).isNull();
  }

  @Test
  void processCommand_leavesEtfOrderQuantityNullWhenPriceIsNegative() {
    var command = givenSingleEtfBuyCommandPricedAt(new BigDecimal("-3"));

    var result = (ProcessCommandResult) service.processCommand(command);

    assertThat(orderByIsin(result, "IE00ETF").getOrderQuantity()).isNull();
  }

  @Test
  void processCommand_onUnexpectedRuntimeException_setsFailedStatusInsteadOfPropagating() {
    var command =
        TransactionCommand.builder()
            .id(10L)
            .fund(TUV100)
            .mode(BUY)
            .asOfDate(LocalDate.of(2026, 1, 15))
            .manualAdjustments(Map.of())
            .status(PROCESSING)
            .build();

    given(clock.instant()).willReturn(Instant.parse("2026-01-15T10:00:00Z"));
    given(inputService.gatherInput(any(), any(), any(), any()))
        .willThrow(new ArithmeticException("/ by zero"));

    var result = service.processCommand(command);

    assertThat(result).isEqualTo(new CommandOutcome.Failed());
    assertThat(command.getStatus()).isEqualTo(FAILED);
    assertThat(command.getErrorMessage()).isNotNull();
    assertThat(command.getProcessedAt()).isNotNull();
  }

  private TransactionCommand givenSingleEtfBuyCommandPricedAt(BigDecimal price) {
    return givenSingleEtfBuyCommandPricedAt(price, LocalDate.of(2026, 1, 15), null);
  }

  private TransactionCommand givenSingleEtfBuyCommandPricedAt(
      BigDecimal price, LocalDate priceDate, PriceSource priceSource) {
    var command =
        TransactionCommand.builder()
            .id(9L)
            .fund(TUV100)
            .mode(BUY)
            .asOfDate(LocalDate.of(2026, 1, 15))
            .manualAdjustments(Map.of())
            .status(PROCESSING)
            .build();
    var input =
        FundTransactionInput.builder()
            .fund(TUV100)
            .positions(List.of(new PositionSnapshot("IE00ETF", new BigDecimal("300000"))))
            .modelWeights(List.of(new ModelWeight("IE00ETF", new BigDecimal("1.00"))))
            .grossPortfolioValue(new BigDecimal("600000"))
            .cashBuffer(new BigDecimal("10000"))
            .liabilities(ZERO)
            .freeCash(new BigDecimal("90000"))
            .minTransactionThreshold(new BigDecimal("5000"))
            .positionLimits(Map.of())
            .fastSellIsins(Set.of())
            .instrumentTypes(Map.of("IE00ETF", InstrumentType.ETF))
            .orderVenues(Map.of("IE00ETF", OrderVenue.SEB))
            .build();
    var trades =
        List.of(
            new TradeCalculation(
                "IE00ETF", new BigDecimal("50000"), new BigDecimal("0.55"), LimitStatus.OK));
    var calculationResult =
        new FundCalculationResult(
            TUV100, BUY, input, trades, netInvestable(input), null, List.of());
    given(inputService.gatherInput(TUV100, command.getAsOfDate(), Map.of(), noResolvedPrices()))
        .willReturn(input);
    given(calculationEngine.calculate(input, BUY)).willReturn(calculationResult);
    given(batchRepository.save(any(TransactionBatch.class)))
        .willAnswer(
            invocation -> {
              TransactionBatch batch = invocation.getArgument(0);
              batch.setId(1L);
              return batch;
            });
    given(positionPriceResolver.resolve("IE00ETF", LocalDate.of(2026, 1, 15)))
        .willReturn(
            Optional.of(
                ResolvedPrice.builder()
                    .usedPrice(price)
                    .priceDate(priceDate)
                    .priceSource(priceSource)
                    .build()));
    return command;
  }

  @Test
  void processCommand_flagsOrderCommentWhenResolvedPriceIsStale() {
    var command =
        givenSingleEtfBuyCommandPricedAt(
            new BigDecimal("3"), LocalDate.of(2026, 1, 10), PriceSource.EODHD);

    var result = (ProcessCommandResult) service.processCommand(command);

    var order = orderByIsin(result, "IE00ETF");
    assertThat(order.getComment()).contains("2026-01-10", "5", "EODHD");
  }

  @Test
  void processCommand_doesNotFlagOrderCommentWhenResolvedPriceIsWithinStalenessThreshold() {
    var command =
        givenSingleEtfBuyCommandPricedAt(
            new BigDecimal("3"), LocalDate.of(2026, 1, 12), PriceSource.EODHD);

    var result = (ProcessCommandResult) service.processCommand(command);

    var order = orderByIsin(result, "IE00ETF");
    assertThat(order.getComment()).isNull();
  }

  @Test
  void processCommand_setsFundSellOrderQuantityFromLatestPriceAndLeavesFundBuyQuantityNull() {
    var command =
        TransactionCommand.builder()
            .id(6L)
            .fund(TUV100)
            .mode(SELL)
            .asOfDate(LocalDate.of(2026, 1, 15))
            .manualAdjustments(Map.of())
            .status(PROCESSING)
            .build();

    var input =
        FundTransactionInput.builder()
            .fund(TUV100)
            .positions(
                List.of(
                    new PositionSnapshot("LU00FUND", new BigDecimal("300000")),
                    new PositionSnapshot("LU00FUND2", new BigDecimal("100000"))))
            .sellableUnits(
                Map.of(
                    "LU00FUND", new SellableUnits(new BigDecimal("1000000"), ZERO),
                    "LU00FUND2", new SellableUnits(new BigDecimal("1000000"), ZERO)))
            .modelWeights(
                List.of(
                    new ModelWeight("LU00FUND", new BigDecimal("0.60")),
                    new ModelWeight("LU00FUND2", new BigDecimal("0.40"))))
            .grossPortfolioValue(new BigDecimal("600000"))
            .cashBuffer(new BigDecimal("10000"))
            .liabilities(ZERO)
            .freeCash(new BigDecimal("-50000"))
            .minTransactionThreshold(new BigDecimal("5000"))
            .positionLimits(Map.of())
            .fastSellIsins(Set.of())
            .instrumentTypes(
                Map.of(
                    "LU00FUND", InstrumentType.FUND,
                    "LU00FUND2", InstrumentType.FUND))
            .orderVenues(Map.of())
            .build();

    var trades =
        List.of(
            new TradeCalculation(
                "LU00FUND", new BigDecimal("-50000"), new BigDecimal("0.55"), LimitStatus.OK),
            new TradeCalculation(
                "LU00FUND2", new BigDecimal("40000"), new BigDecimal("0.42"), LimitStatus.OK));

    var calculationResult =
        new FundCalculationResult(
            TUV100, SELL, input, trades, netInvestable(input), null, List.of());

    given(inputService.gatherInput(TUV100, command.getAsOfDate(), Map.of(), noResolvedPrices()))
        .willReturn(input);
    given(calculationEngine.calculate(input, SELL)).willReturn(calculationResult);
    given(batchRepository.save(any(TransactionBatch.class)))
        .willAnswer(
            invocation -> {
              TransactionBatch batch = invocation.getArgument(0);
              batch.setId(1L);
              return batch;
            });
    given(positionPriceResolver.resolve("LU00FUND", LocalDate.of(2026, 1, 15)))
        .willReturn(Optional.of(ResolvedPrice.builder().usedPrice(new BigDecimal("12.5")).build()));

    var result = (ProcessCommandResult) service.processCommand(command);

    var fundSellOrder = orderByIsin(result, "LU00FUND");
    assertThat(fundSellOrder.getTransactionType()).isEqualTo(TransactionType.SELL);
    assertThat(fundSellOrder.getOrderQuantity()).isEqualTo(new BigDecimal("4000.000000"));

    var fundBuyOrder = orderByIsin(result, "LU00FUND2");
    assertThat(fundBuyOrder.getTransactionType()).isEqualTo(TransactionType.BUY);
    assertThat(fundBuyOrder.getOrderQuantity()).isNull();
  }

  @Test
  void processCommand_leavesFundSellOrderQuantityNullWhenNoPriceAvailable() {
    var command =
        TransactionCommand.builder()
            .id(7L)
            .fund(TUV100)
            .mode(SELL)
            .asOfDate(LocalDate.of(2026, 1, 15))
            .manualAdjustments(Map.of())
            .status(PROCESSING)
            .build();

    var input =
        FundTransactionInput.builder()
            .fund(TUV100)
            .positions(List.of(new PositionSnapshot("LU00FUND", new BigDecimal("300000"))))
            .modelWeights(List.of(new ModelWeight("LU00FUND", new BigDecimal("1.00"))))
            .grossPortfolioValue(new BigDecimal("600000"))
            .cashBuffer(new BigDecimal("10000"))
            .liabilities(ZERO)
            .freeCash(new BigDecimal("-50000"))
            .minTransactionThreshold(new BigDecimal("5000"))
            .positionLimits(Map.of())
            .fastSellIsins(Set.of())
            .instrumentTypes(Map.of("LU00FUND", InstrumentType.FUND))
            .orderVenues(Map.of())
            .build();

    var trades =
        List.of(
            new TradeCalculation(
                "LU00FUND", new BigDecimal("-50000"), new BigDecimal("0.55"), LimitStatus.OK));

    var calculationResult =
        new FundCalculationResult(
            TUV100, SELL, input, trades, netInvestable(input), null, List.of());

    given(inputService.gatherInput(TUV100, command.getAsOfDate(), Map.of(), noResolvedPrices()))
        .willReturn(input);
    given(calculationEngine.calculate(input, SELL)).willReturn(calculationResult);
    given(batchRepository.save(any(TransactionBatch.class)))
        .willAnswer(
            invocation -> {
              TransactionBatch batch = invocation.getArgument(0);
              batch.setId(1L);
              return batch;
            });
    given(positionPriceResolver.resolve("LU00FUND", LocalDate.of(2026, 1, 15)))
        .willReturn(Optional.empty());

    var result = (ProcessCommandResult) service.processCommand(command);

    var fundSellOrder = orderByIsin(result, "LU00FUND");
    assertThat(fundSellOrder.getOrderQuantity()).isNull();
  }

  private static TransactionOrder orderByIsin(ProcessCommandResult result, String isin) {
    return result.orders().stream()
        .filter(order -> order.getInstrumentIsin().equals(isin))
        .findFirst()
        .orElseThrow();
  }

  @Test
  void processCommand_aFullSaleOnALowerPriceSellsTheUnitsHeldAndTheAuditSaysHowItWasSized() {
    var command =
        TransactionCommand.builder()
            .id(4L)
            .fund(TUV100)
            .mode(SELL)
            .asOfDate(LocalDate.of(2026, 1, 15))
            .manualAdjustments(Map.of())
            .status(PROCESSING)
            .build();
    var input =
        FundTransactionInput.builder()
            .fund(TUV100)
            .positions(
                List.of(
                    new PositionSnapshot(
                        "IE00A",
                        new BigDecimal("100000"),
                        new BigDecimal("1000"),
                        new BigDecimal("100"))))
            .sellableUnits(Map.of("IE00A", new SellableUnits(new BigDecimal("1000"), ZERO)))
            .modelWeights(List.of(new ModelWeight("IE00A", new BigDecimal("1.00"))))
            .grossPortfolioValue(new BigDecimal("1000000"))
            .cashBuffer(new BigDecimal("50000"))
            .liabilities(ZERO)
            .freeCash(new BigDecimal("-100000"))
            .minTransactionThreshold(new BigDecimal("5000"))
            .positionLimits(Map.of())
            .fastSellIsins(Set.of())
            .instrumentTypes(Map.of("IE00A", InstrumentType.ETF))
            .orderVenues(Map.of("IE00A", OrderVenue.SEB))
            .build();
    given(clock.instant()).willReturn(Instant.parse("2026-01-15T10:00:00Z"));
    given(inputService.gatherInput(TUV100, command.getAsOfDate(), Map.of(), noResolvedPrices()))
        .willReturn(input);
    given(calculationEngine.calculate(input, SELL))
        .willReturn(
            new FundCalculationResult(
                TUV100,
                SELL,
                input,
                List.of(
                    new TradeCalculation("IE00A", new BigDecimal("-100000"), ZERO, LimitStatus.OK)),
                netInvestable(input),
                null,
                List.of()));
    given(positionPriceResolver.resolve("IE00A", command.getAsOfDate()))
        .willReturn(Optional.of(ResolvedPrice.builder().usedPrice(new BigDecimal("95")).build()));

    given(batchRepository.save(any(TransactionBatch.class)))
        .willAnswer(
            invocation -> {
              TransactionBatch batch = invocation.getArgument(0);
              batch.setId(1L);
              return batch;
            });

    var result = (ProcessCommandResult) service.processCommand(command);

    assertThat(result.orders())
        .singleElement()
        .satisfies(order -> assertThat(order.getOrderQuantity()).isEqualByComparingTo("1000"));
    verify(auditEventRepository)
        .save(
            argThat(
                event ->
                    "CALCULATION_COMPLETED".equals(event.getEventType())
                        && List.of(
                                Map.of(
                                    "isin", "IE00A",
                                    "reportUnits", "1000",
                                    "unitsInSentSales", "0",
                                    "quantitySold", "1000",
                                    "price", "95",
                                    "engineAmount", "100000",
                                    "orderAmount", "95000",
                                    "fullSale", true))
                            .equals(event.getPayload().get("sizedSales"))));
  }

  @Test
  void processCommand_aRunWhoseOnlySaleHasNoUnitsLeftToSellWritesNoOrderAndSaysWhy() {
    var command =
        TransactionCommand.builder()
            .id(5L)
            .fund(TUV100)
            .mode(SELL)
            .asOfDate(LocalDate.of(2026, 1, 15))
            .manualAdjustments(Map.of())
            .status(PROCESSING)
            .build();
    var input =
        FundTransactionInput.builder()
            .fund(TUV100)
            .positions(
                List.of(
                    new PositionSnapshot(
                        "IE00A",
                        new BigDecimal("100000"),
                        new BigDecimal("1000"),
                        new BigDecimal("100"))))
            .sellableUnits(
                Map.of("IE00A", new SellableUnits(new BigDecimal("1000"), new BigDecimal("1000"))))
            .modelWeights(List.of(new ModelWeight("IE00A", new BigDecimal("1.00"))))
            .grossPortfolioValue(new BigDecimal("1000000"))
            .cashBuffer(new BigDecimal("50000"))
            .liabilities(ZERO)
            .freeCash(new BigDecimal("-100000"))
            .minTransactionThreshold(new BigDecimal("5000"))
            .positionLimits(Map.of())
            .fastSellIsins(Set.of())
            .instrumentTypes(Map.of("IE00A", InstrumentType.ETF))
            .orderVenues(Map.of("IE00A", OrderVenue.SEB))
            .build();
    given(clock.instant()).willReturn(Instant.parse("2026-01-15T10:00:00Z"));
    given(inputService.gatherInput(TUV100, command.getAsOfDate(), Map.of(), noResolvedPrices()))
        .willReturn(input);
    given(calculationEngine.calculate(input, SELL))
        .willReturn(
            new FundCalculationResult(
                TUV100,
                SELL,
                input,
                List.of(
                    new TradeCalculation("IE00A", new BigDecimal("-100000"), ZERO, LimitStatus.OK)),
                netInvestable(input),
                null,
                List.of()));
    given(positionPriceResolver.resolve("IE00A", command.getAsOfDate()))
        .willReturn(Optional.of(ResolvedPrice.builder().usedPrice(new BigDecimal("95")).build()));
    given(batchRepository.save(any(TransactionBatch.class)))
        .willAnswer(
            invocation -> {
              TransactionBatch batch = invocation.getArgument(0);
              batch.setId(1L);
              return batch;
            });

    var result = (ProcessCommandResult) service.processCommand(command);

    assertThat(result.orders()).isEmpty();
    verify(auditEventRepository)
        .save(
            argThat(
                event ->
                    "CALCULATION_COMPLETED".equals(event.getEventType())
                        && droppedOutput(event.getPayload())
                        && "No trades: mode=SELL, reason=noUnitsTheFundMaySell, isins=[IE00A]"
                            .equals(
                                ((Map<?, ?>) event.getPayload().get("summary"))
                                    .get("noTradeReason"))));
  }

  private static boolean droppedOutput(Map<String, Object> payload) {
    return payload.get("output") instanceof List<?> output
        && output.size() == 1
        && output.get(0) instanceof Map<?, ?> trade
        && Boolean.TRUE.equals(trade.get("dropped"))
        && "noUnitsTheFundMaySell".equals(trade.get("droppedReason"));
  }

  @Test
  void processCommand_withNegativeTradeAmount_createsSellOrder() {
    var command =
        TransactionCommand.builder()
            .id(3L)
            .fund(TUV100)
            .mode(SELL)
            .asOfDate(LocalDate.of(2026, 1, 15))
            .manualAdjustments(Map.of())
            .status(PROCESSING)
            .build();

    var input =
        FundTransactionInput.builder()
            .fund(TUV100)
            .positions(List.of(new PositionSnapshot("IE00A", new BigDecimal("500000"))))
            .modelWeights(List.of(new ModelWeight("IE00A", new BigDecimal("1.00"))))
            .grossPortfolioValue(new BigDecimal("1000000"))
            .cashBuffer(new BigDecimal("50000"))
            .liabilities(ZERO)
            .freeCash(new BigDecimal("-100000"))
            .minTransactionThreshold(new BigDecimal("5000"))
            .positionLimits(Map.of())
            .fastSellIsins(Set.of())
            .instrumentTypes(Map.of("IE00A", InstrumentType.ETF))
            .orderVenues(Map.of("IE00A", OrderVenue.SEB))
            .build();

    var trades =
        List.of(
            new TradeCalculation(
                "IE00A", new BigDecimal("-100000"), new BigDecimal("0.40"), LimitStatus.OK));

    var calculationResult =
        new FundCalculationResult(
            TUV100, SELL, input, trades, netInvestable(input), null, List.of());

    when(inputService.gatherInput(TUV100, command.getAsOfDate(), Map.of(), noResolvedPrices()))
        .thenReturn(input);
    when(calculationEngine.calculate(input, SELL)).thenReturn(calculationResult);
    when(batchRepository.save(any(TransactionBatch.class)))
        .thenAnswer(
            invocation -> {
              TransactionBatch batch = invocation.getArgument(0);
              batch.setId(1L);
              return batch;
            });

    var result = (ProcessCommandResult) service.processCommand(command);

    assertThat(result.orders())
        .singleElement()
        .satisfies(
            order -> {
              assertThat(order.getTransactionType()).isEqualTo(TransactionType.SELL);
              assertThat(order.getOrderAmount()).isEqualByComparingTo(new BigDecimal("100000"));
            });
  }

  @Test
  void serializeTrades_recordsThePriceTheQuantityWasSizedOn() {
    var trades =
        List.of(
            new TradeCalculation(
                "IE00ETF", new BigDecimal("50000"), new BigDecimal("0.55"), LimitStatus.OK));
    var resolvedPrice =
        ResolvedPrice.builder()
            .usedPrice(new BigDecimal("3.25"))
            .priceDate(LocalDate.of(2026, 1, 10))
            .priceSource(PriceSource.EODHD)
            .build();

    var result =
        TransactionAuditPayloads.serializeTrades(
            trades,
            Map.of(),
            Map.of("IE00ETF", new TradePrepPrice.IndexPrice(resolvedPrice)),
            List.of());

    assertThat(result)
        .singleElement()
        .satisfies(trade -> assertThat(trade).containsEntry("price", "3.25"));
  }

  @Test
  void serializeModelDrift_recordsDriftVersusModelBeforeAndAfterForEveryPosition() {
    var input =
        FundTransactionInput.builder()
            .fund(TUV100)
            .positions(
                List.of(
                    new PositionSnapshot("IE00A", new BigDecimal("600000")),
                    new PositionSnapshot("IE00B", new BigDecimal("400000"))))
            .modelWeights(
                List.of(
                    new ModelWeight("IE00A", new BigDecimal("0.50")),
                    new ModelWeight("IE00B", new BigDecimal("0.50"))))
            .grossPortfolioValue(new BigDecimal("1000000"))
            .cashBuffer(ZERO)
            .liabilities(ZERO)
            .freeCash(ZERO)
            .minTransactionThreshold(new BigDecimal("5000"))
            .positionLimits(Map.of())
            .fastSellIsins(Set.of())
            .build();
    var trades =
        List.of(
            new TradeCalculation(
                "IE00A", new BigDecimal("-100000"), new BigDecimal("0.500000"), LimitStatus.OK),
            new TradeCalculation(
                "IE00B", new BigDecimal("100000"), new BigDecimal("0.500000"), LimitStatus.OK));
    var result =
        new FundCalculationResult(
            TUV100, REBALANCE, input, trades, new BigDecimal("1000000"), null, List.of());

    var drift = TransactionAuditPayloads.serializeModelDrift(input, result);

    assertThat(drift)
        .containsEntry("totalAbsoluteDriftBefore", "0.200000")
        .containsEntry("totalAbsoluteDriftAfter", "0.000000");
    assertThat((List<Map<String, Object>>) drift.get("positions"))
        .satisfiesExactly(
            first ->
                assertThat(first)
                    .containsEntry("isin", "IE00A")
                    .containsEntry("targetWeight", "0.500000")
                    .containsEntry("weightBefore", "0.600000")
                    .containsEntry("weightAfter", "0.500000")
                    .containsEntry("driftBefore", "0.100000")
                    .containsEntry("driftAfter", "0.000000"),
            second ->
                assertThat(second)
                    .containsEntry("isin", "IE00B")
                    .containsEntry("driftBefore", "-0.100000")
                    .containsEntry("driftAfter", "0.000000"));
  }

  @Test
  @SuppressWarnings("unchecked")
  void serializeModelDrift_listsAnExcludedHoldingWithItsWeightUnchanged() {
    var input =
        FundTransactionInput.builder()
            .fund(TUV100)
            .positions(List.of(new PositionSnapshot("IE00A", new BigDecimal("600000"))))
            .excludedPositions(List.of(new PositionSnapshot("IE00C", new BigDecimal("200000"))))
            .modelWeights(List.of(new ModelWeight("IE00A", new BigDecimal("1.00"))))
            .grossPortfolioValue(new BigDecimal("1000000"))
            .cashBuffer(ZERO)
            .liabilities(ZERO)
            .freeCash(new BigDecimal("200000"))
            .minTransactionThreshold(new BigDecimal("5000"))
            .build();
    var trades =
        List.of(
            new TradeCalculation(
                "IE00A", new BigDecimal("200000"), new BigDecimal("0.800000"), LimitStatus.OK));
    var result =
        new FundCalculationResult(
            TUV100, REBALANCE, input, trades, new BigDecimal("800000"), null, List.of());

    var drift = TransactionAuditPayloads.serializeModelDrift(input, result);

    assertThat(drift)
        .containsEntry("totalAbsoluteDriftBefore", "0.200000")
        .containsEntry("totalAbsoluteDriftAfter", "0.000000");
    assertThat((List<Map<String, Object>>) drift.get("positions"))
        .last()
        .isEqualTo(
            Map.of(
                "isin", "IE00C",
                "excluded", true,
                "weightBefore", "0.200000",
                "weightAfter", "0.200000"));
  }

  @Test
  @SuppressWarnings("unchecked")
  void serializeModelDrift_normalizesTargetWeightByModelWeightSumWhenNotFullyAllocated() {
    var input =
        FundTransactionInput.builder()
            .fund(TUV100)
            .positions(
                List.of(
                    new PositionSnapshot("IE00A", new BigDecimal("100000")),
                    new PositionSnapshot("IE00B", new BigDecimal("200000"))))
            .modelWeights(
                List.of(
                    new ModelWeight("IE00A", new BigDecimal("0.20")),
                    new ModelWeight("IE00B", new BigDecimal("0.30"))))
            .grossPortfolioValue(new BigDecimal("1000000"))
            .cashBuffer(ZERO)
            .liabilities(ZERO)
            .freeCash(ZERO)
            .minTransactionThreshold(new BigDecimal("5000"))
            .positionLimits(Map.of())
            .fastSellIsins(Set.of())
            .build();
    var result =
        new FundCalculationResult(
            TUV100, REBALANCE, input, List.of(), new BigDecimal("500000"), null, List.of());

    var drift = TransactionAuditPayloads.serializeModelDrift(input, result);

    assertThat((List<Map<String, Object>>) drift.get("positions"))
        .satisfiesExactly(
            first ->
                assertThat(first)
                    .containsEntry("isin", "IE00A")
                    .containsEntry("targetWeight", "0.200000"),
            second ->
                assertThat(second)
                    .containsEntry("isin", "IE00B")
                    .containsEntry("targetWeight", "0.300000"));
  }

  @Test
  void serializeCalculationWarnings_serializesTypeAndMessage() {
    var warnings =
        List.of(
            new CalculationWarning(
                CalculationWarningType.REBALANCE_NET_CASH_MISMATCH, "inputs do not reconcile"));

    var result = TransactionAuditPayloads.serializeCalculationWarnings(warnings);

    assertThat(result)
        .singleElement()
        .satisfies(
            warning ->
                assertThat(warning)
                    .containsEntry("type", "REBALANCE_NET_CASH_MISMATCH")
                    .containsEntry("message", "inputs do not reconcile"));
  }

  @Test
  void processCommand_recordsTheDraftsPreTradeChecksInTheCalculationSnapshot() {
    var command =
        TransactionCommand.builder()
            .id(41L)
            .fund(TUK75)
            .mode(BUY)
            .asOfDate(LocalDate.of(2026, 1, 15))
            .manualAdjustments(Map.of())
            .status(PROCESSING)
            .build();
    var input =
        FundTransactionInput.builder()
            .fund(TUK75)
            .positions(List.of())
            .modelWeights(List.of())
            .grossPortfolioValue(new BigDecimal("1000000"))
            .cashBuffer(ZERO)
            .liabilities(ZERO)
            .freeCash(ZERO)
            .minTransactionThreshold(new BigDecimal("5000"))
            .positionLimits(Map.of())
            .fastSellIsins(Set.of())
            .build();
    var calculationResult =
        new FundCalculationResult(
            TUK75, BUY, input, List.of(), netInvestable(input), null, List.of());
    given(inputService.gatherInput(TUK75, command.getAsOfDate(), Map.of(), noResolvedPrices()))
        .willReturn(input);
    given(calculationEngine.calculate(input, BUY)).willReturn(calculationResult);
    given(batchRepository.save(any(TransactionBatch.class)))
        .willAnswer(
            invocation -> {
              TransactionBatch batch = invocation.getArgument(0);
              batch.setId(7L);
              return batch;
            });
    var error =
        PreTradeFinding.error(
            PreTradeCheck.CASH_AFTER_TRADES,
            PreTradeFindingKind.CASH_AFTER_TRADES,
            null,
            "Below reserve_hard: cash after the trades EUR 10.00");
    given(preTradeChecks.onTheDraft(any()))
        .willReturn(new PreTradeCheckResult(List.of(error), null, null));

    service.processCommand(command);

    verify(auditEventRepository)
        .save(
            argThat(
                event ->
                    Map.of(
                            "errors",
                            1,
                            "warnings",
                            0,
                            "findings",
                            List.of(
                                Map.of(
                                    "check",
                                    "C3",
                                    "kind",
                                    "CASH_AFTER_TRADES",
                                    "severity",
                                    "ERROR",
                                    "text",
                                    "Below reserve_hard: cash after the trades EUR 10.00")))
                        .equals(event.getPayload().get("preTradeChecks"))));
  }

  @Test
  void processCommand_datesTheDraftFromBeforeItsInputsWereRead_andRecordsItsAsOfDate() {
    var command =
        TransactionCommand.builder()
            .id(42L)
            .fund(TUK75)
            .mode(BUY)
            .asOfDate(LocalDate.of(2026, 1, 15))
            .manualAdjustments(Map.of())
            .status(PROCESSING)
            .build();
    var input =
        FundTransactionInput.builder()
            .fund(TUK75)
            .positions(List.of())
            .modelWeights(List.of())
            .grossPortfolioValue(new BigDecimal("1000000"))
            .cashBuffer(ZERO)
            .liabilities(ZERO)
            .freeCash(ZERO)
            .minTransactionThreshold(new BigDecimal("5000"))
            .positionLimits(Map.of())
            .fastSellIsins(Set.of())
            .build();
    var startedAt = Instant.parse("2026-01-15T08:00:00Z");
    given(clock.instant()).willReturn(startedAt, Instant.parse("2026-01-15T08:00:05Z"));
    given(inputService.gatherInput(TUK75, command.getAsOfDate(), Map.of(), noResolvedPrices()))
        .willReturn(input);
    given(calculationEngine.calculate(input, BUY))
        .willReturn(
            new FundCalculationResult(
                TUK75, BUY, input, List.of(), netInvestable(input), null, List.of()));
    given(batchRepository.save(any(TransactionBatch.class)))
        .willAnswer(invocation -> invocation.getArgument(0));

    var result = (ProcessCommandResult) service.processCommand(command);

    assertThat(result.batch().getCreatedAt()).isEqualTo(startedAt);
    assertThat(result.batch().getMetadata()).containsEntry("asOfDate", "2026-01-15");
  }

  @Test
  void processCommand_withoutAChosenMode_calculatesTheSuggestedModeAndRecordsTheSuggestion() {
    var command = commandWithoutAMode(51L);
    command.setSuggestedMode(SuggestedMode.BUY);
    var input = inputWithFreeCash("80000");
    var suggestion =
        new ModeSuggestion(
            SuggestedMode.BUY, "Free cash EUR 80,000.00 is at least the minimum transaction");
    given(inputService.gatherInput(TUK75, command.getAsOfDate(), Map.of(), noResolvedPrices()))
        .willReturn(input);
    given(modeSuggester.choose(command, input)).willReturn(new ModeChoice(suggestion, BUY));
    given(calculationEngine.calculate(input, BUY))
        .willReturn(
            new FundCalculationResult(
                TUK75, BUY, input, List.of(), netInvestable(input), null, List.of()));
    given(batchRepository.save(any(TransactionBatch.class)))
        .willAnswer(invocation -> invocation.getArgument(0));

    var result = (ProcessCommandResult) service.processCommand(command);

    assertThat(command.getMode()).isEqualTo(BUY);
    assertThat(command.getStatus()).isEqualTo(CALCULATED);
    assertThat(result.batch().getMetadata()).containsEntry("mode", "BUY");
    verify(auditEventRepository)
        .save(
            argThat(
                event ->
                    "CALCULATION_COMPLETED".equals(event.getEventType())
                        && Map.of(
                                "mode",
                                "BUY",
                                "reason",
                                "Free cash EUR 80,000.00 is at least the minimum transaction")
                            .equals(event.getPayload().get("modeSuggestion"))
                        && "BUY"
                            .equals(
                                ((Map<?, ?>) event.getPayload().get("summary"))
                                    .get("suggestedMode"))
                        && !((Map<?, ?>) event.getPayload().get("summary"))
                            .containsKey("requestedMode")));
  }

  @Test
  void processCommand_withoutAChosenMode_leavesTheModeEmptyWhenTheCalculationFails() {
    var command = commandWithoutAMode(56L);
    var input = inputWithFreeCash("80000");
    given(inputService.gatherInput(TUK75, command.getAsOfDate(), Map.of(), noResolvedPrices()))
        .willReturn(input);
    given(modeSuggester.choose(command, input))
        .willReturn(
            new ModeChoice(
                new ModeSuggestion(SuggestedMode.BUY, "Free cash is above the minimum"), BUY));
    willThrow(new IllegalStateException("Engine failed"))
        .given(calculationEngine)
        .calculate(input, BUY);

    var outcome = service.processCommand(command);

    assertThat(outcome).isEqualTo(new CommandOutcome.Failed());
    assertThat(command.getStatus()).isEqualTo(FAILED);
    assertThat(command.getMode()).isNull();
  }

  @Test
  void processCommand_withoutAChosenMode_makesNoDraftWhenNoTradesAreSuggested() {
    var command = commandWithoutAMode(52L);
    var input = inputWithFreeCash("1000");
    var suggestion =
        new ModeSuggestion(
            SuggestedMode.NO_TRADES, "Free cash EUR 1,000.00 is below the minimum transaction");
    given(inputService.gatherInput(TUK75, command.getAsOfDate(), Map.of(), noResolvedPrices()))
        .willReturn(input);
    given(modeSuggester.choose(command, input)).willReturn(new ModeChoice(suggestion, null));

    var outcome = service.processCommand(command);

    assertThat(outcome).isEqualTo(new CommandOutcome.NoTrades(suggestion));
    assertThat(command.getMode()).isNull();
    assertThat(command.getStatus()).isEqualTo(CALCULATED);
    assertThat(command.getBatchId()).isNull();
    verifyNoInteractions(calculationEngine, batchRepository, orderRepository, preTradeChecks);
    verify(auditEventRepository)
        .save(
            argThat(
                event ->
                    "NO_TRADES_SUGGESTED".equals(event.getEventType())
                        && "52".equals(event.getDedupKey())
                        && event.getBatch() == null
                        && Map.of(
                                "fund",
                                "TUK75",
                                "suggestedMode",
                                "NO_TRADES",
                                "tradeCount",
                                0,
                                "noTradeReason",
                                "Free cash EUR 1,000.00 is below the minimum transaction")
                            .equals(event.getPayload().get("summary"))));
  }

  @Test
  void processCommand_withoutAChosenMode_keepsTheInputWarningsWhenNoTradesAreSuggested() {
    var command = commandWithoutAMode(54L);
    var input =
        FundTransactionInput.builder()
            .fund(TUK75)
            .positions(List.of())
            .modelWeights(List.of())
            .grossPortfolioValue(new BigDecimal("1000000"))
            .cashBuffer(ZERO)
            .liabilities(ZERO)
            .freeCash(new BigDecimal("1000"))
            .minTransactionThreshold(new BigDecimal("50000"))
            .positionLimits(Map.of())
            .fastSellIsins(Set.of())
            .inputWarnings(
                List.of(
                    new CalculationWarning(
                        CalculationWarningType.UNCERTAIN_FUND_FILL,
                        "Cash after the trades may be understated")))
            .build();
    var suggestion =
        new ModeSuggestion(
            SuggestedMode.NO_TRADES, "Free cash EUR 1,000.00 is below the minimum transaction");
    given(inputService.gatherInput(TUK75, command.getAsOfDate(), Map.of(), noResolvedPrices()))
        .willReturn(input);
    given(modeSuggester.choose(command, input)).willReturn(new ModeChoice(suggestion, null));

    service.processCommand(command);

    verify(auditEventRepository)
        .save(
            argThat(
                event ->
                    "NO_TRADES_SUGGESTED".equals(event.getEventType())
                        && List.of(
                                Map.of(
                                    "type",
                                    "UNCERTAIN_FUND_FILL",
                                    "message",
                                    "Cash after the trades may be understated"))
                            .equals(event.getPayload().get("calculationWarnings"))
                        && !event.getPayload().containsKey("cash")));
  }

  @Test
  void
      processCommand_withoutAChosenMode_keepsTheCashSectionAndItsWarningsWhenNoTradesAreSuggested() {
    var command = commandWithoutAMode(55L);
    var input =
        FundTransactionInput.builder()
            .fund(TUK75)
            .positions(List.of())
            .modelWeights(List.of())
            .grossPortfolioValue(new BigDecimal("1000000"))
            .cashBuffer(ZERO)
            .liabilities(ZERO)
            .freeCash(new BigDecimal("1000"))
            .minTransactionThreshold(new BigDecimal("50000"))
            .positionLimits(Map.of())
            .fastSellIsins(Set.of())
            .inputWarnings(
                List.of(
                    new CalculationWarning(
                        CalculationWarningType.UNCERTAIN_FUND_FILL,
                        "Cash after the trades may be understated")))
            .cashSection(
                new CashSection(
                    new CashSourceReport(
                        CashSource.OPERATOR_AMOUNT,
                        new GatewayCash.NoCurrentDayReportToday(),
                        null,
                        List.of(),
                        GatewayHold.NONE),
                    List.of(),
                    List.of(
                        new UnmatchedSettlement(
                            new TradeSettlementBooking(
                                TUK75,
                                null,
                                "SEB-REF-1",
                                "IE00SOLD0001",
                                LocalDate.of(2026, 1, 15),
                                new BigDecimal("60000.00"),
                                new BigDecimal("-1000")),
                            UnmatchedSettlement.Reason.SOLD_UNITS_MAY_STILL_BE_HELD)),
                    R16Reserve.NONE))
            .build();
    var suggestion =
        new ModeSuggestion(
            SuggestedMode.NO_TRADES, "Free cash EUR 1,000.00 is below the minimum transaction");
    given(inputService.gatherInput(TUK75, command.getAsOfDate(), Map.of(), noResolvedPrices()))
        .willReturn(input);
    given(modeSuggester.choose(command, input)).willReturn(new ModeChoice(suggestion, null));

    service.processCommand(command);

    verify(auditEventRepository)
        .save(
            argThat(
                event ->
                    "NO_TRADES_SUGGESTED".equals(event.getEventType())
                        && List.of(
                                Map.of(
                                    "type",
                                    "UNCERTAIN_FUND_FILL",
                                    "message",
                                    "Cash after the trades may be understated"),
                                Map.of(
                                    "type",
                                    "UNMATCHED_TRADE_SETTLEMENT",
                                    "message",
                                    "⚠️ SEB credited a fund sale whose units the position report"
                                        + " may still hold, its cash is left out of the balance:"
                                        + " fund=TUK75, isin=IE00SOLD0001, bookingDate=2026-01-15,"
                                        + " amount=60000.00"))
                            .equals(event.getPayload().get("calculationWarnings"))
                        && Map.of(
                                "source",
                                "OPERATOR_AMOUNT",
                                "gateway",
                                Map.of("status", "NO_CURRENT_DAY_REPORT_TODAY"),
                                "unmatchedTradeSettlements",
                                List.of(
                                    Map.of(
                                        "brokerReference",
                                        "SEB-REF-1",
                                        "isin",
                                        "IE00SOLD0001",
                                        "bookingDate",
                                        "2026-01-15",
                                        "cash",
                                        "60000.00",
                                        "treatment",
                                        "EXCLUDED_FROM_THE_BALANCE",
                                        "reason",
                                        "SOLD_UNITS_MAY_STILL_BE_HELD")))
                            .equals(event.getPayload().get("cash"))));
  }

  @Test
  void processCommand_withAChosenMode_calculatesTheChosenModeAndRecordsItAsRequested() {
    var command = commandWithoutAMode(53L);
    command.setMode(SELL);
    var input = inputWithFreeCash("80000");
    given(inputService.gatherInput(TUK75, command.getAsOfDate(), Map.of(), noResolvedPrices()))
        .willReturn(input);
    given(modeSuggester.choose(command, input))
        .willReturn(
            new ModeChoice(
                new ModeSuggestion(SuggestedMode.BUY, "Free cash is above the minimum"), SELL));
    given(calculationEngine.calculate(input, SELL))
        .willReturn(
            new FundCalculationResult(
                TUK75, SELL, input, List.of(), netInvestable(input), null, List.of()));
    given(batchRepository.save(any(TransactionBatch.class)))
        .willAnswer(invocation -> invocation.getArgument(0));

    service.processCommand(command);

    assertThat(command.getMode()).isEqualTo(SELL);
    verify(auditEventRepository)
        .save(
            argThat(
                event ->
                    "CALCULATION_COMPLETED".equals(event.getEventType())
                        && "SELL"
                            .equals(
                                ((Map<?, ?>) event.getPayload().get("summary"))
                                    .get("requestedMode"))));
  }

  @Test
  void processCommand_withoutAChosenMode_failsWhenTheSuggestionCannotBeMade() {
    var command = commandWithoutAMode(55L);
    var input = inputWithFreeCash("80000");
    given(inputService.gatherInput(TUK75, command.getAsOfDate(), Map.of(), noResolvedPrices()))
        .willReturn(input);
    willThrow(new IllegalStateException("Model portfolio unreadable"))
        .given(modeSuggester)
        .choose(command, input);

    var outcome = service.processCommand(command);

    assertThat(outcome).isEqualTo(new CommandOutcome.Failed());
    assertThat(command.getStatus()).isEqualTo(FAILED);
    verifyNoInteractions(calculationEngine);
  }

  private static TransactionCommand commandWithoutAMode(Long id) {
    return TransactionCommand.builder()
        .id(id)
        .fund(TUK75)
        .asOfDate(LocalDate.of(2026, 1, 15))
        .manualAdjustments(Map.of())
        .status(PROCESSING)
        .build();
  }

  private static FundTransactionInput inputWithFreeCash(String freeCash) {
    return FundTransactionInput.builder()
        .fund(TUK75)
        .positions(List.of())
        .modelWeights(List.of())
        .grossPortfolioValue(new BigDecimal("1000000"))
        .cashBuffer(ZERO)
        .liabilities(ZERO)
        .freeCash(new BigDecimal(freeCash))
        .minTransactionThreshold(new BigDecimal("50000"))
        .positionLimits(Map.of())
        .fastSellIsins(Set.of())
        .build();
  }

  @Test
  void recordFailedRun_savesTheCommandFailedWithItsReasonAndTheTime_andAFailureEvent() {
    Instant failedAt = Instant.parse("2026-11-18T08:00:00Z");
    given(clock.instant()).willReturn(failedAt);
    var command = processingCommand();

    service.recordFailedRun(command, new IllegalStateException("Commit failed"));

    then(commandRepository)
        .should()
        .save(
            TransactionCommand.builder()
                .id(1L)
                .fund(TUK75)
                .asOfDate(LocalDate.of(2026, 11, 18))
                .status(FAILED)
                .errorMessage("Commit failed")
                .processedAt(failedAt)
                .build());
    then(auditEventRepository)
        .should()
        .save(
            argThat(
                event ->
                    event.getEventType().equals("CALCULATION_FAILED")
                        && event.getDedupKey().equals("1")
                        && failedAt.equals(event.getCreatedAt())));
  }

  @Test
  void recordFailedRun_keepsTheReasonTheRunRecordedBeforeItsCommitFailed() {
    given(clock.instant()).willReturn(Instant.parse("2026-11-18T08:00:00Z"));
    var command = processingCommand();
    command.setErrorMessage("could not execute statement");

    service.recordFailedRun(command, new UnexpectedRollbackException("rolled back"));

    assertThat(command.getErrorMessage()).isEqualTo("could not execute statement");
  }

  @Test
  void
      recordFailedRun_thatCannotBeSaved_leavesTheRunsOwnFailureToThrow_withTheSaveFailureAttached() {
    given(clock.instant()).willReturn(Instant.parse("2026-11-18T08:00:00Z"));
    var saveFailed = new IllegalStateException("Database unavailable");
    given(commandRepository.save(any())).willThrow(saveFailed);
    var commitFailed = new IllegalStateException("Commit failed");

    service.recordFailedRun(processingCommand(), commitFailed);

    assertThat(commitFailed.getSuppressed()).containsExactly(saveFailed);
  }

  private static TransactionCommand processingCommand() {
    return TransactionCommand.builder()
        .id(1L)
        .fund(TUK75)
        .asOfDate(LocalDate.of(2026, 11, 18))
        .status(PROCESSING)
        .build();
  }
}
