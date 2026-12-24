package ee.tuleva.onboarding.investment.fees.ocf;

import static ee.tuleva.onboarding.investment.fees.FeeType.DEPOT;
import static ee.tuleva.onboarding.investment.fees.FeeType.MANAGEMENT;
import static ee.tuleva.onboarding.tulevafund.TulevaFund.*;
import static java.math.BigDecimal.ZERO;
import static java.math.RoundingMode.HALF_UP;
import static java.util.Arrays.stream;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.then;
import static org.mockito.BDDMockito.willReturn;
import static org.mockito.Mockito.*;

import ee.tuleva.onboarding.deadline.PublicHolidays;
import ee.tuleva.onboarding.investment.fees.*;
import ee.tuleva.onboarding.investment.fees.FeeChargedToFundPolicy;
import ee.tuleva.onboarding.investment.fees.ocf.OcfCalculationService.TransactionCost;
import ee.tuleva.onboarding.investment.fees.ocf.OcfRunOutcome.Computed;
import ee.tuleva.onboarding.investment.fees.ocf.OcfRunOutcome.Failed;
import ee.tuleva.onboarding.investment.fees.rate.AgreementPeriod;
import ee.tuleva.onboarding.investment.fees.rate.ApplicableRate;
import ee.tuleva.onboarding.investment.fees.rate.DailyRates;
import ee.tuleva.onboarding.investment.fees.rate.InstrumentOcfService;
import ee.tuleva.onboarding.investment.fees.rate.InstrumentRate;
import ee.tuleva.onboarding.investment.fees.rate.RateBasis;
import ee.tuleva.onboarding.investment.fees.rate.RebateKind;
import ee.tuleva.onboarding.investment.transaction.TransactionExecutionRepository;
import ee.tuleva.onboarding.ledger.BankCharges;
import ee.tuleva.onboarding.savings.FundNavQueryService;
import ee.tuleva.onboarding.savings.fund.nav.NavAccountLine;
import ee.tuleva.onboarding.savings.fund.nav.NavCalculation;
import ee.tuleva.onboarding.tulevafund.TulevaFund;
import java.math.BigDecimal;
import java.sql.Date;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;
import java.util.UUID;
import java.util.stream.Stream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.Spy;
import org.mockito.junit.jupiter.MockitoExtension;
import tools.jackson.databind.json.JsonMapper;

@ExtendWith(MockitoExtension.class)
class OcfCalculationServiceTest {

  @Mock private FeeRateRepository feeRateRepository;
  @Mock private DepotRateResolver depotRateResolver;
  @Mock private InstrumentOcfService instrumentOcfService;
  @Mock private TransactionExecutionRepository transactionExecutionRepository;
  @Mock private OcfSnapshotRepository ocfSnapshotRepository;
  @Mock private FundNavQueryService fundNavQueryService;
  @Mock private OcfNotifier ocfNotifier;
  @Mock private UnderlyingFeeCapCheck underlyingFeeCapCheck;

  @Mock(strictness = Mock.Strictness.LENIENT)
  private FeeChargedToFundPolicy feeChargedToFundPolicy;

  @Mock(strictness = Mock.Strictness.LENIENT)
  private HistoricalTransactionFeeRepository historicalTransactionFeeRepository;

  @Mock(strictness = Mock.Strictness.LENIENT)
  private UnderlyingWeights underlyingWeights;

  @Mock(strictness = Mock.Strictness.LENIENT)
  private KidComparisons kidComparisons;

  @Mock(strictness = Mock.Strictness.LENIENT)
  private BankChargesCalculator bankChargesCalculator;

  @Spy private OcfJson ocfJson = new OcfJson(JsonMapper.builder().build());

  @Spy private MonthEndNavCheck monthEndNavCheck = new MonthEndNavCheck(PUBLIC_HOLIDAYS);

  @InjectMocks private OcfCalculationService service;

  @BeforeEach
  void defaultFeesChargedToFund() {
    given(feeChargedToFundPolicy.chargedToFund(any(), any(), any())).willReturn(true);
  }

  @BeforeEach
  void noKidIsRecordedByDefault() {
    given(kidComparisons.atTheMonthEndOf(any(), any()))
        .willAnswer(
            invocation -> new KidComparison(PublishedPrecision.forANewKid(), null, null, false));
  }

  @BeforeEach
  void theMonthEndIsRepresentativeByDefault() {
    given(underlyingWeights.of(any(), any(), any()))
        .willAnswer(
            invocation ->
                atMonthEnd(
                    invocation.<YearMonth>getArgument(1).atEndOfMonth(),
                    invocation.getArgument(2)));
  }

  @BeforeEach
  void eachRateOfTheMonthHoldsThroughoutTheMonthByDefault() {
    lenient()
        .when(instrumentOcfService.dailyRatesFor(any()))
        .thenAnswer(
            invocation -> {
              YearMonth month = invocation.getArgument(0);
              return throughout(month, instrumentOcfService.ratesFor(month));
            });
  }

  private static DailyRates throughout(YearMonth month, Map<String, InstrumentRate> rates) {
    return new DailyRates(
        month,
        rates.values().stream()
            .map(
                rate ->
                    new AgreementPeriod(
                        rate.id(), rate.isin(), rate.publishedOcf(), month.atDay(1), null))
            .toList(),
        rates.values().stream()
            .collect(java.util.stream.Collectors.toMap(InstrumentRate::id, rate -> rate)));
  }

  private static ApplicableRate applicable(InstrumentRate rate) {
    return new ApplicableRate(
        rate.isin(),
        rate.id(),
        rate.id(),
        rate.publishedOcf(),
        rate.netOcf(),
        rate.rateBasis(),
        rate.fallbackReason());
  }

  private static UnderlyingWeights.Weights atMonthEnd(
      LocalDate monthEnd, NavCalculation calculation) {
    var aum = calculation.assetsUnderManagement();
    var securities =
        calculation.securityLines().stream()
            .map(NavAccountLine::value)
            .reduce(ZERO, BigDecimal::add);
    return new UnderlyingWeights.Weights(
        UnderlyingWeightBasis.MONTH_END,
        List.of(
            new UnderlyingWeights.DayWeights(
                monthEnd, OcfHolding.weightsOf(calculation.securityLines(), aum))),
        securities.divide(aum, OcfHolding.WEIGHT_SCALE, HALF_UP),
        null);
  }

  @BeforeEach
  void noBankChargesByDefault() {
    given(bankChargesCalculator.costOver(any(), any())).willReturn(NO_BANK_CHARGES);
  }

  @BeforeEach
  void noSwedbankEraFeesByDefault() {
    given(historicalTransactionFeeRepository.sumForFundBetween(any(), any(), any()))
        .willReturn(ZERO);
  }

