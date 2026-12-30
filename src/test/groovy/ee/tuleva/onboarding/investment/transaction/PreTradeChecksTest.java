package ee.tuleva.onboarding.investment.transaction;

import static ee.tuleva.onboarding.investment.config.InvestmentParameter.MODEL_REBALANCE_TOLERANCE;
import static ee.tuleva.onboarding.investment.config.InvestmentParameter.TRADE_PREP_RESERVE_SOFT_BAND;
import static ee.tuleva.onboarding.investment.epis.SettlementTimingWarning.Type.PEVA_DEADLINE_MISS;
import static ee.tuleva.onboarding.investment.epis.SettlementTimingWarning.Type.REBALANCE_GAP;
import static ee.tuleva.onboarding.investment.transaction.CashAfterTrades.Level.AT_RESERVE_SOFT;
import static ee.tuleva.onboarding.investment.transaction.InstrumentType.FUND;
import static ee.tuleva.onboarding.investment.transaction.LimitStatus.OK;
import static ee.tuleva.onboarding.investment.transaction.OrderVenue.SEB;
import static ee.tuleva.onboarding.investment.transaction.PreTradeCheck.CASH_AFTER_TRADES;
import static ee.tuleva.onboarding.investment.transaction.PreTradeCheck.DISTANCE_FROM_MODEL;
import static ee.tuleva.onboarding.investment.transaction.PreTradeCheck.DUPLICATES;
import static ee.tuleva.onboarding.investment.transaction.PreTradeCheck.SETTLEMENT_TIMING;
import static ee.tuleva.onboarding.investment.transaction.PreTradeFindingKind.ANOTHER_OPEN_BATCH;
import static ee.tuleva.onboarding.investment.transaction.PreTradeFindingKind.CHECK_NOT_RUN;
import static ee.tuleva.onboarding.investment.transaction.PreTradeFindingKind.MODEL_DISTANCE;
import static ee.tuleva.onboarding.investment.transaction.PreTradeFixtures.FUND_A;
import static ee.tuleva.onboarding.investment.transaction.PreTradeFixtures.FUND_B;
import static ee.tuleva.onboarding.investment.transaction.PreTradeFixtures.etf;
import static ee.tuleva.onboarding.investment.transaction.PreTradeFixtures.holding;
import static ee.tuleva.onboarding.investment.transaction.PreTradeFixtures.model;
import static ee.tuleva.onboarding.investment.transaction.TransactionMode.REBALANCE;
import static ee.tuleva.onboarding.investment.transaction.TransactionType.BUY;
import static ee.tuleva.onboarding.investment.transaction.TransactionType.SELL;
import static ee.tuleva.onboarding.tulevafund.TulevaFund.TUK75;
import static java.math.BigDecimal.ZERO;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.BDDMockito.given;

