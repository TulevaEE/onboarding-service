package ee.tuleva.onboarding.investment.transaction;

import static ee.tuleva.onboarding.instrument.InstrumentReferenceFixture.instrument;
import static ee.tuleva.onboarding.investment.position.AccountType.CASH;
import static ee.tuleva.onboarding.investment.position.AccountType.LIABILITY;
import static ee.tuleva.onboarding.investment.position.AccountType.RECEIVABLES;
import static ee.tuleva.onboarding.investment.position.AccountType.SECURITY;
import static ee.tuleva.onboarding.investment.transaction.TradePrepPricingFixture.noResolvedPrices;
import static ee.tuleva.onboarding.tulevafund.TulevaFund.TKF100;
import static ee.tuleva.onboarding.tulevafund.TulevaFund.TUK75;
import static ee.tuleva.onboarding.tulevafund.TulevaFund.TUV100;
import static java.math.BigDecimal.ZERO;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.then;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

import ee.tuleva.onboarding.comparisons.fundvalue.FundValue;
import ee.tuleva.onboarding.comparisons.fundvalue.FundValueQueries;
import ee.tuleva.onboarding.instrument.InstrumentReferenceRepository;
import ee.tuleva.onboarding.investment.config.InstrumentTradingExceptions;
import ee.tuleva.onboarding.investment.epis.FundCycleTimeline;
import ee.tuleva.onboarding.investment.epis.PevaRavaCycle;
import ee.tuleva.onboarding.investment.epis.PevaRavaFlowService;
import ee.tuleva.onboarding.investment.epis.PevaRavaFlows;
import ee.tuleva.onboarding.investment.epis.PevaRavaPeriod;
import ee.tuleva.onboarding.investment.epis.PevaRavaPeriodService;
import ee.tuleva.onboarding.investment.epis.PevaRavaPhase;
import ee.tuleva.onboarding.investment.epis.R45ReportService;
import ee.tuleva.onboarding.investment.epis.R45Result;
import ee.tuleva.onboarding.investment.fees.FeeAccrualRepository;
import ee.tuleva.onboarding.investment.fees.FeeChargedToFundPolicy;
import ee.tuleva.onboarding.investment.fees.FeePolicyUnresolvedException;
import ee.tuleva.onboarding.investment.fees.FeeType;
import ee.tuleva.onboarding.investment.portfolio.*;
import ee.tuleva.onboarding.investment.position.AccountType;
import ee.tuleva.onboarding.investment.position.FundPosition;
import ee.tuleva.onboarding.investment.position.FundPositionRepository;
import ee.tuleva.onboarding.ledger.NavLedgerRepository;
import ee.tuleva.onboarding.ledger.RegistrarCashFlowRepository;
import ee.tuleva.onboarding.ledger.RegistrarContribution;
import ee.tuleva.onboarding.ledger.TradeSettlementBooking;
import ee.tuleva.onboarding.tulevafund.TulevaFund;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class TransactionInputServiceTest {

  private static final LocalDate AS_OF_DATE = LocalDate.of(2026, 1, 15);
  private static final LocalDate DAY_AFTER_THE_REPORT = AS_OF_DATE.plusDays(1);

  @Mock private FundPositionRepository fundPositionRepository;
  @Mock private FeeAccrualRepository feeAccrualRepository;
  @Mock private FeeChargedToFundPolicy feeChargedToFundPolicy;
  @Mock private ModelPortfolioAllocationRepository modelPortfolioAllocationRepository;
  @Mock private FundLimitRepository fundLimitRepository;
  @Mock private PositionLimitRepository positionLimitRepository;
  @Mock private NavLedgerRepository navLedgerRepository;
  @Mock private FundValueQueries fundValueQueries;
  @Mock private PevaRavaPeriodService pevaRavaPeriodService;
  @Mock private PevaRavaFlowService pevaRavaFlowService;
  @Mock private R45ReportService r45ReportService;
  @Mock private R16OutflowReader r16OutflowReader;
  @Mock private SameDayCashReader sameDayCashReader;
  @Mock private TradeSettlementsInTheBalanceReader tradeSettlementsReader;
  @Mock private GatewayNetting gatewayNetting;
  @Mock private PendingOrderImpactService pendingOrderImpactService;
  @Mock private FundFillBookingReader fundFillBookingReader;
  @Mock private RegistrarCashFlowRepository registrarCashFlowRepository;
  @Mock private InstrumentReferenceRepository instruments;
  @Mock private InstrumentTradingExceptions tradingExceptions;

  private TransactionInputService service;

  @BeforeEach
  void setUp() {
    lenient()
        .when(instruments.findByIsin(anyString()))
        .thenAnswer(
            invocation ->
                Optional.of(instrument(invocation.getArgument(0)).instrumentType("ETF").build()));
    lenient().when(navLedgerRepository.getSystemAccountBalance(anyString())).thenReturn(ZERO);
    lenient()
        .when(pendingOrderImpactService.calculate(any(), any(), any(), any(), any(), any()))
        .thenReturn(PendingOrderImpact.none());
    lenient().when(r16OutflowReader.read(any(), any(), any(), any())).thenReturn(R16Reserve.NONE);
    lenient()
        .when(fundFillBookingReader.read(any(), any(), any()))
        .thenReturn(FundFillBookings.none());
    lenient()
        .when(sameDayCashReader.read(any(), any(), any(), any(), any()))
        .thenAnswer(
            invocation ->
                new CashSourceReport(
                    invocation.getArgument(2) == null
                        ? CashSource.POSITION_REPORT
                        : CashSource.OPERATOR_AMOUNT,
                    new GatewayCash.NotTodaysRun(),
                    invocation.getArgument(3),
                    List.of(),
                    GatewayHold.NONE));
    lenient()
        .when(feeChargedToFundPolicy.resolverFor(any(), any()))
        .thenAnswer(
            invocation -> alwaysCharged(invocation.getArgument(0), invocation.getArgument(1)));
    service =
        new TransactionInputService(
            fundPositionRepository,
            feeAccrualRepository,
            feeChargedToFundPolicy,
            navLedgerRepository,
            new UnitRegisterCashFlows(navLedgerRepository, fundValueQueries),
            new PevaRavaForecastReader(pevaRavaPeriodService, pevaRavaFlowService),
            r45ReportService,
            r16OutflowReader,
            pendingOrderImpactService,
            fundFillBookingReader,
            new PositionAssembler(fundPositionRepository),
            new UnsettledTradeReader(fundPositionRepository),
            new UnitReceivableReader(
                fundPositionRepository,
                registrarCashFlowRepository,
                Clock.fixed(
                    DAY_AFTER_THE_REPORT.atStartOfDay(ZoneId.of("Europe/Tallinn")).toInstant(),
                    ZoneId.of("Europe/Tallinn"))),
            new TransactionParameterLoader(
                modelPortfolioAllocationRepository,
                fundLimitRepository,
                positionLimitRepository,
                new InstrumentTradingSettings(instruments, tradingExceptions)),
            sameDayCashReader,
            tradeSettlementsReader,
            gatewayNetting);
  }

  @Test
  void gatherInput_assemblesAllInputs() {
    var positionDate = AS_OF_DATE;
    when(fundPositionRepository.findLatestNavDateByFundAndAsOfDate(TUV100, AS_OF_DATE))
        .thenReturn(Optional.of(positionDate));

    var position =
        FundPosition.builder()
            .accountId("IE00A")
            .fund(TUV100)
            .navDate(positionDate)
            .marketValue(new BigDecimal("500000"))
            .build();
    when(fundPositionRepository.findByNavDateAndFundAndAccountType(positionDate, TUV100, SECURITY))
        .thenReturn(List.of(position));

    var cashPosition =
        FundPosition.builder()
            .fund(TUV100)
            .accountType(CASH)
            .marketValue(new BigDecimal("100000"))
            .build();
    when(fundPositionRepository.findByNavDateAndFundAndAccountType(positionDate, TUV100, CASH))
        .thenReturn(List.of(cashPosition));

    when(feeAccrualRepository.getAccruedFeesByDateForMonth(
            eq(TUV100), any(), eq(List.of(FeeType.MANAGEMENT)), any()))
        .thenReturn(Map.of(AS_OF_DATE, new BigDecimal("5000")));
    when(feeAccrualRepository.getAccruedFeesByDateForMonth(
            eq(TUV100), any(), eq(List.of(FeeType.DEPOT)), any()))
        .thenReturn(Map.of());

    var modelAllocation =
        ModelPortfolioAllocation.builder()
            .fund(TUV100)
            .isin("IE00A")
            .weight(new BigDecimal("1.00"))
            .build();
    when(modelPortfolioAllocationRepository.findLatestByFundAsOf(TUV100, AS_OF_DATE))
        .thenReturn(List.of(modelAllocation));

    var fundLimit =
        FundLimit.builder()
            .fund(TUV100)
            .reserveSoft(new BigDecimal("20000"))
            .minTransaction(new BigDecimal("5000"))
            .build();
    when(fundLimitRepository.findLatestByFundAsOf(TUV100, AS_OF_DATE))
        .thenReturn(Optional.of(fundLimit));

    var positionLimit =
        PositionLimit.builder()
            .fund(TUV100)
            .isin("IE00A")
            .softLimitPercent(new BigDecimal("50"))
            .hardLimitPercent(new BigDecimal("60"))
            .build();
    when(positionLimitRepository.findLatestByFundAsOf(TUV100, AS_OF_DATE))
        .thenReturn(List.of(positionLimit));

    var result = service.gatherInput(TUV100, AS_OF_DATE, Map.of(), noResolvedPrices());

    assertThat(result.fund()).isEqualTo(TUV100);
    assertThat(result.positions()).hasSize(1);
    assertThat(result.positions().getFirst().isin()).isEqualTo("IE00A");
    assertThat(result.positions().getFirst().marketValue())
        .isEqualByComparingTo(new BigDecimal("500000"));
    assertThat(result.modelWeights()).hasSize(1);
    assertThat(result.grossPortfolioValue()).isEqualByComparingTo(new BigDecimal("600000"));
    assertThat(result.cashBuffer()).isEqualByComparingTo(new BigDecimal("20000"));
    assertThat(result.minTransactionThreshold()).isEqualByComparingTo(new BigDecimal("5000"));
    assertThat(result.positionLimits().get("IE00A").softLimit()).isEqualByComparingTo("0.50");
    assertThat(result.positionLimits().get("IE00A").hardLimit()).isEqualByComparingTo("0.60");
    assertThat(result.liabilities()).isEqualByComparingTo(new BigDecimal("5000"));
  }

  @Test
  void gatherInput_leavesOutADepotFeeThatIsExcludedFromNav() {
    var positionDate = AS_OF_DATE;
    given(feeChargedToFundPolicy.resolverFor(TUV100, FeeType.DEPOT))
        .willReturn(neverCharged(TUV100, FeeType.DEPOT));
    given(fundPositionRepository.findLatestNavDateByFundAndAsOfDate(TUV100, AS_OF_DATE))
        .willReturn(Optional.of(positionDate));
    given(fundPositionRepository.findByNavDateAndFundAndAccountType(positionDate, TUV100, SECURITY))
        .willReturn(List.of());
    given(fundPositionRepository.findByNavDateAndFundAndAccountType(positionDate, TUV100, CASH))
        .willReturn(List.of());
    given(
            feeAccrualRepository.getAccruedFeesByDateForMonth(
                eq(TUV100), any(), eq(List.of(FeeType.MANAGEMENT)), any()))
        .willReturn(Map.of(AS_OF_DATE.minusDays(1), new BigDecimal("3000")));
    // The accrual exists and is read; it is the policy that keeps it out, not a skipped query.
    given(
            feeAccrualRepository.getAccruedFeesByDateForMonth(
                eq(TUV100), any(), eq(List.of(FeeType.DEPOT)), any()))
        .willReturn(Map.of(AS_OF_DATE, new BigDecimal("450")));
    given(modelPortfolioAllocationRepository.findLatestByFundAsOf(TUV100, AS_OF_DATE))
        .willReturn(List.of());
    given(fundLimitRepository.findLatestByFundAsOf(TUV100, AS_OF_DATE))
        .willReturn(Optional.of(zeroFundLimit(TUV100)));
    given(positionLimitRepository.findLatestByFundAsOf(TUV100, AS_OF_DATE)).willReturn(List.of());
    given(r45ReportService.getFlowsOn(AS_OF_DATE)).willReturn(Map.of());

    var result = service.gatherInput(TUV100, AS_OF_DATE, Map.of(), noResolvedPrices());

    assertThat(result.liabilityBreakdown().depotFee()).isEqualByComparingTo(ZERO);
    assertThat(result.liabilityBreakdown().managementFee()).isEqualByComparingTo("3000");
  }

  @Test
  void gatherInput_populatesLiabilityBreakdownComponentsThatSumToAggregates() {
    var positionDate = AS_OF_DATE;
    given(fundPositionRepository.findLatestNavDateByFundAndAsOfDate(TUV100, AS_OF_DATE))
        .willReturn(Optional.of(positionDate));
    given(fundPositionRepository.findByNavDateAndFundAndAccountType(positionDate, TUV100, SECURITY))
        .willReturn(List.of());
    given(fundPositionRepository.findByNavDateAndFundAndAccountType(positionDate, TUV100, CASH))
        .willReturn(List.of());
    given(
            feeAccrualRepository.getAccruedFeesByDateForMonth(
                eq(TUV100), any(), eq(List.of(FeeType.MANAGEMENT)), any()))
        .willReturn(Map.of(AS_OF_DATE.minusDays(1), new BigDecimal("3000")));
    given(
            feeAccrualRepository.getAccruedFeesByDateForMonth(
                eq(TUV100), any(), eq(List.of(FeeType.DEPOT)), any()))
        .willReturn(Map.of(AS_OF_DATE, new BigDecimal("2000")));
    given(modelPortfolioAllocationRepository.findLatestByFundAsOf(TUV100, AS_OF_DATE))
        .willReturn(List.of());
    given(fundLimitRepository.findLatestByFundAsOf(TUV100, AS_OF_DATE))
        .willReturn(Optional.of(zeroFundLimit(TUV100)));
    given(positionLimitRepository.findLatestByFundAsOf(TUV100, AS_OF_DATE)).willReturn(List.of());
    given(r45ReportService.getFlowsOn(AS_OF_DATE))
        .willReturn(
            Map.of(
                TUV100,
                new R45Result(
                    new BigDecimal("1000"), new BigDecimal("5000"), new BigDecimal("-4000"))));
    given(
            fundPositionRepository.findByNavDateAndFundAndAccountType(
                positionDate, TUV100, LIABILITY))
        .willReturn(
            List.of(custodianRow(LIABILITY, "Total payables of unsettled transactions", "-1100")));
    given(
            fundPositionRepository.findByNavDateAndFundAndAccountType(
                positionDate, TUV100, RECEIVABLES))
        .willReturn(
            List.of(
                custodianRow(RECEIVABLES, "Total receivables of unsettled transactions", "350"),
                fundIsinRow("Receivables of outstanding units", "450")));

    var result =
        service.gatherInput(
            TUV100,
            AS_OF_DATE,
            Map.of("additionalLiabilities", "700", "additionalReceivables", "250"),
            noResolvedPrices());

    var breakdown = result.liabilityBreakdown();
    assertThat(breakdown.managementFee()).isEqualByComparingTo(new BigDecimal("3000"));
    assertThat(breakdown.depotFee()).isEqualByComparingTo(new BigDecimal("2000"));
    assertThat(breakdown.r45Net()).isEqualByComparingTo(new BigDecimal("-4000"));

    BigDecimal liabilityComponents =
        breakdown
            .managementFee()
            .add(breakdown.depotFee())
            .add(breakdown.pevaRava())
            .add(breakdown.r16())
            .add(ZERO.max(breakdown.r45Net().negate()))
            .add(breakdown.pendingBuys())
            .add(breakdown.unsettledTradePayables())
            .add(breakdown.unreconciledBankReceipts())
            .add(breakdown.fundUnitsReservedValue());
    assertThat(liabilityComponents.add(new BigDecimal("700")))
        .isEqualByComparingTo(result.liabilities());
    assertThat(result.liabilityBreakdown().reservedPayouts())
        .isEqualByComparingTo(
            breakdown
                .pevaRava()
                .add(breakdown.r16())
                .add(ZERO.max(breakdown.r45Net().negate()))
                .add(new BigDecimal("700")));

    BigDecimal receivableComponents =
        breakdown
            .incomingPaymentsClearing()
            .add(breakdown.pendingSells())
            .add(breakdown.unsettledTradeReceivables())
            .add(breakdown.unitReceivable());
    assertThat(receivableComponents.add(new BigDecimal("250")))
        .isEqualByComparingTo(result.receivables());
  }

  @Test
  void gatherInput_populatesPositionDateAndModelEffectiveDate() {
    var positionDate = LocalDate.of(2026, 1, 14);
    given(fundPositionRepository.findLatestNavDateByFundAndAsOfDate(TUV100, AS_OF_DATE))
        .willReturn(Optional.of(positionDate));
    given(fundPositionRepository.findByNavDateAndFundAndAccountType(positionDate, TUV100, SECURITY))
        .willReturn(List.of());
    given(fundPositionRepository.findByNavDateAndFundAndAccountType(positionDate, TUV100, CASH))
        .willReturn(List.of());
    given(feeAccrualRepository.getAccruedFeesByDateForMonth(eq(TUV100), any(), any(), any()))
        .willReturn(Map.of());
    given(modelPortfolioAllocationRepository.findLatestByFundAsOf(TUV100, AS_OF_DATE))
        .willReturn(
            List.of(
                ModelPortfolioAllocation.builder()
                    .fund(TUV100)
                    .isin("IE00A")
                    .weight(new BigDecimal("1.00"))
                    .effectiveDate(LocalDate.of(2026, 1, 1))
                    .build()));
    given(fundLimitRepository.findLatestByFundAsOf(TUV100, AS_OF_DATE))
        .willReturn(Optional.of(zeroFundLimit(TUV100)));
    given(positionLimitRepository.findLatestByFundAsOf(TUV100, AS_OF_DATE))
        .willReturn(
            List.of(
                PositionLimit.builder()
                    .fund(TUV100)
                    .isin("IE00A")
                    .softLimitPercent(new BigDecimal("99"))
                    .hardLimitPercent(new BigDecimal("100"))
                    .build()));

    var result = service.gatherInput(TUV100, AS_OF_DATE, Map.of(), noResolvedPrices());

    assertThat(result.positionDate()).isEqualTo(LocalDate.of(2026, 1, 14));
    assertThat(result.modelEffectiveDate()).isEqualTo(LocalDate.of(2026, 1, 1));
  }

  @Test
  void gatherInput_populatesCashTripleFromReportAndLedger() {
    var positionDate = AS_OF_DATE;
    given(fundPositionRepository.findLatestNavDateByFundAndAsOfDate(TUV100, AS_OF_DATE))
        .willReturn(Optional.of(positionDate));
    given(fundPositionRepository.findByNavDateAndFundAndAccountType(positionDate, TUV100, SECURITY))
        .willReturn(List.of());
    given(fundPositionRepository.findByNavDateAndFundAndAccountType(positionDate, TUV100, CASH))
        .willReturn(
            List.of(
                FundPosition.builder()
                    .fund(TUV100)
                    .accountType(CASH)
                    .marketValue(new BigDecimal("100000"))
                    .build()));
    given(feeAccrualRepository.getAccruedFeesByDateForMonth(eq(TUV100), any(), any(), any()))
        .willReturn(Map.of());
    given(modelPortfolioAllocationRepository.findLatestByFundAsOf(TUV100, AS_OF_DATE))
        .willReturn(List.of());
    given(fundLimitRepository.findLatestByFundAsOf(TUV100, AS_OF_DATE))
        .willReturn(Optional.of(zeroFundLimit(TUV100)));
    given(positionLimitRepository.findLatestByFundAsOf(TUV100, AS_OF_DATE)).willReturn(List.of());
    given(navLedgerRepository.getSystemAccountBalance("CASH_POSITION:TUV100"))
        .willReturn(new BigDecimal("95000"));

    var result = service.gatherInput(TUV100, AS_OF_DATE, Map.of(), noResolvedPrices());

    assertThat(result.reportCash()).isEqualByComparingTo(new BigDecimal("100000"));
    assertThat(result.ledgerCash()).isEqualByComparingTo(new BigDecimal("95000"));
  }

  @Test
  void gatherInput_withoutCashOverride_appliedCashEqualsReportCash() {
    var positionDate = AS_OF_DATE;
    given(fundPositionRepository.findLatestNavDateByFundAndAsOfDate(TUV100, AS_OF_DATE))
        .willReturn(Optional.of(positionDate));
    given(fundPositionRepository.findByNavDateAndFundAndAccountType(positionDate, TUV100, SECURITY))
        .willReturn(List.of());
    given(fundPositionRepository.findByNavDateAndFundAndAccountType(positionDate, TUV100, CASH))
        .willReturn(
            List.of(
                FundPosition.builder()
                    .fund(TUV100)
                    .accountType(CASH)
                    .marketValue(new BigDecimal("100000"))
                    .build()));
    given(feeAccrualRepository.getAccruedFeesByDateForMonth(eq(TUV100), any(), any(), any()))
        .willReturn(Map.of());
    given(modelPortfolioAllocationRepository.findLatestByFundAsOf(TUV100, AS_OF_DATE))
        .willReturn(List.of());
    given(fundLimitRepository.findLatestByFundAsOf(TUV100, AS_OF_DATE))
        .willReturn(Optional.of(zeroFundLimit(TUV100)));
    given(positionLimitRepository.findLatestByFundAsOf(TUV100, AS_OF_DATE)).willReturn(List.of());

    var result = service.gatherInput(TUV100, AS_OF_DATE, Map.of(), noResolvedPrices());

    assertThat(result.reportCash()).isEqualByComparingTo(new BigDecimal("100000"));
    assertThat(result.appliedCash()).isEqualByComparingTo(new BigDecimal("100000"));
    assertThat(result.freeCash()).isEqualByComparingTo(new BigDecimal("100000"));
  }

  @Test
  void gatherInput_withCashOverride_replacesReportCashThroughoutAndRecordsBothFigures() {
    var positionDate = AS_OF_DATE;
    given(fundPositionRepository.findLatestNavDateByFundAndAsOfDate(TUV100, AS_OF_DATE))
        .willReturn(Optional.of(positionDate));
    given(fundPositionRepository.findByNavDateAndFundAndAccountType(positionDate, TUV100, SECURITY))
        .willReturn(List.of());
    given(fundPositionRepository.findByNavDateAndFundAndAccountType(positionDate, TUV100, CASH))
        .willReturn(
            List.of(
                FundPosition.builder()
                    .fund(TUV100)
                    .accountType(CASH)
                    .marketValue(new BigDecimal("100000"))
                    .build()));
    given(feeAccrualRepository.getAccruedFeesByDateForMonth(eq(TUV100), any(), any(), any()))
        .willReturn(Map.of());
    given(modelPortfolioAllocationRepository.findLatestByFundAsOf(TUV100, AS_OF_DATE))
        .willReturn(List.of());
    given(fundLimitRepository.findLatestByFundAsOf(TUV100, AS_OF_DATE))
        .willReturn(Optional.of(zeroFundLimit(TUV100)));
    given(positionLimitRepository.findLatestByFundAsOf(TUV100, AS_OF_DATE)).willReturn(List.of());

    var result =
        service.gatherInput(
            TUV100, AS_OF_DATE, Map.of(), new BigDecimal("40000"), noResolvedPrices());

    assertThat(result.reportCash()).isEqualByComparingTo(new BigDecimal("100000"));
    assertThat(result.appliedCash()).isEqualByComparingTo(new BigDecimal("40000"));
    assertThat(result.freeCash()).isEqualByComparingTo(new BigDecimal("40000"));
    assertThat(result.grossPortfolioValue()).isEqualByComparingTo(new BigDecimal("40000"));
  }

  @Test
  void gatherInput_withNoPositionDate_throwsException() {
    when(fundPositionRepository.findLatestNavDateByFundAndAsOfDate(TUV100, AS_OF_DATE))
        .thenReturn(Optional.empty());

    assertThatThrownBy(() -> service.gatherInput(TUV100, AS_OF_DATE, Map.of(), noResolvedPrices()))
        .isInstanceOf(IllegalStateException.class);
  }

  @Test
  void gatherInput_withNoCash_usesZero() {
    var positionDate = AS_OF_DATE;
    when(fundPositionRepository.findLatestNavDateByFundAndAsOfDate(TUV100, AS_OF_DATE))
        .thenReturn(Optional.of(positionDate));
    when(fundPositionRepository.findByNavDateAndFundAndAccountType(positionDate, TUV100, SECURITY))
        .thenReturn(List.of());
    when(fundPositionRepository.findByNavDateAndFundAndAccountType(positionDate, TUV100, CASH))
        .thenReturn(List.of());
    when(feeAccrualRepository.getAccruedFeesByDateForMonth(eq(TUV100), any(), any(), any()))
        .thenReturn(Map.of());
    when(modelPortfolioAllocationRepository.findLatestByFundAsOf(TUV100, AS_OF_DATE))
        .thenReturn(List.of());
    when(fundLimitRepository.findLatestByFundAsOf(TUV100, AS_OF_DATE))
        .thenReturn(Optional.of(zeroFundLimit(TUV100)));
    when(positionLimitRepository.findLatestByFundAsOf(TUV100, AS_OF_DATE)).thenReturn(List.of());

    var result = service.gatherInput(TUV100, AS_OF_DATE, Map.of(), noResolvedPrices());

    assertThat(result.grossPortfolioValue()).isEqualByComparingTo(ZERO);
    assertThat(result.freeCash()).isEqualByComparingTo(ZERO);
  }

  @Test
  void
      gatherInput_forTKF100_countsTheCollectionAccountAndReservesUnattributedPaymentsAndRedemptions() {
    var positionDate = AS_OF_DATE;
    when(fundPositionRepository.findLatestNavDateByFundAndAsOfDate(TKF100, AS_OF_DATE))
        .thenReturn(Optional.of(positionDate));

    var position =
        FundPosition.builder()
            .accountId("IE00A")
            .fund(TKF100)
            .navDate(positionDate)
            .marketValue(new BigDecimal("500000"))
            .build();
    when(fundPositionRepository.findByNavDateAndFundAndAccountType(positionDate, TKF100, SECURITY))
        .thenReturn(List.of(position));

    var cashPosition =
        FundPosition.builder()
            .fund(TKF100)
            .accountType(CASH)
            .marketValue(new BigDecimal("200000"))
            .build();
    when(fundPositionRepository.findByNavDateAndFundAndAccountType(positionDate, TKF100, CASH))
        .thenReturn(List.of(cashPosition));

    when(feeAccrualRepository.getAccruedFeesByDateForMonth(
            eq(TKF100), any(), eq(List.of(FeeType.MANAGEMENT)), any()))
        .thenReturn(Map.of(AS_OF_DATE, new BigDecimal("3000")));
    when(feeAccrualRepository.getAccruedFeesByDateForMonth(
            eq(TKF100), any(), eq(List.of(FeeType.DEPOT)), any()))
        .thenReturn(Map.of());

    when(modelPortfolioAllocationRepository.findLatestByFundAsOf(TKF100, AS_OF_DATE))
        .thenReturn(List.of());
    when(fundLimitRepository.findLatestByFundAsOf(TKF100, AS_OF_DATE))
        .thenReturn(Optional.of(zeroFundLimit(TKF100)));
    when(positionLimitRepository.findLatestByFundAsOf(TKF100, AS_OF_DATE)).thenReturn(List.of());

    given(navLedgerRepository.getSystemAccountBalance("INCOMING_PAYMENTS_CLEARING:TKF100"))
        .willReturn(new BigDecimal("12000"));
    given(navLedgerRepository.getSystemAccountBalance("UNRECONCILED_BANK_RECEIPTS:TKF100"))
        .willReturn(new BigDecimal("-2000"));
    given(navLedgerRepository.getFundUnitsBalance("FUND_UNITS_RESERVED"))
        .willReturn(new BigDecimal("-100"));
    given(fundValueQueries.findLastValueForFund("EE0000003283"))
        .willReturn(
            Optional.of(new FundValue("EE0000003283", null, new BigDecimal("50"), null, null)));

    var result = service.gatherInput(TKF100, AS_OF_DATE, Map.of(), noResolvedPrices());

    assertThat(result.liabilityBreakdown().incomingPaymentsClearing())
        .isEqualByComparingTo(new BigDecimal("12000"));
    assertThat(result.liabilityBreakdown().unreconciledBankReceipts())
        .isEqualByComparingTo(new BigDecimal("2000"));
    assertThat(result.liabilityBreakdown().fundUnitsReservedValue())
        .isEqualByComparingTo(new BigDecimal("5000"));
    assertThat(result.liabilities()).isEqualByComparingTo(new BigDecimal("10000"));
    assertThat(result.receivables()).isEqualByComparingTo(new BigDecimal("12000"));
    assertThat(result.freeCash()).isEqualByComparingTo(new BigDecimal("202000"));
  }

  @Test
  void gatherInput_forTKF100_refusesToSizeTradesWhenReservedRedemptionsHaveNoNavToValueThem() {
    stubEmptyBaseline(TKF100);
    given(navLedgerRepository.getFundUnitsBalance("FUND_UNITS_RESERVED"))
        .willReturn(new BigDecimal("-100"));
    given(fundValueQueries.findLastValueForFund("EE0000003283")).willReturn(Optional.empty());

    assertThatThrownBy(() -> service.gatherInput(TKF100, AS_OF_DATE, Map.of(), noResolvedPrices()))
        .isInstanceOf(IllegalStateException.class);
  }

  @Test
  void gatherInput_forNonTKF100_queriesOnlyCashPositionFromLedger() {
    var positionDate = AS_OF_DATE;
    when(fundPositionRepository.findLatestNavDateByFundAndAsOfDate(TUV100, AS_OF_DATE))
        .thenReturn(Optional.of(positionDate));
    when(fundPositionRepository.findByNavDateAndFundAndAccountType(positionDate, TUV100, SECURITY))
        .thenReturn(List.of());
    when(fundPositionRepository.findByNavDateAndFundAndAccountType(positionDate, TUV100, CASH))
        .thenReturn(List.of());
    when(feeAccrualRepository.getAccruedFeesByDateForMonth(
            eq(TUV100), any(), eq(List.of(FeeType.MANAGEMENT)), any()))
        .thenReturn(Map.of(AS_OF_DATE, new BigDecimal("1000")));
    when(feeAccrualRepository.getAccruedFeesByDateForMonth(
            eq(TUV100), any(), eq(List.of(FeeType.DEPOT)), any()))
        .thenReturn(Map.of());
    when(modelPortfolioAllocationRepository.findLatestByFundAsOf(TUV100, AS_OF_DATE))
        .thenReturn(List.of());
    when(fundLimitRepository.findLatestByFundAsOf(TUV100, AS_OF_DATE))
        .thenReturn(Optional.of(zeroFundLimit(TUV100)));
    when(positionLimitRepository.findLatestByFundAsOf(TUV100, AS_OF_DATE)).thenReturn(List.of());

    var result = service.gatherInput(TUV100, AS_OF_DATE, Map.of(), noResolvedPrices());

    assertThat(result.liabilities()).isEqualByComparingTo(new BigDecimal("1000"));
    assertThat(result.receivables()).isEqualByComparingTo(ZERO);
    verify(navLedgerRepository).getSystemAccountBalance("CASH_POSITION:TUV100");
    verifyNoMoreInteractions(navLedgerRepository);
  }

  @Test
  void gatherInput_withManualAdjustments_overridesValues() {
    var positionDate = AS_OF_DATE;
    when(fundPositionRepository.findLatestNavDateByFundAndAsOfDate(TUV100, AS_OF_DATE))
        .thenReturn(Optional.of(positionDate));
    when(fundPositionRepository.findByNavDateAndFundAndAccountType(positionDate, TUV100, SECURITY))
        .thenReturn(List.of());
    when(fundPositionRepository.findByNavDateAndFundAndAccountType(positionDate, TUV100, CASH))
        .thenReturn(List.of());
    when(feeAccrualRepository.getAccruedFeesByDateForMonth(
            eq(TUV100), any(), eq(List.of(FeeType.MANAGEMENT)), any()))
        .thenReturn(Map.of(AS_OF_DATE, new BigDecimal("1000")));
    when(feeAccrualRepository.getAccruedFeesByDateForMonth(
            eq(TUV100), any(), eq(List.of(FeeType.DEPOT)), any()))
        .thenReturn(Map.of());
    when(modelPortfolioAllocationRepository.findLatestByFundAsOf(TUV100, AS_OF_DATE))
        .thenReturn(List.of());
    when(fundLimitRepository.findLatestByFundAsOf(TUV100, AS_OF_DATE))
        .thenReturn(Optional.of(zeroFundLimit(TUV100)));
    when(positionLimitRepository.findLatestByFundAsOf(TUV100, AS_OF_DATE)).thenReturn(List.of());

    Map<String, Object> adjustments =
        Map.of(
            "additionalLiabilities", 5000,
            "additionalReceivables", 3000);

    var result = service.gatherInput(TUV100, AS_OF_DATE, adjustments, noResolvedPrices());

    assertThat(result.liabilities()).isEqualByComparingTo(new BigDecimal("6000"));
    assertThat(result.receivables()).isEqualByComparingTo(new BigDecimal("3000"));
    assertThat(result.freeCash()).isEqualByComparingTo(new BigDecimal("-3000"));
  }

  private static FundLimit zeroFundLimit(TulevaFund fund) {
    return FundLimit.builder().fund(fund).reserveSoft(ZERO).minTransaction(ZERO).build();
  }

  @Test
  void gatherInput_withNullMarketValues_filtersOutPositions() {
    var positionDate = AS_OF_DATE;
    when(fundPositionRepository.findLatestNavDateByFundAndAsOfDate(TUV100, AS_OF_DATE))
        .thenReturn(Optional.of(positionDate));

    var positionWithValue =
        FundPosition.builder()
            .accountId("IE00A")
            .fund(TUV100)
            .navDate(positionDate)
            .marketValue(new BigDecimal("300000"))
            .build();
    var positionWithoutValue =
        FundPosition.builder()
            .accountId("IE00B")
            .fund(TUV100)
            .navDate(positionDate)
            .marketValue(null)
            .build();
    when(fundPositionRepository.findByNavDateAndFundAndAccountType(positionDate, TUV100, SECURITY))
        .thenReturn(List.of(positionWithValue, positionWithoutValue));

    when(fundPositionRepository.findByNavDateAndFundAndAccountType(positionDate, TUV100, CASH))
        .thenReturn(List.of());
    when(feeAccrualRepository.getAccruedFeesByDateForMonth(eq(TUV100), any(), any(), any()))
        .thenReturn(Map.of());
    when(modelPortfolioAllocationRepository.findLatestByFundAsOf(TUV100, AS_OF_DATE))
        .thenReturn(List.of());
    when(fundLimitRepository.findLatestByFundAsOf(TUV100, AS_OF_DATE))
        .thenReturn(Optional.of(zeroFundLimit(TUV100)));
    when(positionLimitRepository.findLatestByFundAsOf(TUV100, AS_OF_DATE)).thenReturn(List.of());

    var result = service.gatherInput(TUV100, AS_OF_DATE, Map.of(), noResolvedPrices());

    assertThat(result.positions())
        .isEqualTo(List.of(new PositionSnapshot("IE00A", new BigDecimal("300000"))));
    assertThat(result.grossPortfolioValue()).isEqualByComparingTo(new BigDecimal("300000"));
  }

  @Test
  void gatherInput_withInvalidManualAdjustment_throwsIllegalArgumentException() {
    var positionDate = AS_OF_DATE;
    when(fundPositionRepository.findLatestNavDateByFundAndAsOfDate(TUV100, AS_OF_DATE))
        .thenReturn(Optional.of(positionDate));
    when(fundPositionRepository.findByNavDateAndFundAndAccountType(positionDate, TUV100, SECURITY))
        .thenReturn(List.of());
    when(fundPositionRepository.findByNavDateAndFundAndAccountType(positionDate, TUV100, CASH))
        .thenReturn(List.of());
    when(feeAccrualRepository.getAccruedFeesByDateForMonth(eq(TUV100), any(), any(), any()))
        .thenReturn(Map.of());
    when(modelPortfolioAllocationRepository.findLatestByFundAsOf(TUV100, AS_OF_DATE))
        .thenReturn(List.of());
    when(fundLimitRepository.findLatestByFundAsOf(TUV100, AS_OF_DATE))
        .thenReturn(Optional.of(zeroFundLimit(TUV100)));
    when(positionLimitRepository.findLatestByFundAsOf(TUV100, AS_OF_DATE)).thenReturn(List.of());

    Map<String, Object> adjustments = Map.of("additionalLiabilities", "not-a-number");

    assertThatThrownBy(
            () -> service.gatherInput(TUV100, AS_OF_DATE, adjustments, noResolvedPrices()))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void gatherInput_withUnsettledOrders_subtractsPendingCashFromFreeCash() {
    var positionDate = AS_OF_DATE;
    when(fundPositionRepository.findLatestNavDateByFundAndAsOfDate(TUV100, AS_OF_DATE))
        .thenReturn(Optional.of(positionDate));
    when(fundPositionRepository.findByNavDateAndFundAndAccountType(positionDate, TUV100, SECURITY))
        .thenReturn(List.of());
    when(fundPositionRepository.findByNavDateAndFundAndAccountType(positionDate, TUV100, CASH))
        .thenReturn(
            List.of(
                FundPosition.builder()
                    .fund(TUV100)
                    .accountType(CASH)
                    .marketValue(new BigDecimal("100000"))
                    .build()));
    when(feeAccrualRepository.getAccruedFeesByDateForMonth(eq(TUV100), any(), any(), any()))
        .thenReturn(Map.of());
    when(modelPortfolioAllocationRepository.findLatestByFundAsOf(TUV100, AS_OF_DATE))
        .thenReturn(List.of());
    when(fundLimitRepository.findLatestByFundAsOf(TUV100, AS_OF_DATE))
        .thenReturn(Optional.of(zeroFundLimit(TUV100)));
    when(positionLimitRepository.findLatestByFundAsOf(TUV100, AS_OF_DATE)).thenReturn(List.of());

    var pendingBuyOrder =
        TransactionOrder.builder()
            .fund(TUV100)
            .instrumentIsin("IE00A")
            .transactionType(TransactionType.BUY)
            .instrumentType(InstrumentType.ETF)
            .orderAmount(new BigDecimal("30000"))
            .orderVenue(OrderVenue.SEB)
            .orderStatus(OrderStatus.SENT)
            .expectedSettlementDate(AS_OF_DATE.plusDays(2))
            .build();
    var pendingSellOrder =
        TransactionOrder.builder()
            .fund(TUV100)
            .instrumentIsin("IE00B")
            .transactionType(TransactionType.SELL)
            .instrumentType(InstrumentType.ETF)
            .orderAmount(new BigDecimal("10000"))
            .orderVenue(OrderVenue.SEB)
            .orderStatus(OrderStatus.SENT)
            .expectedSettlementDate(AS_OF_DATE.plusDays(2))
            .build();
    given(
            pendingOrderImpactService.calculate(
                eq(TUV100), eq(AS_OF_DATE), any(), any(), any(), any()))
        .willReturn(
            new PendingOrderImpact(
                new BigDecimal("30000"),
                new BigDecimal("10000"),
                Map.of("IE00A", new BigDecimal("30000")),
                Map.of(),
                ZERO,
                ZERO,
                Map.of(),
                Map.of("IE00B", new BigDecimal("10000")),
                Map.of(),
                List.of()));

    var result = service.gatherInput(TUV100, AS_OF_DATE, Map.of(), noResolvedPrices());

    // freeCash = cash(100000) - cashBuffer(0) - liabilities(0) + receivables(0)
    //            - pendingBuys(30000) + pendingSells(10000) = 80000
    assertThat(result.freeCash()).isEqualByComparingTo(new BigDecimal("80000"));
  }

  @Test
  void gatherInput_withExecutedButUnsettledBuyOrder_subtractsItsAmountFromFreeCash() {
    var positionDate = AS_OF_DATE;
    given(fundPositionRepository.findLatestNavDateByFundAndAsOfDate(TUV100, AS_OF_DATE))
        .willReturn(Optional.of(positionDate));
    given(fundPositionRepository.findByNavDateAndFundAndAccountType(positionDate, TUV100, SECURITY))
        .willReturn(List.of());
    given(fundPositionRepository.findByNavDateAndFundAndAccountType(positionDate, TUV100, CASH))
        .willReturn(
            List.of(
                FundPosition.builder()
                    .fund(TUV100)
                    .accountType(CASH)
                    .marketValue(new BigDecimal("100000"))
                    .build()));
    given(feeAccrualRepository.getAccruedFeesByDateForMonth(eq(TUV100), any(), any(), any()))
        .willReturn(Map.of());
    given(modelPortfolioAllocationRepository.findLatestByFundAsOf(TUV100, AS_OF_DATE))
        .willReturn(List.of());
    given(fundLimitRepository.findLatestByFundAsOf(TUV100, AS_OF_DATE))
        .willReturn(Optional.of(zeroFundLimit(TUV100)));
    given(positionLimitRepository.findLatestByFundAsOf(TUV100, AS_OF_DATE)).willReturn(List.of());

    var executedUnsettledBuy =
        TransactionOrder.builder()
            .fund(TUV100)
            .instrumentIsin("IE00A")
            .transactionType(TransactionType.BUY)
            .instrumentType(InstrumentType.ETF)
            .orderAmount(new BigDecimal("25000"))
            .orderVenue(OrderVenue.SEB)
            .orderStatus(OrderStatus.EXECUTED)
            .expectedSettlementDate(AS_OF_DATE.plusDays(1))
            .build();
    given(
            pendingOrderImpactService.calculate(
                eq(TUV100), eq(AS_OF_DATE), any(), any(), any(), any()))
        .willReturn(
            new PendingOrderImpact(
                new BigDecimal("25000"),
                ZERO,
                Map.of(),
                Map.of(),
                ZERO,
                ZERO,
                Map.of(),
                Map.of(),
                Map.of(),
                List.of()));

    var result = service.gatherInput(TUV100, AS_OF_DATE, Map.of(), noResolvedPrices());

    // freeCash = cash(100000) - pendingBuys(25000) = 75000
    assertThat(result.freeCash()).isEqualByComparingTo(new BigDecimal("75000"));
  }

  @Test
  void gatherInput_pevaRavaActiveBeforeSellBy_addsRawLiquidityToLiabilities() {
    stubEmptyBaseline(TulevaFund.TUK75);
    given(pevaRavaPeriodService.getCurrentPeriod(AS_OF_DATE))
        .willReturn(
            Optional.of(
                pevaRavaPeriod(PevaRavaPhase.ACTIVE, timeline(true, false), timeline(true, true))));
    given(pevaRavaFlowService.calculateFlows(AS_OF_DATE))
        .willReturn(
            Map.of(
                TulevaFund.TUK75, pevaRavaFlows(new BigDecimal("10000"), new BigDecimal("11000"))));

    var result = service.gatherInput(TulevaFund.TUK75, AS_OF_DATE, Map.of(), noResolvedPrices());

    assertThat(result.liabilities()).isEqualByComparingTo(new BigDecimal("10000"));
    assertThat(result.freeCash()).isEqualByComparingTo(new BigDecimal("-10000"));
    assertThat(result.liabilityBreakdown().reservedPayouts())
        .isEqualByComparingTo(new BigDecimal("10000"));
  }

  @Test
  void gatherInput_duringAnActivePevaRavaCycleTheCashReadKnowsSoTodaysBalanceIsNotUsed() {
    stubEmptyBaseline(TulevaFund.TUK75);
    given(pevaRavaPeriodService.getCurrentPeriod(AS_OF_DATE))
        .willReturn(
            Optional.of(
                pevaRavaPeriod(PevaRavaPhase.ACTIVE, timeline(true, false), timeline(true, true))));
    given(pevaRavaFlowService.calculateFlows(AS_OF_DATE)).willReturn(Map.of());

    service.gatherInput(TulevaFund.TUK75, AS_OF_DATE, Map.of(), noResolvedPrices());

    verify(sameDayCashReader)
        .read(TulevaFund.TUK75, AS_OF_DATE, null, ZERO, GatewayHold.PEVA_RAVA_CYCLE_ACTIVE);
  }

  @Test
  void gatherInput_pevaRavaActiveAfterSellBy_addsBufferedLiquidityToLiabilities() {
    stubEmptyBaseline(TulevaFund.TUK00);
    given(pevaRavaPeriodService.getCurrentPeriod(AS_OF_DATE))
        .willReturn(
            Optional.of(
                pevaRavaPeriod(
                    PevaRavaPhase.TUK00_ACTIVE, timeline(false, false), timeline(true, true))));
    given(pevaRavaFlowService.calculateFlows(AS_OF_DATE))
        .willReturn(
            Map.of(
                TulevaFund.TUK00, pevaRavaFlows(new BigDecimal("10000"), new BigDecimal("11000"))));

    var result = service.gatherInput(TulevaFund.TUK00, AS_OF_DATE, Map.of(), noResolvedPrices());

    assertThat(result.liabilities()).isEqualByComparingTo(new BigDecimal("11000"));
  }

  @Test
  void gatherInput_pevaRavaFundNotYetActive_addsNothing() {
    stubEmptyBaseline(TulevaFund.TUK75);
    given(pevaRavaPeriodService.getCurrentPeriod(AS_OF_DATE))
        .willReturn(
            Optional.of(
                pevaRavaPeriod(
                    PevaRavaPhase.TUK00_ACTIVE, timeline(false, false), timeline(true, false))));

    var result = service.gatherInput(TulevaFund.TUK75, AS_OF_DATE, Map.of(), noResolvedPrices());

    assertThat(result.liabilities()).isEqualByComparingTo(ZERO);
    org.mockito.Mockito.verifyNoInteractions(pevaRavaFlowService);
  }

  @Test
  void gatherInput_pevaRavaDonePhase_addsNothing() {
    stubEmptyBaseline(TulevaFund.TUK75);
    given(pevaRavaPeriodService.getCurrentPeriod(AS_OF_DATE))
        .willReturn(
            Optional.of(
                pevaRavaPeriod(PevaRavaPhase.DONE, timeline(true, true), timeline(true, true))));

    var result = service.gatherInput(TulevaFund.TUK75, AS_OF_DATE, Map.of(), noResolvedPrices());

    assertThat(result.liabilities()).isEqualByComparingTo(ZERO);
    org.mockito.Mockito.verifyNoInteractions(pevaRavaFlowService);
  }

  @Test
  void gatherInput_pevaRavaFlowsMissingForFund_addsNothing() {
    stubEmptyBaseline(TulevaFund.TUK75);
    given(pevaRavaPeriodService.getCurrentPeriod(AS_OF_DATE))
        .willReturn(
            Optional.of(
                pevaRavaPeriod(PevaRavaPhase.ACTIVE, timeline(true, false), timeline(true, true))));
    given(pevaRavaFlowService.calculateFlows(AS_OF_DATE)).willReturn(Map.of());

    var result = service.gatherInput(TulevaFund.TUK75, AS_OF_DATE, Map.of(), noResolvedPrices());

    assertThat(result.liabilities()).isEqualByComparingTo(ZERO);
  }

  @Test
  void gatherInput_forNonPevaRavaFund_doesNotQueryPevaRavaServices() {
    stubEmptyBaseline(TUV100);

    service.gatherInput(TUV100, AS_OF_DATE, Map.of(), noResolvedPrices());

    org.mockito.Mockito.verifyNoInteractions(pevaRavaPeriodService, pevaRavaFlowService);
  }

  @Test
  void gatherInput_r45NetOutflow_addsAbsoluteNetToLiabilities() {
    stubEmptyBaseline(TUV100);
    given(r45ReportService.getFlowsOn(AS_OF_DATE))
        .willReturn(
            Map.of(
                TUV100,
                new R45Result(
                    new BigDecimal("1000"), new BigDecimal("5000"), new BigDecimal("-4000"))));

    var result = service.gatherInput(TUV100, AS_OF_DATE, Map.of(), noResolvedPrices());

    assertThat(result.liabilities()).isEqualByComparingTo(new BigDecimal("4000"));
    assertThat(result.receivables()).isEqualByComparingTo(ZERO);
    assertThat(result.freeCash()).isEqualByComparingTo(new BigDecimal("-4000"));
  }

  @Test
  void gatherInput_r45NetInflow_addsNothingToInvestableCash() {
    stubEmptyBaseline(TUV100);
    given(r45ReportService.getFlowsOn(AS_OF_DATE))
        .willReturn(
            Map.of(
                TUV100,
                new R45Result(
                    new BigDecimal("5000"), new BigDecimal("1000"), new BigDecimal("4000"))));

    var result = service.gatherInput(TUV100, AS_OF_DATE, Map.of(), noResolvedPrices());

    assertThat(result.liabilities()).isEqualByComparingTo(ZERO);
    assertThat(result.receivables()).isEqualByComparingTo(ZERO);
    assertThat(result.freeCash()).isEqualByComparingTo(ZERO);
  }

  @Test
  void gatherInput_r45DataMissingForFund_addsNothing() {
    stubEmptyBaseline(TUV100);
    given(r45ReportService.getFlowsOn(AS_OF_DATE)).willReturn(Map.of());

    var result = service.gatherInput(TUV100, AS_OF_DATE, Map.of(), noResolvedPrices());

    assertThat(result.liabilities()).isEqualByComparingTo(ZERO);
    assertThat(result.receivables()).isEqualByComparingTo(ZERO);
  }

  @Test
  void gatherInput_r45SummaryIncomplete_throwsToBlockTradeSizing() {
    stubEmptyBaseline(TUV100);
    given(r45ReportService.getIncompleteFundsOn(AS_OF_DATE)).willReturn(List.of(TUV100));

    assertThatThrownBy(() -> service.gatherInput(TUV100, AS_OF_DATE, Map.of(), noResolvedPrices()))
        .isInstanceOf(IllegalStateException.class)
        .hasMessageContaining("R45 summary incomplete");
  }

  @Test
  void gatherInput_r45NetOutflowCombinesWithManualAdjustments() {
    stubEmptyBaseline(TUV100);
    given(r45ReportService.getFlowsOn(AS_OF_DATE))
        .willReturn(
            Map.of(
                TUV100,
                new R45Result(
                    new BigDecimal("1000"), new BigDecimal("5000"), new BigDecimal("-4000"))));

    var result =
        service.gatherInput(
            TUV100, AS_OF_DATE, Map.of("additionalLiabilities", 2000), noResolvedPrices());

    assertThat(result.liabilities()).isEqualByComparingTo(new BigDecimal("6000"));
  }

  @Test
  void gatherInput_onTodaysSebBalanceSizesOnItAndCountsR16PaymentsBookedUpToToday() {
    stubEmptyBaseline(TUV100);
    var balance =
        new GatewayCash.CurrentDayBalance(
            new BigDecimal("600000"), Instant.parse("2026-01-15T08:00:00Z"), Set.of(), Set.of());
    given(sameDayCashReader.read(TUV100, AS_OF_DATE, null, ZERO, GatewayHold.NONE))
        .willReturn(
            new CashSourceReport(
                CashSource.GATEWAY_BALANCE, balance, ZERO, List.of(), GatewayHold.NONE));
    given(
            tradeSettlementsReader.read(
                new NettingWindow(TUV100, AS_OF_DATE, AS_OF_DATE, Set.of(), Set.of()),
                FundFillBookings.none()))
        .willReturn(new TradeSettlementsInTheBalance(List.of()));
    given(r45ReportService.getRowsOn(TUV100, AS_OF_DATE)).willReturn(Optional.of(List.of()));
    given(gatewayNetting.r45(any(), any())).willReturn(new Netted<>(ZERO, ZERO));
    given(
            r16OutflowReader.read(
                TUV100,
                AS_OF_DATE,
                new NettingWindow(TUV100, AS_OF_DATE, AS_OF_DATE, Set.of(), Set.of()),
                new R16Reserves(ZERO, null)))
        .willReturn(
            new R16Reserve(
                R16Reserve.Basis.FORECAST_NOT_YET_BOOKED,
                List.of(),
                new BigDecimal("1000000"),
                new BigDecimal("500000"),
                new BigDecimal("10000")));

    var result = service.gatherInput(TUV100, AS_OF_DATE, Map.of(), noResolvedPrices());

    assertThat(result.appliedCash()).isEqualByComparingTo("600000");
    assertThat(result.freeCash()).isEqualByComparingTo("590000");
  }

  @Test
  void gatherInput_onTodaysSebBalanceJudgesFundFillsTheSameWayForTheBankAndForTheOrders() {
    givenTodaysBalance(TUV100, "600000");
    var bookings =
        new FundFillBookings(
            Map.of(11L, InPositionReport.SHOWN_SO_THE_REPORT_CARRIES_ITS_CASH), Map.of());
    given(fundFillBookingReader.read(TUV100, AS_OF_DATE, AS_OF_DATE)).willReturn(bookings);
    given(r45ReportService.getRowsOn(TUV100, AS_OF_DATE)).willReturn(Optional.of(List.of()));
    given(gatewayNetting.r45(any(), any())).willReturn(new Netted<>(ZERO, ZERO));

    service.gatherInput(TUV100, AS_OF_DATE, Map.of(), noResolvedPrices());

    then(tradeSettlementsReader)
        .should()
        .read(new NettingWindow(TUV100, AS_OF_DATE, AS_OF_DATE, Set.of(), Set.of()), bookings);
    then(pendingOrderImpactService)
        .should()
        .calculate(eq(TUV100), eq(AS_OF_DATE), eq(AS_OF_DATE), any(), eq(Set.of()), eq(bookings));
  }

  @Test
  void gatherInput_onTodaysSebBalanceTheBreakdownShowsTheR45ReserveTheRowsLeave() {
    givenTodaysBalance(TUV100, "600000");
    given(r45ReportService.getFlowsOn(AS_OF_DATE))
        .willReturn(
            Map.of(
                TUV100,
                new R45Result(
                    new BigDecimal("10000"), new BigDecimal("60000"), new BigDecimal("-50000"))));
    given(r45ReportService.getRowsOn(TUV100, AS_OF_DATE)).willReturn(Optional.of(List.of()));
    given(gatewayNetting.r45(any(), any()))
        .willReturn(new Netted<>(new BigDecimal("50000"), new BigDecimal("20000")));

    var result = service.gatherInput(TUV100, AS_OF_DATE, Map.of(), noResolvedPrices());

    assertThat(result.liabilities()).isEqualByComparingTo("20000");
    assertThat(result.liabilityBreakdown().r45Net()).isEqualByComparingTo("-20000");
  }

  @Test
  void gatherInput_withoutStoredR45RowsTheRunStaysOnReportCashSoTodaysR45InflowIsNotCountedTwice() {
    stubEmptyBaseline(TUV100);
    given(sameDayCashReader.read(eq(TUV100), eq(AS_OF_DATE), any(), any(), any()))
        .willAnswer(
            invocation ->
                invocation.<GatewayHold>getArgument(4) == GatewayHold.NONE
                    ? new CashSourceReport(
                        CashSource.GATEWAY_BALANCE,
                        new GatewayCash.CurrentDayBalance(
                            new BigDecimal("600000"),
                            Instant.parse("2026-01-15T08:00:00Z"),
                            Set.of(),
                            Set.of()),
                        ZERO,
                        List.of(),
                        GatewayHold.NONE)
                    : new CashSourceReport(
                        CashSource.POSITION_REPORT,
                        new GatewayCash.CurrentDayBalance(
                            new BigDecimal("600000"),
                            Instant.parse("2026-01-15T08:00:00Z"),
                            Set.of(),
                            Set.of()),
                        ZERO,
                        List.of(),
                        invocation.getArgument(4)));
    given(r45ReportService.getFlowsOn(AS_OF_DATE))
        .willReturn(
            Map.of(
                TUV100, new R45Result(new BigDecimal("100000"), new BigDecimal("100000"), ZERO)));
    given(r45ReportService.getRowsOn(TUV100, AS_OF_DATE)).willReturn(Optional.empty());

    var result = service.gatherInput(TUV100, AS_OF_DATE, Map.of(), noResolvedPrices());

    assertThat(result.cashSection().sources().source()).isEqualTo(CashSource.POSITION_REPORT);
    assertThat(result.cashSection().sources().hold()).isEqualTo(GatewayHold.R45_ROWS_UNAVAILABLE);
    assertThat(result.appliedCash()).isEqualByComparingTo("0");
    assertThat(result.liabilities()).isEqualByComparingTo("0");
  }

  private void givenTodaysBalance(TulevaFund fund, String balance) {
    givenTodaysBalance(fund, balance, new TradeSettlementsInTheBalance(List.of()));
  }

  private void givenTodaysBalance(
      TulevaFund fund, String balance, TradeSettlementsInTheBalance settlements) {
    stubEmptyBaseline(fund);
    given(sameDayCashReader.read(fund, AS_OF_DATE, null, ZERO, GatewayHold.NONE))
        .willReturn(
            new CashSourceReport(
                CashSource.GATEWAY_BALANCE,
                new GatewayCash.CurrentDayBalance(
                    new BigDecimal(balance),
                    Instant.parse("2026-01-15T08:00:00Z"),
                    Set.of(),
                    Set.of()),
                ZERO,
                List.of(),
                GatewayHold.NONE));
    given(
            tradeSettlementsReader.read(
                eq(new NettingWindow(fund, AS_OF_DATE, AS_OF_DATE, Set.of(), Set.of())), any()))
        .willReturn(settlements);
  }

  @Test
  void gatherInput_reservesTheR16AmountForThePayoutTypesNotBookedByTheReportDate() {
    stubEmptyBaseline(TUV100);
    given(
            r16OutflowReader.read(
                TUV100,
                AS_OF_DATE,
                new CashHorizon.ThroughTheReportDate(AS_OF_DATE),
                new R16Reserves(ZERO, null)))
        .willReturn(
            new R16Reserve(
                R16Reserve.Basis.FORECAST_NOT_YET_BOOKED,
                List.of(),
                new BigDecimal("1000000"),
                new BigDecimal("500000"),
                new BigDecimal("10500")));

    var result = service.gatherInput(TUV100, AS_OF_DATE, Map.of(), noResolvedPrices());

    assertThat(result.liabilities()).isEqualByComparingTo(new BigDecimal("10500"));
    assertThat(result.freeCash()).isEqualByComparingTo(new BigDecimal("-10500"));
  }

  @Test
  void gatherInput_reservesCashForATradeTheCustodianStillReportsAsAnUnsettledPayable() {
    stubEmptyBaseline(TUV100);
    given(fundPositionRepository.findByNavDateAndFundAndAccountType(AS_OF_DATE, TUV100, LIABILITY))
        .willReturn(
            List.of(
                custodianRow(LIABILITY, "Total payables of unsettled transactions", "-30000"),
                custodianRow(LIABILITY, "Management Fee Payable", "-1200"),
                custodianRow(LIABILITY, "Payables of redeemed units", "-5000")));

    var result = service.gatherInput(TUV100, AS_OF_DATE, Map.of(), noResolvedPrices());

    assertThat(result.liabilityBreakdown().unsettledTradePayables())
        .isEqualByComparingTo(new BigDecimal("30000"));
    assertThat(result.liabilities()).isEqualByComparingTo(new BigDecimal("30000"));
    assertThat(result.freeCash()).isEqualByComparingTo(new BigDecimal("-30000"));
  }

  @Test
  void gatherInput_onReportCashTakesTheReportsUnsettledTradesAsTheyAreEvenBelowZero() {
    stubEmptyBaseline(TUV100);
    given(fundPositionRepository.findByNavDateAndFundAndAccountType(AS_OF_DATE, TUV100, LIABILITY))
        .willReturn(
            List.of(custodianRow(LIABILITY, "Total payables of unsettled transactions", "4000")));
    given(
            fundPositionRepository.findByNavDateAndFundAndAccountType(
                AS_OF_DATE, TUV100, RECEIVABLES))
        .willReturn(
            List.of(
                custodianRow(RECEIVABLES, "Total receivables of unsettled transactions", "-5000")));

    var result = service.gatherInput(TUV100, AS_OF_DATE, Map.of(), noResolvedPrices());

    assertThat(result.liabilityBreakdown().unsettledTradePayables())
        .isEqualByComparingTo(new BigDecimal("-4000"));
    assertThat(result.liabilityBreakdown().unsettledTradeReceivables())
        .isEqualByComparingTo(new BigDecimal("-5000"));
    assertThat(result.freeCash()).isEqualByComparingTo(new BigDecimal("-1000"));
  }

  @Test
  void
      gatherInput_keepsTheUnitReceivableOutOfTheTradeReceivablesEvenWhenBothCarryTheFundsOwnIsin() {
    stubEmptyBaseline(TUV100, DAY_AFTER_THE_REPORT);
    given(fundPositionRepository.findByNavDateAndFundAndAccountType(AS_OF_DATE, TUV100, LIABILITY))
        .willReturn(List.of());
    given(
            fundPositionRepository.findByNavDateAndFundAndAccountType(
                AS_OF_DATE, TUV100, RECEIVABLES))
        .willReturn(
            List.of(
                fundIsinRow("Total receivables of unsettled transactions", "20000"),
                fundIsinRow("Receivables of outstanding units", "8000"),
                custodianRow(RECEIVABLES, "Other receivables", "500")));
    given(r45ReportService.getFlowsOn(DAY_AFTER_THE_REPORT)).willReturn(Map.of());
    givenRegistrarReceiptsAfterTheReport(TUV100, "8000");

    var result = service.gatherInput(TUV100, DAY_AFTER_THE_REPORT, Map.of(), noResolvedPrices());

    assertThat(result.liabilityBreakdown().unsettledTradeReceivables())
        .isEqualByComparingTo(new BigDecimal("20000"));
    assertThat(result.liabilityBreakdown().unitReceivable())
        .isEqualByComparingTo(new BigDecimal("8000"));
    assertThat(result.receivables()).isEqualByComparingTo(new BigDecimal("28000"));
    assertThat(result.freeCash()).isEqualByComparingTo(new BigDecimal("28000"));
  }

  @Test
  void gatherInput_onTheReportCash_forTheThirdPillarFundBefore2027_countsOnlyWhatHasArrived() {
    stubEmptyBaseline(TUV100, DAY_AFTER_THE_REPORT);
    givenTheReportCarriesOnlyAUnitReceivable(TUV100, "8000");
    givenRegistrarReceiptsAfterTheReport(TUV100, "5000");

    var result = service.gatherInput(TUV100, DAY_AFTER_THE_REPORT, Map.of(), noResolvedPrices());

    assertThat(result.liabilityBreakdown().unitReceivableReported())
        .isEqualByComparingTo(new BigDecimal("8000"));
    assertThat(result.liabilityBreakdown().unitReceivableReceived())
        .isEqualByComparingTo(new BigDecimal("5000"));
    assertThat(result.liabilityBreakdown().unitReceivable())
        .isEqualByComparingTo(new BigDecimal("5000"));
    assertThat(result.receivables()).isEqualByComparingTo(new BigDecimal("5000"));
    assertThat(result.freeCash()).isEqualByComparingTo(new BigDecimal("5000"));
  }

  @Test
  void gatherInput_onTheReportCash_forASecondPillarFundBefore2027_countsOnlyWhatHasArrived() {
    stubEmptyBaseline(TUK75, DAY_AFTER_THE_REPORT);
    givenTheReportCarriesOnlyAUnitReceivable(TUK75, "8000");
    givenRegistrarReceiptsAfterTheReport(TUK75, "5000");

    var result = service.gatherInput(TUK75, DAY_AFTER_THE_REPORT, Map.of(), noResolvedPrices());

    assertThat(result.liabilityBreakdown().unitReceivableReported())
        .isEqualByComparingTo(new BigDecimal("8000"));
    assertThat(result.liabilityBreakdown().unitReceivable())
        .isEqualByComparingTo(new BigDecimal("5000"));
    assertThat(result.freeCash()).isEqualByComparingTo(new BigDecimal("5000"));
  }

  @Test
  void gatherInput_onTheOperatorsBankFigure_addsNoUnitReceivableBecauseTheFigureHoldsWhatArrived() {
    stubEmptyBaseline(TUV100, DAY_AFTER_THE_REPORT);
    givenTheReportCarriesOnlyAUnitReceivable(TUV100, "8000");
    givenRegistrarReceiptsAfterTheReport(TUV100, "5000");

    var result =
        service.gatherInput(
            TUV100, DAY_AFTER_THE_REPORT, Map.of(), new BigDecimal("40000"), noResolvedPrices());

    assertThat(result.liabilityBreakdown().unitReceivableReported())
        .isEqualByComparingTo(new BigDecimal("8000"));
    assertThat(result.liabilityBreakdown().unitReceivable()).isEqualByComparingTo(ZERO);
    assertThat(result.receivables()).isEqualByComparingTo(ZERO);
    assertThat(result.freeCash()).isEqualByComparingTo(new BigDecimal("40000"));
  }

  private void givenTheReportCarriesOnlyAUnitReceivable(TulevaFund fund, String marketValue) {
    given(fundPositionRepository.findByNavDateAndFundAndAccountType(AS_OF_DATE, fund, LIABILITY))
        .willReturn(List.of());
    given(fundPositionRepository.findByNavDateAndFundAndAccountType(AS_OF_DATE, fund, RECEIVABLES))
        .willReturn(
            List.of(
                FundPosition.builder()
                    .fund(fund)
                    .accountType(RECEIVABLES)
                    .accountName("Receivables of outstanding units")
                    .accountId(fund.getIsin())
                    .marketValue(new BigDecimal(marketValue))
                    .build()));
  }

  private void givenRegistrarReceiptsAfterTheReport(TulevaFund fund, String... amounts) {
    given(
            registrarCashFlowRepository.findContributions(
                fund, DAY_AFTER_THE_REPORT, DAY_AFTER_THE_REPORT))
        .willReturn(
            Arrays.stream(amounts)
                .map(
                    amount ->
                        new RegistrarContribution(DAY_AFTER_THE_REPORT, new BigDecimal(amount)))
                .toList());
  }

  private static FundPosition fundIsinRow(String accountName, String marketValue) {
    return FundPosition.builder()
        .fund(TUV100)
        .accountType(RECEIVABLES)
        .accountName(accountName)
        .accountId(TUV100.getIsin())
        .marketValue(new BigDecimal(marketValue))
        .build();
  }

  private static FundPosition custodianRow(
      AccountType accountType, String accountName, String marketValue) {
    return FundPosition.builder()
        .fund(TUV100)
        .accountType(accountType)
        .accountName(accountName)
        .marketValue(new BigDecimal(marketValue))
        .build();
  }

  private void stubEmptyBaseline(TulevaFund fund) {
    stubEmptyBaseline(fund, AS_OF_DATE);
  }

  private void stubEmptyBaseline(TulevaFund fund, LocalDate asOfDate) {
    given(fundPositionRepository.findLatestNavDateByFundAndAsOfDate(fund, asOfDate))
        .willReturn(Optional.of(AS_OF_DATE));
    given(fundPositionRepository.findByNavDateAndFundAndAccountType(AS_OF_DATE, fund, SECURITY))
        .willReturn(List.of());
    given(fundPositionRepository.findByNavDateAndFundAndAccountType(AS_OF_DATE, fund, CASH))
        .willReturn(List.of());
    given(feeAccrualRepository.getAccruedFeesByDateForMonth(eq(fund), any(), any(), any()))
        .willReturn(Map.of());
    given(modelPortfolioAllocationRepository.findLatestByFundAsOf(fund, asOfDate))
        .willReturn(List.of());
    given(fundLimitRepository.findLatestByFundAsOf(fund, asOfDate))
        .willReturn(Optional.of(zeroFundLimit(fund)));
    given(positionLimitRepository.findLatestByFundAsOf(fund, asOfDate)).willReturn(List.of());
  }

  private static PevaRavaPeriod pevaRavaPeriod(
      PevaRavaPhase phase, FundCycleTimeline tuk75, FundCycleTimeline tuk00) {
    var cycle = new PevaRavaCycle(LocalDate.of(2025, 11, 30), LocalDate.of(2026, 1, 2));
    return new PevaRavaPeriod(phase, cycle, tuk75, tuk00);
  }

  private static FundCycleTimeline timeline(boolean dActive, boolean sellByReached) {
    return new FundCycleTimeline(
        LocalDate.of(2025, 12, 22), LocalDate.of(2025, 12, 29), dActive, sellByReached);
  }

  private static PevaRavaFlows pevaRavaFlows(
      BigDecimal liquidityRequired, BigDecimal tradeBufferedLiquidity) {
    return new PevaRavaFlows(
        liquidityRequired,
        ZERO,
        ZERO,
        liquidityRequired,
        liquidityRequired,
        tradeBufferedLiquidity,
        tradeBufferedLiquidity);
  }

  @Test
  void gatherInput_withASentBuyNotYetInTheSebReport_addsItsValueToThePosition() {
    var positionDate = AS_OF_DATE;
    given(fundPositionRepository.findLatestNavDateByFundAndAsOfDate(TUV100, AS_OF_DATE))
        .willReturn(Optional.of(positionDate));
    given(fundPositionRepository.findByNavDateAndFundAndAccountType(positionDate, TUV100, SECURITY))
        .willReturn(
            List.of(
                FundPosition.builder()
                    .fund(TUV100)
                    .accountType(SECURITY)
                    .accountId("IE00A")
                    .quantity(new BigDecimal("1000"))
                    .marketValue(new BigDecimal("500000"))
                    .build()));
    given(fundPositionRepository.findByNavDateAndFundAndAccountType(positionDate, TUV100, CASH))
        .willReturn(
            List.of(
                FundPosition.builder()
                    .fund(TUV100)
                    .accountType(CASH)
                    .marketValue(new BigDecimal("100000"))
                    .build()));
    given(feeAccrualRepository.getAccruedFeesByDateForMonth(eq(TUV100), any(), any(), any()))
        .willReturn(Map.of());
    given(modelPortfolioAllocationRepository.findLatestByFundAsOf(TUV100, AS_OF_DATE))
        .willReturn(List.of());
    given(fundLimitRepository.findLatestByFundAsOf(TUV100, AS_OF_DATE))
        .willReturn(Optional.of(zeroFundLimit(TUV100)));
    given(positionLimitRepository.findLatestByFundAsOf(TUV100, AS_OF_DATE)).willReturn(List.of());
    given(
            pendingOrderImpactService.calculate(
                eq(TUV100), eq(AS_OF_DATE), any(), any(), any(), any()))
        .willReturn(
            new PendingOrderImpact(
                new BigDecimal("40000"),
                ZERO,
                Map.of("IE00A", new BigDecimal("40000")),
                Map.of("IE00A", new BigDecimal("80")),
                ZERO,
                ZERO,
                Map.of(),
                Map.of(),
                Map.of(),
                List.of()));

    var result = service.gatherInput(TUV100, AS_OF_DATE, Map.of(), noResolvedPrices());

    assertThat(result.positions())
        .singleElement()
        .satisfies(
            position -> {
              assertThat(position.isin()).isEqualTo("IE00A");
              assertThat(position.marketValue()).isEqualByComparingTo(new BigDecimal("540000"));
              assertThat(position.quantity()).isEqualByComparingTo(new BigDecimal("1080"));
            });
    assertThat(result.grossPortfolioValue()).isEqualByComparingTo(new BigDecimal("640000"));
    assertThat(result.liabilities()).isEqualByComparingTo(new BigDecimal("40000"));
    assertThat(result.freeCash()).isEqualByComparingTo(new BigDecimal("60000"));
  }

  @Test
  void gatherInput_withANegativeSecurityMarketValue_dropsThatRowAndKeepsTrading() {
    var positionDate = AS_OF_DATE;
    given(fundPositionRepository.findLatestNavDateByFundAndAsOfDate(TUV100, AS_OF_DATE))
        .willReturn(Optional.of(positionDate));
    given(fundPositionRepository.findByNavDateAndFundAndAccountType(positionDate, TUV100, SECURITY))
        .willReturn(
            List.of(
                FundPosition.builder()
                    .fund(TUV100)
                    .accountType(SECURITY)
                    .accountId("IE00A")
                    .marketValue(new BigDecimal("500000"))
                    .build(),
                FundPosition.builder()
                    .fund(TUV100)
                    .accountType(SECURITY)
                    .accountId("IE00REVERSAL")
                    .marketValue(new BigDecimal("-5000"))
                    .build()));
    given(fundPositionRepository.findByNavDateAndFundAndAccountType(positionDate, TUV100, CASH))
        .willReturn(
            List.of(
                FundPosition.builder()
                    .fund(TUV100)
                    .accountType(CASH)
                    .marketValue(new BigDecimal("100000"))
                    .build()));
    given(feeAccrualRepository.getAccruedFeesByDateForMonth(eq(TUV100), any(), any(), any()))
        .willReturn(Map.of());
    given(modelPortfolioAllocationRepository.findLatestByFundAsOf(TUV100, AS_OF_DATE))
        .willReturn(List.of());
    given(fundLimitRepository.findLatestByFundAsOf(TUV100, AS_OF_DATE))
        .willReturn(Optional.of(zeroFundLimit(TUV100)));
    given(positionLimitRepository.findLatestByFundAsOf(TUV100, AS_OF_DATE)).willReturn(List.of());

    var result = service.gatherInput(TUV100, AS_OF_DATE, Map.of(), noResolvedPrices());

    assertThat(result.positions())
        .extracting(PositionSnapshot::isin, PositionSnapshot::marketValue)
        .containsExactly(tuple("IE00A", new BigDecimal("500000")));
    assertThat(result.grossPortfolioValue()).isEqualByComparingTo(new BigDecimal("600000"));
  }

  @Test
  void gatherInput_withAnUnsettledBuy_leavesNetInvestableUnchangedSoItIsNotBoughtTwice() {
    var positionDate = AS_OF_DATE;
    given(fundPositionRepository.findLatestNavDateByFundAndAsOfDate(TUV100, AS_OF_DATE))
        .willReturn(Optional.of(positionDate));
    given(fundPositionRepository.findByNavDateAndFundAndAccountType(positionDate, TUV100, SECURITY))
        .willReturn(
            List.of(
                FundPosition.builder()
                    .fund(TUV100)
                    .accountType(SECURITY)
                    .accountId("IE00A")
                    .marketValue(new BigDecimal("500000"))
                    .build()));
    given(fundPositionRepository.findByNavDateAndFundAndAccountType(positionDate, TUV100, CASH))
        .willReturn(
            List.of(
                FundPosition.builder()
                    .fund(TUV100)
                    .accountType(CASH)
                    .marketValue(new BigDecimal("100000"))
                    .build()));
    given(feeAccrualRepository.getAccruedFeesByDateForMonth(eq(TUV100), any(), any(), any()))
        .willReturn(Map.of());
    given(modelPortfolioAllocationRepository.findLatestByFundAsOf(TUV100, AS_OF_DATE))
        .willReturn(List.of());
    given(fundLimitRepository.findLatestByFundAsOf(TUV100, AS_OF_DATE))
        .willReturn(Optional.of(zeroFundLimit(TUV100)));
    given(positionLimitRepository.findLatestByFundAsOf(TUV100, AS_OF_DATE)).willReturn(List.of());
    given(
            pendingOrderImpactService.calculate(
                eq(TUV100), eq(AS_OF_DATE), any(), any(), any(), any()))
        .willReturn(
            new PendingOrderImpact(
                new BigDecimal("40000"),
                ZERO,
                Map.of("IE00A", new BigDecimal("40000")),
                Map.of(),
                ZERO,
                ZERO,
                Map.of(),
                Map.of(),
                Map.of(),
                List.of()));

    var result = service.gatherInput(TUV100, AS_OF_DATE, Map.of(), noResolvedPrices());

    BigDecimal netInvestable =
        result
            .grossPortfolioValue()
            .subtract(result.cashBuffer())
            .subtract(result.liabilities())
            .add(result.receivables());
    BigDecimal securityValue =
        result.positions().stream()
            .map(PositionSnapshot::marketValue)
            .reduce(ZERO, BigDecimal::add);

    assertThat(netInvestable.subtract(securityValue)).isEqualByComparingTo(result.freeCash());
  }

  @Test
  void gatherInput_reservesTheAccrualAndWarns_whenTheFeePolicyDoesNotResolve() {
    var positionDate = AS_OF_DATE;
    given(feeChargedToFundPolicy.resolverFor(TUV100, FeeType.DEPOT))
        .willThrow(new FeePolicyUnresolvedException("No fee policy configured"));
    given(fundPositionRepository.findLatestNavDateByFundAndAsOfDate(TUV100, AS_OF_DATE))
        .willReturn(Optional.of(positionDate));
    given(fundPositionRepository.findByNavDateAndFundAndAccountType(positionDate, TUV100, SECURITY))
        .willReturn(List.of());
    given(fundPositionRepository.findByNavDateAndFundAndAccountType(positionDate, TUV100, CASH))
        .willReturn(List.of());
    given(
            feeAccrualRepository.getAccruedFeesByDateForMonth(
                eq(TUV100), any(), eq(List.of(FeeType.MANAGEMENT)), any()))
        .willReturn(Map.of(AS_OF_DATE.minusDays(1), new BigDecimal("3000")));
    given(
            feeAccrualRepository.getAccruedFeesByDateForMonth(
                eq(TUV100), any(), eq(List.of(FeeType.DEPOT)), any()))
        .willReturn(
            Map.of(
                AS_OF_DATE.minusDays(2),
                new BigDecimal("450"),
                AS_OF_DATE.minusDays(1),
                BigDecimal.TEN));
    given(modelPortfolioAllocationRepository.findLatestByFundAsOf(TUV100, AS_OF_DATE))
        .willReturn(List.of());
    given(fundLimitRepository.findLatestByFundAsOf(TUV100, AS_OF_DATE))
        .willReturn(Optional.of(zeroFundLimit(TUV100)));
    given(positionLimitRepository.findLatestByFundAsOf(TUV100, AS_OF_DATE)).willReturn(List.of());
    given(r45ReportService.getFlowsOn(AS_OF_DATE)).willReturn(Map.of());

    var result = service.gatherInput(TUV100, AS_OF_DATE, Map.of(), noResolvedPrices());

    assertThat(result.liabilityBreakdown().depotFee()).isEqualByComparingTo("460");
    assertThat(result.liabilityBreakdown().managementFee()).isEqualByComparingTo("3000");
    assertThat(result.inputWarnings())
        .extracting(CalculationWarning::type)
        .containsExactly(CalculationWarningType.FEE_POLICY_UNRESOLVED);
  }

  @Test
  void gatherInput_passesOnTheWarningOfAFundFillWhoseCashIsReservedOnlyToBeSafe() {
    var positionDate = AS_OF_DATE;
    var uncertainFill = uncertainFundFill(11L);
    given(fundPositionRepository.findLatestNavDateByFundAndAsOfDate(TUV100, AS_OF_DATE))
        .willReturn(Optional.of(positionDate));
    given(fundPositionRepository.findByNavDateAndFundAndAccountType(positionDate, TUV100, SECURITY))
        .willReturn(List.of());
    given(fundPositionRepository.findByNavDateAndFundAndAccountType(positionDate, TUV100, CASH))
        .willReturn(List.of());
    given(feeAccrualRepository.getAccruedFeesByDateForMonth(eq(TUV100), any(), any(), any()))
        .willReturn(Map.of());
    given(modelPortfolioAllocationRepository.findLatestByFundAsOf(TUV100, AS_OF_DATE))
        .willReturn(List.of());
    given(fundLimitRepository.findLatestByFundAsOf(TUV100, AS_OF_DATE))
        .willReturn(Optional.of(zeroFundLimit(TUV100)));
    given(positionLimitRepository.findLatestByFundAsOf(TUV100, AS_OF_DATE)).willReturn(List.of());
    givenThePendingOrdersLeaveCashUncertainFor(uncertainFill);

    var result = service.gatherInput(TUV100, AS_OF_DATE, Map.of(), noResolvedPrices());

    assertThat(result.inputWarnings()).containsExactly(uncertainFill.warning());
  }

  @Test
  void gatherInput_onTodaysSebBalanceWarnsOfNoFundFillTheBankAlreadySettled() {
    givenTodaysBalance(
        TUV100,
        "600000",
        new TradeSettlementsInTheBalance(
            List.of(
                new SettledInTheBalance.AgainstTheReportRows(
                    new TradeSettlementBooking(
                        TUV100,
                        UUID.randomUUID(),
                        "FUND-SELL",
                        "IE00BFG1TM61",
                        AS_OF_DATE,
                        new BigDecimal("50000"),
                        new BigDecimal("1000")),
                    11L,
                    InPositionReport.SHOWN_SO_THE_REPORT_CARRIES_ITS_CASH))));
    given(r45ReportService.getRowsOn(TUV100, AS_OF_DATE)).willReturn(Optional.of(List.of()));
    given(gatewayNetting.r45(any(), any())).willReturn(new Netted<>(ZERO, ZERO));
    var settled = uncertainFundFill(11L);
    var notSettled = uncertainFundFill(12L);
    givenThePendingOrdersLeaveCashUncertainFor(settled, notSettled);

    var result = service.gatherInput(TUV100, AS_OF_DATE, Map.of(), noResolvedPrices());

    assertThat(result.inputWarnings())
        .filteredOn(warning -> warning.type() == CalculationWarningType.UNCERTAIN_FUND_FILL)
        .containsExactly(notSettled.warning());
  }

  @Test
  void gatherInput_onTodaysSebBalanceWarnsOfACreditNettedThoughTheReportMayLackIt() {
    givenTodaysBalance(
        TUV100,
        "600000",
        new TradeSettlementsInTheBalance(
            List.of(
                new SettledInTheBalance.AgainstTheReportRows(
                    new TradeSettlementBooking(
                        TUV100,
                        UUID.randomUUID(),
                        "FUND-SELL",
                        "IE00BFG1TM61",
                        AS_OF_DATE,
                        new BigDecimal("50000"),
                        new BigDecimal("1000")),
                    11L,
                    InPositionReport
                        .MAYBE_SHOWN_SO_A_PURCHASE_IS_RESERVED_AND_A_SALE_NOT_COUNTED))));
    given(
            fundPositionRepository.findByNavDateAndFundAndAccountType(
                AS_OF_DATE, TUV100, RECEIVABLES))
        .willReturn(
            List.of(
                custodianRow(RECEIVABLES, "Total receivables of unsettled transactions", "80000")));
    given(fundPositionRepository.findByNavDateAndFundAndAccountType(AS_OF_DATE, TUV100, LIABILITY))
        .willReturn(List.of());
    given(r45ReportService.getRowsOn(TUV100, AS_OF_DATE)).willReturn(Optional.of(List.of()));
    given(gatewayNetting.r45(any(), any())).willReturn(new Netted<>(ZERO, ZERO));

    var result = service.gatherInput(TUV100, AS_OF_DATE, Map.of(), noResolvedPrices());

    assertThat(result.inputWarnings())
        .filteredOn(warning -> warning.type() == CalculationWarningType.UNCERTAIN_FUND_FILL)
        .extracting(CalculationWarning::message)
        .singleElement()
        .asString()
        .endsWith("references=[FUND-SELL], amount=50000.00");
  }

  private void givenThePendingOrdersLeaveCashUncertainFor(CashLeftUncertain... fills) {
    given(
            pendingOrderImpactService.calculate(
                eq(TUV100), eq(AS_OF_DATE), any(), any(), any(), any()))
        .willReturn(
            new PendingOrderImpact(
                new BigDecimal("2716594"),
                ZERO,
                Map.of(),
                Map.of(),
                ZERO,
                ZERO,
                Map.of(),
                Map.of(),
                Map.of(),
                List.of(fills)));
  }

  private static CashLeftUncertain uncertainFundFill(Long executionId) {
    return new CashLeftUncertain(
        TransactionOrder.builder()
            .fund(TUV100)
            .instrumentIsin("IE00BFG1TM61")
            .transactionType(TransactionType.SELL)
            .instrumentType(InstrumentType.FUND)
            .build(),
        TransactionExecution.builder()
            .id(executionId)
            .brokerTransactionId("FUND-SELL-" + executionId)
            .totalConsideration(new BigDecimal("50000"))
            .reportedDate(AS_OF_DATE)
            .build());
  }

  @Test
  void gatherInput_reservesOnlyTheUnresolvedDays_whenTheFeePolicyHasAGap() {
    var positionDate = AS_OF_DATE;
    given(feeChargedToFundPolicy.resolverFor(TUV100, FeeType.DEPOT))
        .willReturn(
            new FeeChargedToFundPolicy.Resolver(
                TUV100,
                FeeType.DEPOT,
                List.of(
                    new FeeChargedToFundPolicy.Policy(
                        false, LocalDate.of(2020, 1, 1), AS_OF_DATE.minusDays(2)))));
    given(feeChargedToFundPolicy.resolverFor(TUV100, FeeType.MANAGEMENT))
        .willReturn(neverCharged(TUV100, FeeType.MANAGEMENT));
    given(fundPositionRepository.findLatestNavDateByFundAndAsOfDate(TUV100, AS_OF_DATE))
        .willReturn(Optional.of(positionDate));
    given(fundPositionRepository.findByNavDateAndFundAndAccountType(positionDate, TUV100, SECURITY))
        .willReturn(List.of());
    given(fundPositionRepository.findByNavDateAndFundAndAccountType(positionDate, TUV100, CASH))
        .willReturn(List.of());
    given(
            feeAccrualRepository.getAccruedFeesByDateForMonth(
                eq(TUV100), any(), eq(List.of(FeeType.MANAGEMENT)), any()))
        .willReturn(Map.of(AS_OF_DATE.minusDays(1), new BigDecimal("3000")));
    given(
            feeAccrualRepository.getAccruedFeesByDateForMonth(
                eq(TUV100), any(), eq(List.of(FeeType.DEPOT)), any()))
        .willReturn(
            Map.of(
                AS_OF_DATE.minusDays(2),
                new BigDecimal("450"),
                AS_OF_DATE.minusDays(1),
                BigDecimal.TEN));
    given(modelPortfolioAllocationRepository.findLatestByFundAsOf(TUV100, AS_OF_DATE))
        .willReturn(List.of());
    given(fundLimitRepository.findLatestByFundAsOf(TUV100, AS_OF_DATE))
        .willReturn(Optional.of(zeroFundLimit(TUV100)));
    given(positionLimitRepository.findLatestByFundAsOf(TUV100, AS_OF_DATE)).willReturn(List.of());
    given(r45ReportService.getFlowsOn(AS_OF_DATE)).willReturn(Map.of());

    var result = service.gatherInput(TUV100, AS_OF_DATE, Map.of(), noResolvedPrices());

    assertThat(result.liabilityBreakdown().depotFee()).isEqualByComparingTo("10");
    assertThat(result.liabilityBreakdown().managementFee()).isEqualByComparingTo("0");
    assertThat(result.inputWarnings())
        .extracting(CalculationWarning::type)
        .containsExactly(CalculationWarningType.FEE_POLICY_UNRESOLVED);
  }

  @Test
  void gatherInput_warnsOncePerFeeType_whenNeitherFeePolicyResolves() {
    var positionDate = AS_OF_DATE;
    given(feeChargedToFundPolicy.resolverFor(TUV100, FeeType.DEPOT))
        .willThrow(new FeePolicyUnresolvedException("No fee policy configured"));
    given(feeChargedToFundPolicy.resolverFor(TUV100, FeeType.MANAGEMENT))
        .willThrow(new FeePolicyUnresolvedException("No fee policy configured"));
    given(fundPositionRepository.findLatestNavDateByFundAndAsOfDate(TUV100, AS_OF_DATE))
        .willReturn(Optional.of(positionDate));
    given(fundPositionRepository.findByNavDateAndFundAndAccountType(positionDate, TUV100, SECURITY))
        .willReturn(List.of());
    given(fundPositionRepository.findByNavDateAndFundAndAccountType(positionDate, TUV100, CASH))
        .willReturn(List.of());
    given(
            feeAccrualRepository.getAccruedFeesByDateForMonth(
                eq(TUV100), any(), eq(List.of(FeeType.MANAGEMENT)), any()))
        .willReturn(Map.of(AS_OF_DATE.minusDays(1), new BigDecimal("3000")));
    given(
            feeAccrualRepository.getAccruedFeesByDateForMonth(
                eq(TUV100), any(), eq(List.of(FeeType.DEPOT)), any()))
        .willReturn(Map.of(AS_OF_DATE.minusDays(1), BigDecimal.TEN));
    given(modelPortfolioAllocationRepository.findLatestByFundAsOf(TUV100, AS_OF_DATE))
        .willReturn(List.of());
    given(fundLimitRepository.findLatestByFundAsOf(TUV100, AS_OF_DATE))
        .willReturn(Optional.of(zeroFundLimit(TUV100)));
    given(positionLimitRepository.findLatestByFundAsOf(TUV100, AS_OF_DATE)).willReturn(List.of());
    given(r45ReportService.getFlowsOn(AS_OF_DATE)).willReturn(Map.of());

    var result = service.gatherInput(TUV100, AS_OF_DATE, Map.of(), noResolvedPrices());

    assertThat(result.liabilityBreakdown().depotFee()).isEqualByComparingTo("10");
    assertThat(result.liabilityBreakdown().managementFee()).isEqualByComparingTo("3000");
    assertThat(result.inputWarnings())
        .extracting(CalculationWarning::type)
        .containsExactly(
            CalculationWarningType.FEE_POLICY_UNRESOLVED,
            CalculationWarningType.FEE_POLICY_UNRESOLVED);
  }

  private static FeeChargedToFundPolicy.Resolver alwaysCharged(TulevaFund fund, FeeType feeType) {
    return resolver(fund, feeType, true);
  }

  private static FeeChargedToFundPolicy.Resolver neverCharged(TulevaFund fund, FeeType feeType) {
    return resolver(fund, feeType, false);
  }

  private static FeeChargedToFundPolicy.Resolver resolver(
      TulevaFund fund, FeeType feeType, boolean chargedToFund) {
    return new FeeChargedToFundPolicy.Resolver(
        fund,
        feeType,
        List.of(new FeeChargedToFundPolicy.Policy(chargedToFund, LocalDate.of(2000, 1, 1), null)));
  }
}