  private static final PublicHolidays PUBLIC_HOLIDAYS = new PublicHolidays();
  private static final YearMonth MONTH = YearMonth.of(2026, 4);
  private static final LocalDate MONTH_END = MONTH.atEndOfMonth();
  private static final LocalDate WORKING_DAY_BEFORE_THE_MONTHS_LAST_WORKING_DAY =
      PUBLIC_HOLIDAYS.previousWorkingDay(PUBLIC_HOLIDAYS.lastWorkingDayOf(MONTH));
  private static final String ISIN = "XX0000000001";
  private static final UUID CALCULATION_ID =
      UUID.fromString("00000000-0000-4000-8000-000000000001");
  private static final ZoneId ESTONIAN_ZONE = ZoneId.of("Europe/Tallinn");
  private static final LocalDate TRAILING_YEAR_START = MONTH_END.minusYears(1).plusDays(1);
  private static final LocalDate FIRST_NAV_DATE_IN_WINDOW = MONTH_END.minusMonths(3);
  private static final BankChargesCost NO_BANK_CHARGES =
      new BankChargesCost(ZERO, TRAILING_YEAR_START, new BankCharges(ZERO, ZERO), List.of());

  private static NavAccountLine securityLine(String isin, BigDecimal marketValue) {
    return new NavAccountLine("SECURITY", isin, isin, null, null, marketValue, null);
  }

  private static NavAccountLine unitsLine(BigDecimal marketValue) {
    return new NavAccountLine("UNITS", "UNITS", null, null, null, marketValue, null);
  }

  private void givenRate(BigDecimal netOcf) {
    given(instrumentOcfService.ratesFor(MONTH)).willReturn(rates(rate(ISIN, netOcf)));
  }

  private void givenPublishedCalculation(TulevaFund fund, NavAccountLine... lines) {
    givenTheLatestPublishedCalculationIsOn(MONTH_END, fund, lines);
  }

  private void givenTheLatestPublishedCalculationIsOn(
      LocalDate navDate, TulevaFund fund, NavAccountLine... lines) {
    given(fundNavQueryService.findLatestPublishedNavDateOnOrBefore(fund.getCode(), MONTH_END))
        .willReturn(Optional.of(navDate));
    given(fundNavQueryService.findPublishedCalculation(fund.getCode(), navDate))
        .willReturn(Optional.of(new NavCalculation(CALCULATION_ID, Instant.EPOCH, List.of(lines))));
  }

  @Test
  void calculateOcfSumsAllComponents() {
    var fund = TUK75;
    setupManagementFee(fund, new BigDecimal("0.0034"));
    setupDepotFee(fund, ZERO);
    setupNoInstrumentFees();
    setupNoTransactionCosts(fund);

    var result = service.calculateOcf(fund, MONTH);

    assertThat(result.managementFeeRate()).isEqualByComparingTo(new BigDecimal("0.0034"));
    assertThat(result.depotFeeRate()).isEqualByComparingTo(ZERO);
    assertThat(result.totalOcf()).isEqualByComparingTo(new BigDecimal("0.0034"));
    verify(ocfSnapshotRepository).save(any(), any());
  }

  @Test
  void depotFeeStaysOutOfTheOcfWhenTheFundIsNotChargedIt() {
    var fund = TUK75;
    given(feeChargedToFundPolicy.chargedToFund(fund, DEPOT, MONTH_END)).willReturn(false);
    setupManagementFee(fund, new BigDecimal("0.0034"));
    setupNoInstrumentFees();
    setupNoTransactionCosts(fund);

    var result = service.calculateOcf(fund, MONTH);

    assertThat(result.depotFeeRate()).isEqualByComparingTo(ZERO);
    assertThat(result.totalOcf()).isEqualByComparingTo(new BigDecimal("0.0034"));
    verifyNoInteractions(depotRateResolver);
  }

  @Test
  void calculateOcfWithAllFourComponents() {
    var fund = TUK75;
    setupManagementFee(fund, new BigDecimal("0.0034"));
    setupDepotFee(fund, new BigDecimal("0.0010"));

    given(instrumentOcfService.ratesFor(MONTH))
        .willReturn(rates(rate(ISIN, new BigDecimal("0.0007"))));
    givenPublishedCalculation(
        fund,
        securityLine(ISIN, new BigDecimal("100000000")),
        unitsLine(new BigDecimal("100000000")));

    given(
            transactionExecutionRepository.sumSettlementFeesForFundAndPeriod(
                eq(fund.getCode()), any(), any()))
        .willReturn(new BigDecimal("50000"));
    given(
            fundNavQueryService.findPublishedNavDatesBetween(
                fund.getCode(), MONTH_END.minusYears(1).plusDays(1), MONTH_END))
        .willReturn(List.of(MONTH_END.minusDays(30), MONTH_END));
    given(fundNavQueryService.findAum(eq(fund.getCode()), any()))
        .willReturn(new BigDecimal("100000000"));

    var result = service.calculateOcf(fund, MONTH);

    assertThat(result.managementFeeRate()).isEqualByComparingTo(new BigDecimal("0.0034"));
    assertThat(result.depotFeeRate()).isEqualByComparingTo(new BigDecimal("0.0010"));
    assertThat(result.underlyingFundCost()).isEqualByComparingTo(new BigDecimal("0.0007"));
    assertThat(result.transactionCostRate().signum()).isGreaterThan(0);
    assertThat(result.totalOcf().signum()).isGreaterThan(0);
    verify(ocfSnapshotRepository)
        .save(
            result,
            List.of(
                new OcfHolding(
                    new BigDecimal("1.000000000000"),
                    applicable(rate(ISIN, new BigDecimal("0.0007"))))));
  }

  @Test
  void underlyingFundCostWeighsInstrumentsByShareOfTotalNav() {
    var fund = TUK75;
    setupManagementFee(fund, ZERO);
    setupDepotFee(fund, ZERO);
    setupNoTransactionCosts(fund);

    given(instrumentOcfService.ratesFor(MONTH))
        .willReturn(rates(rate(ISIN, new BigDecimal("0.0010"))));
    givenPublishedCalculation(
        fund,
        securityLine(ISIN, new BigDecimal("80000000")),
        unitsLine(new BigDecimal("100000000")));

    var result = service.calculateOcf(fund, MONTH);

    // 80M of securities inside a 100M NAV: weight 0.8, not 1.0 of the securities sleeve.
    // The 20M of cash bears no underlying fund fee and correctly dilutes the cost.
    assertThat(result.underlyingFundCost()).isEqualByComparingTo(new BigDecimal("0.0008"));
  }

  @Test
  void underlyingFundCostIsKeptOnBothTheGrossAndTheNetRebateBasis() {
    var fund = TUK75;
    setupManagementFee(fund, ZERO);
    setupDepotFee(fund, ZERO);
    setupNoTransactionCosts(fund);

    given(instrumentOcfService.ratesFor(MONTH))
        .willReturn(rates(rate(ISIN, new BigDecimal("0.0020"), new BigDecimal("0.0015"))));
    givenPublishedCalculation(
        fund,
        securityLine(ISIN, new BigDecimal("100000000")),
        unitsLine(new BigDecimal("100000000")));

    var result = service.calculateOcf(fund, MONTH);

    assertThat(result.underlyingFundCostGross()).isEqualByComparingTo(new BigDecimal("0.0020"));
    assertThat(result.underlyingFundCostNet()).isEqualByComparingTo(new BigDecimal("0.0015"));
    assertThat(result.rebateBasis()).isEqualTo(RebateBasis.NET);
    assertThat(result.underlyingFundCost()).isEqualByComparingTo(new BigDecimal("0.0015"));
  }