import ee.tuleva.onboarding.investment.check.limit.RecordedOwnershipBasis;
import ee.tuleva.onboarding.investment.check.rebalance.RebalanceWindow;
import ee.tuleva.onboarding.investment.check.rebalance.RebalanceWindows;
import ee.tuleva.onboarding.investment.config.InvestmentParameterRepository;
import ee.tuleva.onboarding.investment.epis.SettlementTimingWarning;
import ee.tuleva.onboarding.investment.epis.SettlementTimingWarningService;
import ee.tuleva.onboarding.investment.portfolio.FundLimit;
import ee.tuleva.onboarding.investment.portfolio.FundLimitRepository;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class PreTradeChecksTest {

  private static final LocalDate AS_OF = LocalDate.of(2026, 12, 8);

  @Mock private FundLimitRepository fundLimitRepository;
  @Mock private InvestmentParameterRepository parameterRepository;
  @Mock private SettlementTimingWarningService settlementTimingWarningService;
  @Mock private RecordedOwnershipBasis recordedOwnershipBasis;
  @Mock private RebalanceWindows rebalanceWindows;
  @Mock private OrderDuplicates orderDuplicates;
  @Mock private TransactionOrderRepository orderRepository;

  private PreTradeChecks checks;

  @BeforeEach
  void setUp() {
    checks =
        new PreTradeChecks(
            new DraftDistanceFromModel(parameterRepository, rebalanceWindows),
            new DraftCashAfterTrades(fundLimitRepository, parameterRepository),
            new DraftSettlementTiming(settlementTimingWarningService, orderRepository),
            recordedOwnershipBasis,
            orderDuplicates);
  }

  private final TransactionBatch batch = TransactionBatch.builder().id(5L).fund(TUK75).build();

  @Test
  void aDraftThatMovesTowardsTheModelWithEnoughCash_passesEveryCheck_andRecordsDistanceAndCash() {
    var orders = List.of(etf(BUY, FUND_B, "50000").orderQuantity(new BigDecimal("1000")).build());
    givenAFundLimitWithReserveSoft("50000");
    given(parameterRepository.findLatestValueIfPresent(MODEL_REBALANCE_TOLERANCE, AS_OF))
        .willReturn(Optional.empty());
    given(parameterRepository.findLatestValueIfPresent(TRADE_PREP_RESERVE_SOFT_BAND, AS_OF))
        .willReturn(Optional.of(new BigDecimal("0.05")));

    var result = checks.onTheDraft(draft(orders));

    assertThat(result.findings())
        .extracting(PreTradeFinding::check, PreTradeFinding::severity)
        .containsExactly(
            tuple(DISTANCE_FROM_MODEL, PreTradeSeverity.PASS),
            tuple(CASH_AFTER_TRADES, PreTradeSeverity.PASS));
    assertThat(result.distanceFromModel())
        .isEqualTo(
            new ModelDistance(new BigDecimal("0.0800000000"), new BigDecimal("0.0300000000")));
    assertThat(result.cashAfterTrades())
        .isEqualTo(new CashAfterTrades(new BigDecimal("50000"), AT_RESERVE_SOFT));
  }

  @Test
  void aCheckThatCannotRun_isAnErrorOfItsOwn_andTheOtherChecksStillRun() {
    var orders = List.of(etf(BUY, FUND_B, "50000").orderQuantity(new BigDecimal("1000")).build());
    given(fundLimitRepository.findLatestByFundAsOf(TUK75, AS_OF)).willReturn(Optional.empty());

    var result = checks.onTheDraft(draft(orders));

    assertThat(result.findings())
        .containsExactly(
            PreTradeFinding.passed(
                DISTANCE_FROM_MODEL, MODEL_DISTANCE, "Distance from model 8.00 → 3.00 pp"),
            PreTradeFinding.error(
                CASH_AFTER_TRADES,
                CHECK_NOT_RUN,
                null,
                "C3 could not run, the draft cannot be confirmed: java.lang.IllegalStateException:"
                    + " No fund limit: fund=TUK75, asOfDate=2026-12-08"));
    assertThat(result.cashAfterTrades()).isNull();
    assertThat(result.errors()).hasSize(1);
  }

  @Test
  void indexFundSalesSettlingAfterThePevaRavaExecution_areAnError_andAfterTheEtfBuys_aWarning() {
    var orders =
        List.of(
            etf(SELL, FUND_A, "50000")
                .instrumentType(FUND)
                .orderQuantity(new BigDecimal("5000"))
                .build(),
            etf(BUY, FUND_B, "110000").orderQuantity(new BigDecimal("2200")).build());
    givenAFundLimitWithReserveSoft("50000");
    given(
            settlementTimingWarningService.salesSettlingAfter(
                LocalDate.of(2026, 12, 11), List.of(FUND_A), List.of()))
        .willReturn(Set.of(FUND_A));
    given(
            settlementTimingWarningService.warningsForOrders(
                TUK75, List.of(FUND_A), List.of(), List.of(FUND_B)))
        .willReturn(
            List.of(
                warning(PEVA_DEADLINE_MISS, LocalDate.of(2026, 12, 14), LocalDate.of(2026, 12, 11)),
                warning(REBALANCE_GAP, LocalDate.of(2026, 12, 14), LocalDate.of(2026, 12, 10))));

    var result = checks.onTheDraft(draft(orders));

    assertThat(result.findings())
        .filteredOn(finding -> finding.check() == SETTLEMENT_TIMING)
        .containsExactly(
            PreTradeFinding.error(
                SETTLEMENT_TIMING,
                PreTradeFindingKind.PEVA_DEADLINE_MISS,
                null,
                "Sales settle on 2026-12-14, after the PEVA/RAVA execution on 2026-12-11: without"
                    + " their proceeds the cash after the trades is EUR -10000.00"),
            PreTradeFinding.warning(
                SETTLEMENT_TIMING,
                PreTradeFindingKind.REBALANCE_GAP,
                null,
                "Index-fund sales settle on 2026-12-14, after the ETF purchases on 2026-12-10"));
  }

  @Test
  void anOpenModelChange_namesItsDeadline_andTheToleranceComesFromTheParameters() {
    var orders = List.of(etf(SELL, FUND_B, "10000").orderQuantity(new BigDecimal("200")).build());
    givenAFundLimitWithReserveSoft("50000");
    given(parameterRepository.findLatestValueIfPresent(MODEL_REBALANCE_TOLERANCE, AS_OF))
        .willReturn(Optional.of(new BigDecimal("0.05")));
    given(rebalanceWindows.current(TUK75, AS_OF))
        .willReturn(
            Optional.of(
                new RebalanceWindow(
                    TUK75,
                    LocalDate.of(2026, 10, 1),
                    AS_OF,
                    new BigDecimal("0.05"),
                    null,
                    List.of(),
                    null,
                    List.of(),
                    LocalDate.of(2027, 1, 4),
                    LocalDate.of(2026, 12, 20))));

    var result = checks.onTheDraft(draft(orders));

    assertThat(result.findings().getFirst())
        .isEqualTo(
            PreTradeFinding.warning(
                DISTANCE_FROM_MODEL,
                MODEL_DISTANCE,
                null,
                "Distance from model grows 8.00 → 9.00 pp: outside the 5.00 pp tolerance after"
                    + " the trades: IE00000000B2 29.00% (model 40.00%). 27 days to the rebalancing"
                    + " deadline 2027-01-04 for the model of 2026-10-01"));
  }

  @Test
  void theDuplicatesOfTheDraftsBatch_areReported() {
    var orders = List.of(etf(BUY, FUND_B, "50000").orderQuantity(new BigDecimal("1000")).build());
    givenAFundLimitWithReserveSoft("50000");
    var duplicate = PreTradeFinding.error(DUPLICATES, ANOTHER_OPEN_BATCH, null, "batch 4 is open");
    given(orderDuplicates.of(batch, orders)).willReturn(List.of(duplicate));

    assertThat(checks.onTheDraft(draft(orders)).findings()).endsWith(duplicate);
  }

  private void givenAFundLimitWithReserveSoft(String reserveSoft) {
    given(fundLimitRepository.findLatestByFundAsOf(TUK75, AS_OF))
        .willReturn(
            Optional.of(
                FundLimit.builder()
                    .reserveSoft(new BigDecimal(reserveSoft))
                    .reserveHard(new BigDecimal("10000"))
                    .build()));
  }

  private PreTradeDraft draft(List<TransactionOrder> orders) {
    var input =
        holding(Map.of(FUND_A, "600000", FUND_B, "300000"), "100000")
            .modelWeights(model(FUND_A, "0.60", FUND_B, "0.40"))
            .cashBuffer(new BigDecimal("50000"))
            .orderVenues(Map.of(FUND_A, SEB, FUND_B, SEB))
            .build();
    var command =
        TransactionCommand.builder()
            .fund(TUK75)
            .mode(REBALANCE)
            .asOfDate(AS_OF)
            .excludeIsins(Set.of())
            .build();
    var result =
        new FundCalculationResult(
            TUK75,
            REBALANCE,
            input,
            List.of(new TradeCalculation(FUND_B, ZERO, ZERO, OK)),
            ZERO,
            null,
            List.of());
    return new PreTradeDraft(
        command,
        input,
        input,
        new CalculationInputs(null, null, null, null, null),
        result,
        new CalculatedOrders(orders, Map.of(), List.of()),
        batch);
  }

  private static SettlementTimingWarning warning(
      SettlementTimingWarning.Type type, LocalDate sale, LocalDate deadline) {
    return new SettlementTimingWarning(type, TUK75, sale, deadline, "logged");
  }
}