  @Test
  void aSnapshotNamesTheMethodologyThatProducedIt() {
    var fund = TUK75;
    setupManagementFee(fund, ZERO);
    setupDepotFee(fund, ZERO);
    setupNoTransactionCosts(fund);
    setupNoInstrumentFees();
    givenPublishedCalculation(fund, unitsLine(new BigDecimal("100000000")));

    var result = service.calculateOcf(fund, MONTH);

    assertThat(result.methodology()).isEqualTo(OcfMethodology.EX_ANTE_NET_ASSETS_V3);
  }

  @Test
  void aSnapshotAssertsTheCostCategoriesItLeavesOut() {
    var fund = TUK75;
    setupManagementFee(fund, ZERO);
    setupDepotFee(fund, ZERO);
    setupNoTransactionCosts(fund);
    setupNoInstrumentFees();
    givenPublishedCalculation(fund, unitsLine(new BigDecimal("100000000")));

    var result = service.calculateOcf(fund, MONTH);

    // CESR/10-674 p 5 leaves these out of the ongoing charges figure. Their absence is an
    // assertion, not an accident, so the snapshot says so rather than staying silent.
    assertThat(result.checks())
        .contains("ENTRY_CHARGES")
        .contains("EXIT_CHARGES")
        .contains("PERFORMANCE_FEES")
        .contains("DERIVATIVE_HOLDING_COSTS")
        .contains("SOFT_COMMISSIONS");
  }

  @Test
  void theOverdraftInterestAFundPaysIsCountedSoItIsNotListedAsLeftOut() {
    var fund = TUK75;
    setupManagementFee(fund, ZERO);
    setupDepotFee(fund, ZERO);
    setupNoTransactionCosts(fund);
    setupNoInstrumentFees();
    givenPublishedCalculation(fund, unitsLine(new BigDecimal("100000000")));

    var result = service.calculateOcf(fund, MONTH);

    assertThat(result.checks()).doesNotContain("BORROWING_INTEREST");
  }

  @Test
  void transactionCostDividesByAverageNavAndNotBySecuritiesAlone() {
    var fund = TUK75;
    // Spans the whole trailing year, so annualisation is a no-op and this pins the denominator
    // alone: average NAV, not the securities sleeve.
    var earlier = MONTH_END.minusYears(1).plusDays(1);
    given(
            fundNavQueryService.findPublishedNavDatesBetween(
                fund.getCode(), MONTH_END.minusYears(1).plusDays(1), MONTH_END))
        .willReturn(List.of(earlier, MONTH_END));
    given(fundNavQueryService.findAum(fund.getCode(), earlier))
        .willReturn(new BigDecimal("90000000"));
    given(fundNavQueryService.findAum(fund.getCode(), MONTH_END))
        .willReturn(new BigDecimal("110000000"));
    given(
            transactionExecutionRepository.sumSettlementFeesForFundAndPeriod(
                eq(fund.getCode()), any(), any()))
        .willReturn(new BigDecimal("50000"));

    var rate = service.getTransactionCost(fund, MONTH_END).rate();

    // 50 000 / average NAV of 100M. Dividing by the securities sleeve would inflate the rate by
    // the cash share, the same error the underlying fund cost carried.
    assertThat(rate).isEqualByComparingTo(new BigDecimal("0.0005"));
  }

  @Test
  void tkf100WeighsByPublishedNavLikeEveryOtherFund() {
    var fund = TKF100;
    setupManagementFee(fund, new BigDecimal("0.0034"));
    setupDepotFee(fund, ZERO);
    setupNoTransactionCosts(fund);

    given(instrumentOcfService.ratesFor(MONTH))
        .willReturn(
            rates(
                rate("XX0000000002", new BigDecimal("0.0007")),
                rate("XX0000000003", new BigDecimal("0.0016"))));
    givenPublishedCalculation(
        fund,
        securityLine("XX0000000002", new BigDecimal("600000")),
        securityLine("XX0000000003", new BigDecimal("400000")),
        unitsLine(new BigDecimal("1250000")));

    var result = service.calculateOcf(fund, MONTH);

    // The model portfolio assumed 100% invested: 0.60 * 0.0007 + 0.40 * 0.0016 = 0.00106.
    // Against the published NAV the fund is 80% invested, so the real weights are 0.48 and 0.32.
    assertThat(result.underlyingFundCost()).isEqualByComparingTo(new BigDecimal("0.000848"));
  }

  @Test
  void depotFeeComesFromTheSharedResolverSoItCannotDifferFromTheAccrual() {
    given(depotRateResolver.resolveRate(TUK75, MONTH_END))
        .willReturn(DepotRate.flat(new BigDecimal("0.0009")));

    var rate = service.getDepotFee(TUK75, MONTH_END).rate();

    assertThat(rate).isEqualByComparingTo(new BigDecimal("0.0009"));
  }

  @Test
  void depotFeeIsZeroWhenTheResolverFindsNoRate() {
    given(depotRateResolver.resolveRate(TUV100, MONTH_END)).willReturn(DepotRate.none());

    var rate = service.getDepotFee(TUV100, MONTH_END).rate();

    assertThat(rate).isEqualByComparingTo(ZERO);
  }

  @Test
  void depotFeeAsksForNoRateAtAllWhenTheFundDoesNotBearIt() {
    given(feeChargedToFundPolicy.chargedToFund(TUV100, DEPOT, MONTH_END)).willReturn(false);

    var rate = service.getDepotFee(TUV100, MONTH_END).rate();

    assertThat(rate).isEqualByComparingTo(ZERO);
    verifyNoInteractions(depotRateResolver);
  }

  @Test
  void managementFeeReturnsZeroWhenNotFound() {
    given(feeRateRepository.findValidRate(TUK75, MANAGEMENT, MONTH_END))
        .willReturn(Optional.empty());

    var rate = service.getManagementFee(TUK75, MONTH_END).rate();

    assertThat(rate).isEqualByComparingTo(ZERO);
  }

  @Test
  void anEmptyRateTableFailsTheSameWayAsASingleMissingRate() {
    given(instrumentOcfService.ratesFor(MONTH)).willReturn(Map.of());
    givenPublishedCalculation(
        TUK75,
        securityLine(ISIN, new BigDecimal("100000000")),
        unitsLine(new BigDecimal("100000000")));

    assertThatThrownBy(() -> service.getUnderlyingFundCost(TUK75, MONTH_END))
        .isInstanceOf(MissingInstrumentRateException.class);
  }

  @Test
  void underlyingFundCostReturnsZeroWhenNoNavDate() {
    givenRate(new BigDecimal("0.0007"));
    given(fundNavQueryService.findLatestPublishedNavDateOnOrBefore(TUK75.getCode(), MONTH_END))
        .willReturn(Optional.empty());

    var cost = service.getUnderlyingFundCost(TUK75, MONTH_END).rate();

    assertThat(cost).isEqualByComparingTo(ZERO);
  }

  @Test
  void underlyingFundCostReturnsZeroWhenTheCalculationWasNeverPublished() {
    givenRate(new BigDecimal("0.0007"));
    given(fundNavQueryService.findLatestPublishedNavDateOnOrBefore(TUK75.getCode(), MONTH_END))
        .willReturn(Optional.of(MONTH_END));
    given(fundNavQueryService.findPublishedCalculation(TUK75.getCode(), MONTH_END))
        .willReturn(Optional.empty());

    var cost = service.getUnderlyingFundCost(TUK75, MONTH_END).rate();

    assertThat(cost).isEqualByComparingTo(ZERO);
  }

  @Test
  void underlyingFundCostReturnsZeroWhenNoSecurityLines() {
    givenRate(new BigDecimal("0.0007"));
    givenPublishedCalculation(TUK75, unitsLine(new BigDecimal("100000000")));

    var cost = service.getUnderlyingFundCost(TUK75, MONTH_END).rate();

    assertThat(cost).isEqualByComparingTo(ZERO);
  }

  @Test
  void underlyingFundCostReturnsZeroWhenAumIsZero() {
    givenRate(new BigDecimal("0.0007"));
    givenPublishedCalculation(
        TUK75, securityLine(ISIN, new BigDecimal("100000000")), unitsLine(ZERO));

    var cost = service.getUnderlyingFundCost(TUK75, MONTH_END).rate();

    assertThat(cost).isEqualByComparingTo(ZERO);
  }

  @Test
  void tkf100ReturnsZeroWhenNoPublishedCalculation() {
    given(instrumentOcfService.ratesFor(MONTH))
        .willReturn(rates(rate("XX0000000002", new BigDecimal("0.0007"))));
    given(fundNavQueryService.findLatestPublishedNavDateOnOrBefore(TKF100.getCode(), MONTH_END))
        .willReturn(Optional.empty());

    var cost = service.getUnderlyingFundCost(TKF100, MONTH_END).rate();

    assertThat(cost).isEqualByComparingTo(ZERO);
  }

  @Test
  void aHeldInstrumentWithNoRateFailsInsteadOfCountingAsFree() {
    givenRate(new BigDecimal("0.0007"));
    givenPublishedCalculation(
        TUK75,
        securityLine(ISIN, new BigDecimal("500000")),
        securityLine("XX0000000009", new BigDecimal("500000")),
        unitsLine(new BigDecimal("1000000")));

    assertThatThrownBy(() -> service.getUnderlyingFundCost(TUK75, MONTH_END).rate())
        .isInstanceOf(MissingInstrumentRateException.class)
        .hasMessageContaining("XX0000000009");
  }

  @Test
  void aHoldingWithNoIsinFailsTheSameWay() {
    givenRate(new BigDecimal("0.0007"));
    givenPublishedCalculation(
        TUK75,
        securityLine(ISIN, new BigDecimal("500000")),
        new NavAccountLine("SECURITY", "?", null, null, null, new BigDecimal("500000"), null),
        unitsLine(new BigDecimal("1000000")));

    assertThatThrownBy(() -> service.getUnderlyingFundCost(TUK75, MONTH_END).rate())
        .isInstanceOf(MissingInstrumentRateException.class);
  }

  @Test
  void transactionCostReturnsZeroWhenNoTransactions() {
    given(
            transactionExecutionRepository.sumSettlementFeesForFundAndPeriod(
                eq(TUK75.getCode()), any(), any()))
        .willReturn(ZERO);

    var cost = service.getTransactionCost(TUK75, MONTH_END).rate();

    assertThat(cost).isEqualByComparingTo(ZERO);
  }

  @Test
  void anUnrepresentativeMonthEndWeighsTheUnderlyingFundsByTheirMonthAverageAndSaysSo() {
    givenRate(new BigDecimal("0.0010"));
    var calculation =
        new NavCalculation(
            CALCULATION_ID,
            Instant.EPOCH,
            List.of(
                securityLine(ISIN, new BigDecimal("940000")),
                unitsLine(new BigDecimal("1000000"))));
    given(fundNavQueryService.findLatestPublishedNavDateOnOrBefore(TUK75.getCode(), MONTH_END))
        .willReturn(Optional.of(MONTH_END));
    given(fundNavQueryService.findPublishedCalculation(TUK75.getCode(), MONTH_END))
        .willReturn(Optional.of(calculation));
    given(underlyingWeights.of(TUK75, MONTH, calculation))
        .willReturn(
            new UnderlyingWeights.Weights(
                UnderlyingWeightBasis.MONTH_AVERAGE,
                List.of(
                    new UnderlyingWeights.DayWeights(
                        MONTH_END.minusDays(1),
                        new TreeMap<>(Map.of(ISIN, new BigDecimal("1.000000000000")))),
                    new UnderlyingWeights.DayWeights(
                        MONTH_END, new TreeMap<>(Map.of(ISIN, new BigDecimal("0.940000000000"))))),
                new BigDecimal("0.940000000000"),
                new BigDecimal("0.970000000000")));

    var cost = service.getUnderlyingFundCost(TUK75, MONTH_END);

    assertThat(cost.rate()).isEqualByComparingTo("0.00097");
    assertThat(cost.weightBasis()).isEqualTo(UnderlyingWeightBasis.MONTH_AVERAGE);
    assertThat(cost.investedRatioMonthEnd()).isEqualByComparingTo("0.94");
    assertThat(cost.investedRatioMonthAverage()).isEqualByComparingTo("0.97");
    assertThat(cost.holdings())
        .containsExactly(
            new OcfHolding(
                new BigDecimal("0.970000000000"),
                applicable(rate(ISIN, new BigDecimal("0.0010")))));
  }

  @Test
  void transactionCostAddsTheSwedbankEraFeesToTheRegistrysSettlementFees() {
    given(
            fundNavQueryService.findPublishedNavDatesBetween(
                TUK75.getCode(), TRAILING_YEAR_START, MONTH_END))
        .willReturn(List.of(TRAILING_YEAR_START, MONTH_END));
    given(fundNavQueryService.findAum(eq(TUK75.getCode()), any()))
        .willReturn(new BigDecimal("100000000"));
    given(
            transactionExecutionRepository.sumSettlementFeesForFundAndPeriod(
                eq(TUK75.getCode()), any(), any()))
        .willReturn(new BigDecimal("300"));
    given(
            historicalTransactionFeeRepository.sumForFundBetween(
                TUK75, TRAILING_YEAR_START, MONTH_END))
        .willReturn(new BigDecimal("200"));

    var cost = service.getTransactionCost(TUK75, MONTH_END);

    assertThat(cost.fees()).isEqualByComparingTo("500");
    assertThat(cost.rate()).isEqualByComparingTo("0.000005");
  }

  @Test
  void transactionCostWindowStartsAtTheFundsInception() {
    var inception = TKF100.getInceptionDate();
    given(fundNavQueryService.findPublishedNavDatesBetween(TKF100.getCode(), inception, MONTH_END))
        .willReturn(List.of(inception, MONTH_END));
    given(
            transactionExecutionRepository.sumSettlementFeesForFundAndPeriod(
                eq(TKF100.getCode()), any(), any()))
        .willReturn(new BigDecimal("1000"));
    given(fundNavQueryService.findAum(eq(TKF100.getCode()), any()))
        .willReturn(new BigDecimal("100000000"));

    var cost = service.getTransactionCost(TKF100, MONTH_END).rate();

    assertThat(cost.signum()).isGreaterThan(0);
    verify(transactionExecutionRepository)
        .sumSettlementFeesForFundAndPeriod(
            TKF100.getCode(),
            inception.atStartOfDay(ESTONIAN_ZONE).toInstant(),
            MONTH_END.plusDays(1).atStartOfDay(ESTONIAN_ZONE).toInstant());
  }

  @Test
  void aFundYoungerThanAYearIsAnnualisedOverTheDaysSinceItsInception() {
    var inception = TKF100.getInceptionDate();
    given(fundNavQueryService.findPublishedNavDatesBetween(TKF100.getCode(), inception, MONTH_END))
        .willReturn(List.of(inception, MONTH_END));
    given(
            transactionExecutionRepository.sumSettlementFeesForFundAndPeriod(
                eq(TKF100.getCode()), any(), any()))
        .willReturn(new BigDecimal("1000"));
    given(fundNavQueryService.findAum(eq(TKF100.getCode()), any()))
        .willReturn(new BigDecimal("100000000"));

    var cost = service.getTransactionCost(TKF100, MONTH_END).rate();

    // 88 days of life. The period ratio is 1000 / 100M = 0.00001; left unscaled it would be added
    // to three components that are already annual rates, understating the fund's OCF by 88/365.
    assertThat(cost).isEqualByComparingTo(new BigDecimal("0.00004148"));
  }

  @Test
  void aFundOlderThanAYearIsNeverAnnualisedHoweverLateItsPublishedNavHistoryStarts() {
    var periodStart = MONTH_END.minusYears(1).plusDays(1);
    // The nav_report table only reaches back a month here, and the transaction fees of a whole
    // year are measured against it. Anchoring the window on the stored history would cut the
    // numerator down to that month and then scale what remains by 365/30.
    given(fundNavQueryService.findPublishedNavDatesBetween(TUK75.getCode(), periodStart, MONTH_END))
        .willReturn(List.of(MONTH_END.minusMonths(1), MONTH_END));
    given(
            transactionExecutionRepository.sumSettlementFeesForFundAndPeriod(
                eq(TUK75.getCode()), any(), any()))
        .willReturn(new BigDecimal("1000"));
    given(fundNavQueryService.findAum(eq(TUK75.getCode()), any()))
        .willReturn(new BigDecimal("100000000"));

    var cost = service.getTransactionCost(TUK75, MONTH_END).rate();

    assertThat(cost).isEqualByComparingTo(new BigDecimal("0.00001"));
    verify(transactionExecutionRepository)
        .sumSettlementFeesForFundAndPeriod(
            TUK75.getCode(),
            periodStart.atStartOfDay(ESTONIAN_ZONE).toInstant(),
            MONTH_END.plusDays(1).atStartOfDay(ESTONIAN_ZONE).toInstant());
  }

  @Test
  void aPublishingGapDoesNotShortenTheWindowForAFundThatExistedThroughout() {
    var periodStart = MONTH_END.minusYears(1).plusDays(1);
    // Only one published NAV survives in the window. Anchoring on it would annualise a single
    // day's trading by 365; the fund's inception says it lived the whole year.
    given(fundNavQueryService.findPublishedNavDatesBetween(TUK75.getCode(), periodStart, MONTH_END))
        .willReturn(List.of(MONTH_END));
    given(
            transactionExecutionRepository.sumSettlementFeesForFundAndPeriod(
                eq(TUK75.getCode()), any(), any()))
        .willReturn(new BigDecimal("1000"));
    given(fundNavQueryService.findAum(eq(TUK75.getCode()), any()))
        .willReturn(new BigDecimal("100000000"));

    var cost = service.getTransactionCost(TUK75, MONTH_END).rate();

    assertThat(cost).isEqualByComparingTo(new BigDecimal("0.00001"));
  }

  @Test
  void aMonthThatEndsBeforeTheFundExistedHasNoTransactionCost() {
    var monthEndBeforeInception = TKF100.getInceptionDate().minusDays(1);

    var txn = service.getTransactionCost(TKF100, monthEndBeforeInception);

    assertThat(txn.rate()).isEqualByComparingTo(ZERO);
    assertThat(txn.windowStart()).isEqualTo(TKF100.getInceptionDate());
    assertThat(txn.navDates()).isEmpty();
    assertThat(txn.gaps()).isEmpty();
    verifyNoInteractions(transactionExecutionRepository, fundNavQueryService);
  }

  @Test
  void aFullYearOfHistoryIsLeftAtItsObservedRate() {
    var periodStart = MONTH_END.minusYears(1).plusDays(1);
    given(fundNavQueryService.findPublishedNavDatesBetween(TUK75.getCode(), periodStart, MONTH_END))
        .willReturn(List.of(periodStart, MONTH_END));
    given(
            transactionExecutionRepository.sumSettlementFeesForFundAndPeriod(
                eq(TUK75.getCode()), any(), any()))
        .willReturn(new BigDecimal("1000"));
    given(fundNavQueryService.findAum(eq(TUK75.getCode()), any()))
        .willReturn(new BigDecimal("100000000"));

    var cost = service.getTransactionCost(TUK75, MONTH_END).rate();

    assertThat(cost).isEqualByComparingTo(new BigDecimal("0.00001"));
  }

  @Test
  void aFullYearThatContainsALeapDayIsLeftAtItsObservedRate() {
    var leapMonthEnd = LocalDate.of(2028, 3, 31);
    var periodStart = leapMonthEnd.minusYears(1).plusDays(1);
    given(
            fundNavQueryService.findPublishedNavDatesBetween(
                TUK75.getCode(), periodStart, leapMonthEnd))
        .willReturn(List.of(periodStart, leapMonthEnd));
    given(
            transactionExecutionRepository.sumSettlementFeesForFundAndPeriod(
                eq(TUK75.getCode()), any(), any()))
        .willReturn(new BigDecimal("1000"));
    given(fundNavQueryService.findAum(eq(TUK75.getCode()), any()))
        .willReturn(new BigDecimal("100000000"));

    assertThat(service.getTransactionCost(TUK75, leapMonthEnd))
        .isEqualTo(
            new TransactionCost(
                new BigDecimal("0.00001000"),
                periodStart,
                leapMonthEnd,
                new BigDecimal("1000"),
                new BigDecimal("100000000.00000000"),
                List.of(periodStart, leapMonthEnd),
                List.of()));
  }

  @Test
  void transactionCostReturnsZeroWhenZeroAum() {
    given(
            transactionExecutionRepository.sumSettlementFeesForFundAndPeriod(
                eq(TUK75.getCode()), any(), any()))
        .willReturn(new BigDecimal("1000"));
    given(
            fundNavQueryService.findPublishedNavDatesBetween(
                TUK75.getCode(), MONTH_END.minusYears(1).plusDays(1), MONTH_END))
        .willReturn(List.of());

    var cost = service.getTransactionCost(TUK75, MONTH_END).rate();

    assertThat(cost).isEqualByComparingTo(ZERO);
  }

  @Test
  void calculateForAllFundsIsolatesErrors() {
    givenEveryFundButTuk75ComputesWithNothingCharged();

    service.calculateForAllFunds(MONTH);

    verify(ocfSnapshotRepository, times(TulevaFund.values().length - 1)).save(any(), any());
  }

  @Test
  void calculateForAllFundsChecksTheProspectusFeeCapsOfEveryFundItReported() {
    givenEveryFundButTuk75ComputesWithNothingCharged();

    service.calculateForAllFunds(MONTH);

    then(underlyingFeeCapCheck)
        .should()
        .check(
            eq(MONTH),
            argThat(
                outcomes ->
                    outcomes.size() == TulevaFund.values().length
                        && failedFunds(outcomes).equals(List.of(TUK75))));
  }

  @Test
  void calculateForAllFundsReportsWhichFundFailed() {
    givenEveryFundButTuk75ComputesWithNothingCharged();

    service.calculateForAllFunds(MONTH);

    then(ocfNotifier)
        .should()
        .notifyRun(
            eq(MONTH), argThat(outcomes -> failedFunds(outcomes).equals(List.of(TUK75))), any());
  }

  @Test
  void
      calculateForAllFundsHandsEveryRateAppliedInTheMonthToTheNotificationSoItCanNameTheFallbacks() {
    stream(TulevaFund.values()).forEach(this::givenFundComputesWithNothingCharged);
    var fallback =
        new InstrumentRate(
            1L,
            ISIN,
            MONTH,
            new BigDecimal("0.0007"),
            new BigDecimal("0.0007"),
            RateBasis.PUBLISHED_FALLBACK,
            "no volume",
            RebateKind.FIXED_NET);
    given(instrumentOcfService.ratesFor(MONTH)).willReturn(rates(fallback));

    service.calculateForAllFunds(MONTH);

    then(ocfNotifier).should().notifyRun(eq(MONTH), any(), eq(List.of(fallback)));
  }

  private static List<TulevaFund> failedFunds(List<OcfRunOutcome> outcomes) {
    return outcomes.stream().filter(Failed.class::isInstance).map(OcfRunOutcome::fund).toList();
  }

  @Test
  void backfillMonthsReportsEveryFundInEachOfTheMonthsOnceForTheWholeRun() {
    givenEveryFundComputesWithNothingCharged();

    service.backfillMonths(3, clockIn(MONTH));

    then(ocfNotifier)
        .should()
        .notifyBackfill(
            eq(3),
            argThat(
                outcomes ->
                    fundMonths(outcomes)
                        .equals(
                            everyFundIn(
                                MONTH.minusMonths(1),
                                MONTH.minusMonths(2),
                                MONTH.minusMonths(3)))));
    then(ocfNotifier).should(never()).notifyRun(any(), any(), any());
  }

  @Test
  void backfillMonthsComputesMultipleMonths() {
    givenEveryFundComputesWithNothingCharged();

    service.backfillMonths(3, clockIn(MONTH));

    verify(ocfSnapshotRepository, times(3 * TulevaFund.values().length)).save(any(), any());
  }

  private void givenEveryFundComputesWithNothingCharged() {
    stream(TulevaFund.values()).forEach(this::givenFundComputesWithNothingCharged);
    given(instrumentOcfService.ratesFor(any())).willReturn(Map.of());
  }

  private void givenEveryFundButTuk75ComputesWithNothingCharged() {
    stream(TulevaFund.values())
        .filter(fund -> fund != TUK75)
        .forEach(this::givenFundComputesWithNothingCharged);
    given(feeRateRepository.findValidRate(eq(TUK75), eq(MANAGEMENT), any()))
        .willThrow(new RuntimeException("test error"));
    given(instrumentOcfService.ratesFor(any())).willReturn(Map.of());
  }

  private void givenFundComputesWithNothingCharged(TulevaFund fund) {
    given(feeRateRepository.findValidRate(eq(fund), eq(MANAGEMENT), any()))
        .willReturn(Optional.empty());
    given(depotRateResolver.resolveRate(eq(fund), any())).willReturn(DepotRate.none());
    setupNoTransactionCosts(fund);
  }

  private static Clock clockIn(YearMonth month) {
    return Clock.fixed(month.atDay(15).atStartOfDay(ESTONIAN_ZONE).toInstant(), ESTONIAN_ZONE);
  }

  private static List<FundMonth> fundMonths(List<OcfRunOutcome> outcomes) {
    return outcomes.stream()
        .map(outcome -> new FundMonth(outcome.fund(), outcome.month()))
        .toList();
  }

  private static List<FundMonth> everyFundIn(YearMonth... months) {
    return Stream.of(months)
        .flatMap(month -> stream(TulevaFund.values()).map(fund -> new FundMonth(fund, month)))
        .toList();
  }

  private record FundMonth(TulevaFund fund, YearMonth month) {}

  @Test
  void ocfSnapshotFromResultSetMapsAllFields() throws SQLException {
    var rs = mock(ResultSet.class);
    given(rs.getLong("id")).willReturn(42L);
    given(rs.getString("fund_code")).willReturn("TUK75");
    given(rs.getDate("snapshot_month")).willReturn(Date.valueOf("2026-04-01"));
    given(rs.getBigDecimal("management_fee_rate")).willReturn(new BigDecimal("0.0034"));
    given(rs.getBigDecimal("depot_fee_rate")).willReturn(new BigDecimal("0.0010"));
    given(rs.getString("methodology")).willReturn("EX_ANTE_NET_ASSETS_V3");
    given(rs.getString("rebate_basis")).willReturn("NET");
    given(rs.getBigDecimal("underlying_fund_cost")).willReturn(new BigDecimal("0.0007"));
    given(rs.getBigDecimal("underlying_fund_cost_gross")).willReturn(new BigDecimal("0.0009"));
    given(rs.getBigDecimal("underlying_fund_cost_net")).willReturn(new BigDecimal("0.0007"));
    given(rs.getBigDecimal("transaction_cost_rate")).willReturn(new BigDecimal("0.0002"));
    given(rs.getBigDecimal("bank_charges_rate")).willReturn(new BigDecimal("0.0001"));
    given(rs.getBigDecimal("total_ocf")).willReturn(new BigDecimal("0.0054"));

    var snapshot = OcfSnapshot.fromResultSet(rs, 1);

    assertThat(snapshot.id()).isEqualTo(42L);
    assertThat(snapshot.fundCode()).isEqualTo("TUK75");
    assertThat(snapshot.snapshotMonth()).isEqualTo(LocalDate.of(2026, 4, 1));
    assertThat(snapshot.managementFeeRate()).isEqualByComparingTo(new BigDecimal("0.0034"));
    assertThat(snapshot.depotFeeRate()).isEqualByComparingTo(new BigDecimal("0.0010"));
    assertThat(snapshot.underlyingFundCost()).isEqualByComparingTo(new BigDecimal("0.0007"));
    assertThat(snapshot.underlyingFundCostGross()).isEqualByComparingTo(new BigDecimal("0.0009"));
    assertThat(snapshot.rebateBasis()).isEqualTo(RebateBasis.NET);
    assertThat(snapshot.methodology()).isEqualTo(OcfMethodology.EX_ANTE_NET_ASSETS_V3);
    assertThat(snapshot.transactionCostRate()).isEqualByComparingTo(new BigDecimal("0.0002"));
    assertThat(snapshot.bankChargesRate()).isEqualByComparingTo(new BigDecimal("0.0001"));
    assertThat(snapshot.totalOcf()).isEqualByComparingTo(new BigDecimal("0.0054"));
  }

  @Test
  void aCalculationWithEveryInputResolvedIsCompleteAndCarriesItsSources() {
    setupManagementFee(TUK75, new BigDecimal("0.0034"));
    setupDepotFee(TUK75, new BigDecimal("0.0010"));
    givenRate(new BigDecimal("0.0010"));
    givenPublishedCalculation(
        TUK75, securityLine(ISIN, new BigDecimal("500000")), unitsLine(new BigDecimal("1000000")));
    givenTransactionCosts(new BigDecimal("1000"), new BigDecimal("1000000"));

    var snapshot = service.calculateOcf(TUK75, MONTH);

    assertThat(snapshot.complete()).isTrue();
    assertThat(snapshot.checks()).contains("\"gaps\":[]");
    assertThat(snapshot.audit())
        .isEqualTo(
            new OcfAudit(
                MONTH_END,
                CALCULATION_ID,
                new BigDecimal("1000000"),
                1L,
                true,
                null,
                null,
                TRAILING_YEAR_START,
                MONTH_END,
                new BigDecimal("1000"),
                new BigDecimal("1000000.00000000"),
                "[\"%s\",\"%s\"]".formatted(FIRST_NAV_DATE_IN_WINDOW, MONTH_END),
                UnderlyingWeightBasis.MONTH_END,
                new BigDecimal("0.500000000000"),
                null,
                TRAILING_YEAR_START,
                ZERO,
                ZERO));
  }

  @Test
  void theBankFeesAndOverdraftInterestOverTheTransactionWindowEnterTheTotalAndTheAudit() {
    setupManagementFee(TUK75, new BigDecimal("0.0034"));
    setupDepotFee(TUK75, new BigDecimal("0.0010"));
    givenRate(new BigDecimal("0.0010"));
    givenPublishedCalculation(
        TUK75, securityLine(ISIN, new BigDecimal("500000")), unitsLine(new BigDecimal("1000000")));
    givenTransactionCosts(new BigDecimal("1000"), new BigDecimal("1000000"));
    var sebDepotStart = LocalDate.of(2026, 3, 1);
    given(
            bankChargesCalculator.costOver(
                eq(TUK75),
                argThat(
                    txn ->
                        txn.windowStart().equals(TRAILING_YEAR_START)
                            && txn.windowEnd().equals(MONTH_END)
                            && txn.averageAum().compareTo(new BigDecimal("1000000")) == 0)))
        .willReturn(
            new BankChargesCost(
                new BigDecimal("0.00012"),
                sebDepotStart,
                new BankCharges(new BigDecimal("100"), new BigDecimal("20")),
                List.of()));

    var snapshot = service.calculateOcf(TUK75, MONTH);

    assertThat(snapshot.bankChargesRate()).isEqualByComparingTo("0.00012");
    assertThat(snapshot.totalOcf()).isEqualByComparingTo("0.00602");
    assertThat(snapshot.complete()).isTrue();
    assertThat(snapshot.audit().bankChargesWindowStart()).isEqualTo(sebDepotStart);
    assertThat(snapshot.audit().bankFees()).isEqualByComparingTo("100");
    assertThat(snapshot.audit().overdraftInterest()).isEqualByComparingTo("20");
  }

  @Test
  void bankChargesTheLedgerCannotShowLeaveTheSnapshotIncompleteAndNameTheGap() {
    setupManagementFee(TUK75, new BigDecimal("0.0034"));
    setupDepotFee(TUK75, new BigDecimal("0.0010"));
    givenRate(new BigDecimal("0.0010"));
    givenPublishedCalculation(
        TUK75, securityLine(ISIN, new BigDecimal("500000")), unitsLine(new BigDecimal("1000000")));
    setupNoTransactionCosts(TUK75);
    given(bankChargesCalculator.costOver(eq(TUK75), any()))
        .willReturn(
            new BankChargesCost(ZERO, null, null, List.of(OcfGap.BANK_CHARGES_NOT_IN_LEDGER)));

    var snapshot = service.calculateOcf(TUK75, MONTH);

    assertThat(snapshot.complete()).isFalse();
    assertThat(snapshot.checks()).contains("\"gaps\":[\"BANK_CHARGES_NOT_IN_LEDGER\"]");
    assertThat(snapshot.audit().bankChargesWindowStart()).isNull();
    assertThat(snapshot.audit().bankFees()).isNull();
    assertThat(snapshot.audit().overdraftInterest()).isNull();
  }

  @Test
  void aMissingManagementFeeRateLeavesTheSnapshotIncompleteAndNamesTheGap() {
    given(feeRateRepository.findValidRate(TUK75, MANAGEMENT, MONTH_END))
        .willReturn(Optional.empty());
    setupDepotFee(TUK75, new BigDecimal("0.0010"));
    givenRate(new BigDecimal("0.0010"));
    givenPublishedCalculation(
        TUK75, securityLine(ISIN, new BigDecimal("500000")), unitsLine(new BigDecimal("1000000")));
    setupNoTransactionCosts(TUK75);

    var snapshot = service.calculateOcf(TUK75, MONTH);

    assertThat(snapshot.complete()).isFalse();
    assertThat(snapshot.checks()).contains("\"gaps\":[\"MANAGEMENT_FEE_RATE_MISSING\"]");
  }

  @Test
  void aDepotRateOfZeroOnAFundThatIsChargedOneIsAGapRatherThanAFreeDepot() {
    setupManagementFee(TUK75, new BigDecimal("0.0034"));
    setupDepotFee(TUK75, ZERO);
    givenRate(new BigDecimal("0.0010"));
    givenPublishedCalculation(
        TUK75, securityLine(ISIN, new BigDecimal("500000")), unitsLine(new BigDecimal("1000000")));
    setupNoTransactionCosts(TUK75);

    var snapshot = service.calculateOcf(TUK75, MONTH);

    assertThat(snapshot.complete()).isFalse();
    assertThat(snapshot.checks()).contains("\"gaps\":[\"DEPOT_FEE_RATE_MISSING\"]");
  }

  @Test
  void aZeroDepotRateOnAFundThatIsNotChargedOneIsNotAGap() {
    given(feeChargedToFundPolicy.chargedToFund(TUV100, DEPOT, MONTH_END)).willReturn(false);
    setupManagementFee(TUV100, new BigDecimal("0.0034"));
    givenRate(new BigDecimal("0.0010"));
    givenPublishedCalculation(
        TUV100, securityLine(ISIN, new BigDecimal("500000")), unitsLine(new BigDecimal("1000000")));
    setupNoTransactionCosts(TUV100);

    var snapshot = service.calculateOcf(TUV100, MONTH);

    assertThat(snapshot.complete()).isTrue();
    assertThat(snapshot.audit().depotChargedToFund()).isFalse();
  }

  @Test
  void anUnpublishedNavLeavesTheSnapshotIncompleteInsteadOfQuietlyDroppingTheUnderlyingCost() {
    setupManagementFee(TUK75, new BigDecimal("0.0034"));
    setupDepotFee(TUK75, new BigDecimal("0.0010"));
    setupNoInstrumentFees();
    given(fundNavQueryService.findLatestPublishedNavDateOnOrBefore(TUK75.getCode(), MONTH_END))
        .willReturn(Optional.empty());
    setupNoTransactionCosts(TUK75);

    var snapshot = service.calculateOcf(TUK75, MONTH);

    assertThat(snapshot.complete()).isFalse();
    assertThat(snapshot.checks()).contains("\"gaps\":[\"NO_PUBLISHED_NAV_CALCULATION\"]");
    assertThat(snapshot.underlyingFundCost()).isEqualByComparingTo(ZERO);
  }

  @Test
  void aMonthEndNavStillUnpublishedLeavesTheSnapshotIncompleteInsteadOfCompleteOnAnEarlierNav() {
    setupManagementFee(TUK75, new BigDecimal("0.0034"));
    setupDepotFee(TUK75, new BigDecimal("0.0010"));
    givenRate(new BigDecimal("0.0010"));
    givenTheLatestPublishedCalculationIsOn(
        WORKING_DAY_BEFORE_THE_MONTHS_LAST_WORKING_DAY,
        TUK75,
        securityLine(ISIN, new BigDecimal("500000")),
        unitsLine(new BigDecimal("1000000")));
    setupNoTransactionCosts(TUK75);

    var snapshot = service.calculateOcf(TUK75, MONTH);

    assertThat(snapshot.complete()).isFalse();
    assertThat(snapshot.checks()).contains("\"gaps\":[\"MONTH_END_NAV_NOT_PUBLISHED\"]");
    assertThat(snapshot.audit().navDate())
        .isEqualTo(WORKING_DAY_BEFORE_THE_MONTHS_LAST_WORKING_DAY);
  }

  @Test
  void rerunningOnceTheMonthEndNavIsPublishedClearsTheMonthEndNavGap() {
    setupManagementFee(TUK75, new BigDecimal("0.0034"));
    setupDepotFee(TUK75, new BigDecimal("0.0010"));
    givenRate(new BigDecimal("0.0010"));
    setupNoTransactionCosts(TUK75);
    givenTheLatestPublishedCalculationIsOn(
        WORKING_DAY_BEFORE_THE_MONTHS_LAST_WORKING_DAY,
        TUK75,
        securityLine(ISIN, new BigDecimal("500000")),
        unitsLine(new BigDecimal("1000000")));
    service.calculateOcf(TUK75, MONTH);
    givenPublishedCalculation(
        TUK75, securityLine(ISIN, new BigDecimal("800000")), unitsLine(new BigDecimal("1000000")));

    var snapshot = service.calculateOcf(TUK75, MONTH);

    assertThat(snapshot.complete()).isTrue();
    assertThat(snapshot.checks()).contains("\"gaps\":[]");
    assertThat(snapshot.audit().navDate()).isEqualTo(MONTH_END);
    assertThat(snapshot.underlyingFundCost()).isEqualByComparingTo(new BigDecimal("0.0008"));
  }

  @Test
  void transactionCostsWithNoAverageAumToDivideByAreAGap() {
    setupManagementFee(TUK75, new BigDecimal("0.0034"));
    setupDepotFee(TUK75, new BigDecimal("0.0010"));
    givenRate(new BigDecimal("0.0010"));
    givenPublishedCalculation(
        TUK75, securityLine(ISIN, new BigDecimal("500000")), unitsLine(new BigDecimal("1000000")));
    given(
            transactionExecutionRepository.sumSettlementFeesForFundAndPeriod(
                eq(TUK75.getCode()), any(), any()))
        .willReturn(new BigDecimal("1000"));
    given(fundNavQueryService.findPublishedNavDatesBetween(eq(TUK75.getCode()), any(), any()))
        .willReturn(List.of());

    var snapshot = service.calculateOcf(TUK75, MONTH);

    assertThat(snapshot.complete()).isFalse();
    assertThat(snapshot.checks()).contains("\"gaps\":[\"TRANSACTION_COSTS_WITHOUT_AVERAGE_AUM\"]");
  }

  @Test
  void eachComputedFundCarriesItsComparisonWithTheKidInForceAtTheMonthEnd() {
    givenEveryFundComputesWithNothingCharged();
    var kid =
        new KidComparison(
            new PublishedPrecision(2),
            new KidFigure(
                5L,
                MONTH.minusMonths(1).atDay(1),
                new BigDecimal("0.00460000"),
                2,
                OcfPublicationBasis.MONTHLY_ESTIMATE,
                "KID 2026"),
            null,
            false);
    willReturn(kid)
        .given(kidComparisons)
        .atTheMonthEndOf(
            eq(TUK75), argThat(snapshot -> snapshot.fundCode().equals(TUK75.getCode())));

    service.calculateForAllFunds(MONTH);

    then(ocfNotifier)
        .should()
        .notifyRun(
            eq(MONTH),
            argThat(
                outcomes ->
                    outcomes.stream()
                        .filter(Computed.class::isInstance)
                        .map(Computed.class::cast)
                        .filter(computed -> computed.fund() == TUK75)
                        .allMatch(computed -> kid.equals(computed.kid()))),
            any());
  }

  private void givenTransactionCosts(BigDecimal fees, BigDecimal aum) {
    given(
            fundNavQueryService.findPublishedNavDatesBetween(
                TUK75.getCode(), TRAILING_YEAR_START, MONTH_END))
        .willReturn(List.of(FIRST_NAV_DATE_IN_WINDOW, MONTH_END));
    given(
            transactionExecutionRepository.sumSettlementFeesForFundAndPeriod(
                eq(TUK75.getCode()), any(), any()))
        .willReturn(fees);
    given(fundNavQueryService.findAum(eq(TUK75.getCode()), any())).willReturn(aum);
  }

  private void setupManagementFee(TulevaFund fund, BigDecimal rate) {
    given(feeRateRepository.findValidRate(fund, MANAGEMENT, MONTH_END))
        .willReturn(
            Optional.of(
                new FeeRate(
                    1L,
                    fund,
                    MANAGEMENT,
                    rate,
                    FeeRateSource.FIXED,
                    MONTH_END.minusYears(1),
                    null)));
  }

  private void setupDepotFee(TulevaFund fund, BigDecimal rate) {
    given(depotRateResolver.resolveRate(fund, MONTH_END)).willReturn(DepotRate.flat(rate));
  }

  private void setupNoInstrumentFees() {
    given(instrumentOcfService.ratesFor(MONTH)).willReturn(Map.of());
  }

  private void setupNoTransactionCosts(TulevaFund fund) {
    given(
            transactionExecutionRepository.sumSettlementFeesForFundAndPeriod(
                eq(fund.getCode()), any(), any()))
        .willReturn(ZERO);
  }

  private static InstrumentRate rate(String isin, BigDecimal netOcf) {
    return rate(isin, netOcf, netOcf);
  }

  private static InstrumentRate rate(String isin, BigDecimal publishedOcf, BigDecimal netOcf) {
    return new InstrumentRate(
        isin.hashCode() & 0x7fffffffL,
        isin,
        MONTH,
        publishedOcf,
        netOcf,
        RateBasis.AGREEMENT,
        null,
        RebateKind.NONE);
  }

  private static Map<String, InstrumentRate> rates(InstrumentRate... rates) {
    return java.util.Arrays.stream(rates)
        .collect(java.util.stream.Collectors.toMap(InstrumentRate::isin, rate -> rate));
  }
}
