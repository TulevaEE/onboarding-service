package ee.tuleva.onboarding.savings.fund.nav;

import static ee.tuleva.onboarding.comparisons.fundvalue.PriceSource.MORNINGSTAR;
import static ee.tuleva.onboarding.comparisons.fundvalue.ValidationStatus.OK;
import static ee.tuleva.onboarding.ledger.LedgerAccountFixture.fundUnitsOutstandingAccount;
import static ee.tuleva.onboarding.ledger.SystemAccount.FUND_UNITS_OUTSTANDING;
import static ee.tuleva.onboarding.savings.fund.nav.NavPriceMoment.USUAL_CUTOFF;
import static ee.tuleva.onboarding.savings.fund.nav.NavPriceMoment.pricesStoredBy;
import static ee.tuleva.onboarding.tulevafund.TulevaFund.TKF100;
import static ee.tuleva.onboarding.tulevafund.TulevaFund.TUK75;
import static java.math.BigDecimal.ZERO;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.*;

import ee.tuleva.onboarding.comparisons.fundvalue.ResolvedPrice;
import ee.tuleva.onboarding.comparisons.fundvalue.StoredPrices;
import ee.tuleva.onboarding.deadline.PublicHolidays;
import ee.tuleva.onboarding.ledger.LedgerAccountFixture.EntryFixture;
import ee.tuleva.onboarding.ledger.LedgerService;
import ee.tuleva.onboarding.ledger.NavLedgerRepository;
import ee.tuleva.onboarding.savings.fund.nav.components.*;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.Spy;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class NavCalculationServiceTest {

  @Mock private NavPositions navPositions;
  @Spy private PublicHolidays publicHolidays = new PublicHolidays();
  @Mock private LedgerService ledgerService;
  @Mock private NavLedgerRepository navLedgerRepository;
  @Mock private SecuritiesValueComponent securitiesValueComponent;
  @Mock private CashPositionComponent cashPositionComponent;
  @Mock private ReceivablesComponent receivablesComponent;
  @Mock private PayablesComponent payablesComponent;
  @Mock private SubscriptionsComponent subscriptionsComponent;
  @Mock private RedemptionsComponent redemptionsComponent;
  @Mock private BlackrockAdjustmentComponent blackrockAdjustmentComponent;
  @Mock private NavFees navFees;

  private NavCalculationService service;
  private Clock fixedClock;

  @BeforeEach
  void setUp() {
    fixedClock = Clock.fixed(Instant.parse("2025-01-15T14:00:00Z"), ZoneOffset.UTC);
    service =
        new NavCalculationService(
            navPositions,
            publicHolidays,
            ledgerService,
            navLedgerRepository,
            securitiesValueComponent,
            cashPositionComponent,
            receivablesComponent,
            payablesComponent,
            subscriptionsComponent,
            redemptionsComponent,
            blackrockAdjustmentComponent,
            navFees,
            fixedClock);
  }

  @Test
  void calculate_performsTwoPassCalculationWithRedemptions() {
    LocalDate calcDate = LocalDate.of(2025, 1, 15);
    LocalDate previousWorkingDay = LocalDate.of(2025, 1, 14);

    when(navPositions.findLatestNavDateByFundAndAsOfDate(TKF100, previousWorkingDay))
        .thenReturn(Optional.of(previousWorkingDay));
    when(ledgerService.getSystemAccount(FUND_UNITS_OUTSTANDING, TKF100))
        .thenReturn(fundUnitsOutstandingAccount(new BigDecimal("100000.00000")));

    when(securitiesValueComponent.calculate(any())).thenReturn(new BigDecimal("900000.00"));
    when(cashPositionComponent.calculate(any())).thenReturn(new BigDecimal("50000.00"));
    when(receivablesComponent.calculate(any())).thenReturn(new BigDecimal("10000.00"));
    when(payablesComponent.calculate(any())).thenReturn(new BigDecimal("5000.00"));
    when(subscriptionsComponent.calculate(any())).thenReturn(new BigDecimal("25000.00"));
    when(blackrockAdjustmentComponent.calculate(any())).thenReturn(new BigDecimal("500.00"));
    when(redemptionsComponent.calculate(any())).thenReturn(new BigDecimal("10500.00"));
    BigDecimal expectedFeeBaseValue = new BigDecimal("970000.00");
    when(navFees.calculateFeesForNav(
            eq(TKF100), eq(previousWorkingDay), eq(expectedFeeBaseValue), any()))
        .thenReturn(new NavFeeResult(new BigDecimal("52.08"), new BigDecimal("6.85")));

    NavCalculationResult result = service.calculate(TKF100, calcDate, USUAL_CUTOFF);

    assertThat(result.fund()).isEqualTo(TKF100);
    assertThat(result.calculationDate()).isEqualTo(calcDate);
    assertThat(result.securitiesValue()).isEqualByComparingTo("900000.00");
    assertThat(result.cashPosition()).isEqualByComparingTo("50000.00");
    assertThat(result.receivables()).isEqualByComparingTo("10000.00");
    assertThat(result.pendingSubscriptions()).isEqualByComparingTo("25000.00");
    assertThat(result.payables()).isEqualByComparingTo("5000.00");
    assertThat(result.managementFeeAccrual()).isEqualByComparingTo("52.08");
    assertThat(result.depotFeeAccrual()).isEqualByComparingTo("6.85");
    assertThat(result.blackrockAdjustment()).isEqualByComparingTo("500.00");
    assertThat(result.pendingRedemptions()).isEqualByComparingTo("10500.00");
    assertThat(result.unitsOutstanding()).isEqualByComparingTo("100000.00000");

    BigDecimal expectedPreliminaryNav =
        new BigDecimal("900000.00")
            .add(new BigDecimal("50000.00"))
            .add(new BigDecimal("10000.00"))
            .add(new BigDecimal("25000.00"))
            .add(new BigDecimal("500.00"))
            .subtract(new BigDecimal("5000.00"))
            .subtract(new BigDecimal("52.08"))
            .subtract(new BigDecimal("6.85"));

    BigDecimal expectedTotalNav = expectedPreliminaryNav.subtract(new BigDecimal("10500.00"));

    assertThat(result.aum()).isEqualByComparingTo(expectedTotalNav);
    assertThat(result.navPerUnit().compareTo(ZERO)).isGreaterThan(0);
  }

  @Test
  void calculate_takesTheFeeResultAsGivenBecauseThePolicyIsAppliedPerAccrualDateUpstream() {
    LocalDate calcDate = LocalDate.of(2025, 1, 15);
    LocalDate previousWorkingDay = LocalDate.of(2025, 1, 14);

    when(navPositions.findLatestNavDateByFundAndAsOfDate(TKF100, previousWorkingDay))
        .thenReturn(Optional.of(previousWorkingDay));
    when(ledgerService.getSystemAccount(FUND_UNITS_OUTSTANDING, TKF100))
        .thenReturn(fundUnitsOutstandingAccount(new BigDecimal("100000.00000")));

    when(securitiesValueComponent.calculate(any())).thenReturn(new BigDecimal("900000.00"));
    when(cashPositionComponent.calculate(any())).thenReturn(new BigDecimal("50000.00"));
    when(receivablesComponent.calculate(any())).thenReturn(ZERO);
    when(payablesComponent.calculate(any())).thenReturn(ZERO);
    when(subscriptionsComponent.calculate(any())).thenReturn(ZERO);
    when(blackrockAdjustmentComponent.calculate(any())).thenReturn(ZERO);
    when(redemptionsComponent.calculate(any())).thenReturn(ZERO);
    // The charged-to-fund decision lives behind NavFees, which applies it PER ACCRUAL DATE - so a
    // depot fee Tuleva bears arrives here already zeroed. Re-gating the summed figure on one day's
    // answer was the bug: a month the policy flips in would be taken whole or dropped whole.
    // FeeChargedToFundPolicyTest pins the split; this pins that NAV does not second-guess it.
    when(navFees.calculateFeesForNav(eq(TKF100), eq(previousWorkingDay), any(), any()))
        .thenReturn(new NavFeeResult(new BigDecimal("52.08"), ZERO));

    NavCalculationResult result = service.calculate(TKF100, calcDate, USUAL_CUTOFF);

    assertThat(result.depotFeeAccrual()).isEqualByComparingTo(ZERO);
    assertThat(result.managementFeeAccrual()).isEqualByComparingTo("52.08");
    assertThat(result.aum())
        .isEqualByComparingTo(
            new BigDecimal("900000.00")
                .add(new BigDecimal("50000.00"))
                .subtract(new BigDecimal("52.08")));
  }

  @Test
  void calculate_returnsNavOfOneWhenNoUnitsOutstanding() {
    LocalDate calcDate = LocalDate.of(2025, 1, 15);
    LocalDate previousWorkingDay = LocalDate.of(2025, 1, 14);

    when(navPositions.findLatestNavDateByFundAndAsOfDate(TKF100, previousWorkingDay))
        .thenReturn(Optional.of(previousWorkingDay));
    when(ledgerService.getSystemAccount(FUND_UNITS_OUTSTANDING, TKF100))
        .thenReturn(fundUnitsOutstandingAccount(ZERO));

    when(securitiesValueComponent.calculate(any())).thenReturn(new BigDecimal("1000.00"));
    when(cashPositionComponent.calculate(any())).thenReturn(ZERO);
    when(receivablesComponent.calculate(any())).thenReturn(ZERO);
    when(payablesComponent.calculate(any())).thenReturn(ZERO);
    when(subscriptionsComponent.calculate(any())).thenReturn(ZERO);
    when(navFees.calculateFeesForNav(any(), any(), any(), any()))
        .thenReturn(new NavFeeResult(ZERO, ZERO));
    when(blackrockAdjustmentComponent.calculate(any())).thenReturn(ZERO);

    NavCalculationResult result = service.calculate(TKF100, calcDate, USUAL_CUTOFF);

    assertThat(result.navPerUnit()).isEqualByComparingTo("1");
    assertThat(result.unitsOutstanding()).isEqualByComparingTo(ZERO);
  }

  @Test
  void aRunsPriceMomentReachesTheSecuritiesValuation() {
    var priceMoment =
        pricesStoredBy(
            Instant.parse("2025-01-15T13:20:10Z"),
            new StoredPrices(LocalDate.of(2025, 1, 14), List.of()));
    stubAFundWithOneSecurity();

    service.calculate(TKF100, LocalDate.of(2025, 1, 15), priceMoment);

    verify(securitiesValueComponent)
        .calculate(argThat(context -> context.getPriceMoment().equals(priceMoment)));
  }

  @Test
  void theUsualCutoffReachesTheSecuritiesValuation() {
    stubAFundWithOneSecurity();

    service.calculate(TKF100, LocalDate.of(2025, 1, 15), USUAL_CUTOFF);

    verify(securitiesValueComponent)
        .calculate(argThat(context -> context.getPriceMoment().equals(USUAL_CUTOFF)));
  }

  private void stubAFundWithOneSecurity() {
    LocalDate previousWorkingDay = LocalDate.of(2025, 1, 14);
    given(navPositions.findLatestNavDateByFundAndAsOfDate(TKF100, previousWorkingDay))
        .willReturn(Optional.of(previousWorkingDay));
    given(ledgerService.getSystemAccount(FUND_UNITS_OUTSTANDING, TKF100))
        .willReturn(fundUnitsOutstandingAccount(ZERO));
    given(securitiesValueComponent.calculate(any())).willReturn(new BigDecimal("1000.00"));
    given(cashPositionComponent.calculate(any())).willReturn(ZERO);
    given(receivablesComponent.calculate(any())).willReturn(ZERO);
    given(payablesComponent.calculate(any())).willReturn(ZERO);
    given(subscriptionsComponent.calculate(any())).willReturn(ZERO);
    given(navFees.calculateFeesForNav(any(), any(), any(), any()))
        .willReturn(new NavFeeResult(ZERO, ZERO));
    given(blackrockAdjustmentComponent.calculate(any())).willReturn(ZERO);
  }

  @Test
  void calculate_throwsWhenNoPositionReport() {
    LocalDate calcDate = LocalDate.of(2025, 1, 15);
    LocalDate previousWorkingDay = LocalDate.of(2025, 1, 14);

    when(navPositions.findLatestNavDateByFundAndAsOfDate(TKF100, previousWorkingDay))
        .thenReturn(Optional.empty());

    assertThatThrownBy(() -> service.calculate(TKF100, calcDate, USUAL_CUTOFF))
        .isInstanceOf(IllegalStateException.class)
        .hasMessageContaining("No position report found");
  }

  @Test
  void calculate_throwsWhenPositionDataIsStale() {
    LocalDate calcDate = LocalDate.of(2025, 1, 15);
    LocalDate previousWorkingDay = LocalDate.of(2025, 1, 14);
    LocalDate staleDate = LocalDate.of(2025, 1, 13);

    when(navPositions.findLatestNavDateByFundAndAsOfDate(TKF100, previousWorkingDay))
        .thenReturn(Optional.of(staleDate));

    assertThatThrownBy(() -> service.calculate(TKF100, calcDate, USUAL_CUTOFF))
        .isInstanceOf(IllegalStateException.class);
  }

  @Test
  void calculate_handlesNegativeBlackrockAdjustmentAsLiability() {
    LocalDate calcDate = LocalDate.of(2025, 1, 15);
    LocalDate previousWorkingDay = LocalDate.of(2025, 1, 14);

    when(navPositions.findLatestNavDateByFundAndAsOfDate(TKF100, previousWorkingDay))
        .thenReturn(Optional.of(previousWorkingDay));
    when(ledgerService.getSystemAccount(FUND_UNITS_OUTSTANDING, TKF100))
        .thenReturn(fundUnitsOutstandingAccount(new BigDecimal("100000.00000")));

    when(securitiesValueComponent.calculate(any())).thenReturn(new BigDecimal("1000000.00"));
    when(cashPositionComponent.calculate(any())).thenReturn(ZERO);
    when(receivablesComponent.calculate(any())).thenReturn(ZERO);
    when(payablesComponent.calculate(any())).thenReturn(ZERO);
    when(subscriptionsComponent.calculate(any())).thenReturn(ZERO);
    when(navFees.calculateFeesForNav(any(), any(), any(), any()))
        .thenReturn(new NavFeeResult(ZERO, ZERO));
    when(blackrockAdjustmentComponent.calculate(any())).thenReturn(new BigDecimal("-300.00"));
    when(redemptionsComponent.calculate(any())).thenReturn(ZERO);

    NavCalculationResult result = service.calculate(TKF100, calcDate, USUAL_CUTOFF);

    assertThat(result.aum()).isEqualByComparingTo("999700.00");
  }

  @Test
  void calculate_handlesNegativeCashFromSettlementTimingOverdraftWithoutClampingOrThrowing() {
    LocalDate calcDate = LocalDate.of(2026, 6, 29);
    LocalDate previousWorkingDay = LocalDate.of(2026, 6, 26);

    when(navPositions.findLatestNavDateByFundAndAsOfDate(TUK75, previousWorkingDay))
        .thenReturn(Optional.of(previousWorkingDay));
    when(ledgerService.getSystemAccount(FUND_UNITS_OUTSTANDING, TUK75))
        .thenReturn(
            fundUnitsOutstandingAccount(
                TUK75,
                List.of(
                    new EntryFixture(
                        new BigDecimal("695684547.00000"),
                        Instant.parse("2026-06-26T00:00:00Z")))));

    when(securitiesValueComponent.calculate(any())).thenReturn(new BigDecimal("1092007123.67"));
    when(cashPositionComponent.calculate(any())).thenReturn(new BigDecimal("-1706854.69"));
    when(receivablesComponent.calculate(any())).thenReturn(new BigDecimal("2324846.64"));
    when(payablesComponent.calculate(any())).thenReturn(ZERO);
    when(subscriptionsComponent.calculate(any())).thenReturn(ZERO);
    when(blackrockAdjustmentComponent.calculate(any())).thenReturn(ZERO);
    when(redemptionsComponent.calculate(any())).thenReturn(ZERO);
    when(navFees.calculateFeesForNav(any(), any(), any(), any()))
        .thenReturn(new NavFeeResult(new BigDecimal("152316.55"), ZERO));

    NavCalculationResult result = service.calculate(TUK75, calcDate, USUAL_CUTOFF);

    assertThat(result.cashPosition()).isEqualByComparingTo("-1706854.69");
    assertThat(result.aum()).isEqualByComparingTo("1092472799.07");
    assertThat(result.navPerUnit().compareTo(ZERO)).isGreaterThan(0);
  }

  @Test
  void calculate_looksUpPositionReportBeforeCalculationDate() {
    LocalDate calcDate = LocalDate.of(2025, 1, 15);
    LocalDate previousWorkingDay = LocalDate.of(2025, 1, 14);
    LocalDate positionDate = LocalDate.of(2025, 1, 14);

    when(navPositions.findLatestNavDateByFundAndAsOfDate(TKF100, previousWorkingDay))
        .thenReturn(Optional.of(positionDate));
    when(ledgerService.getSystemAccount(FUND_UNITS_OUTSTANDING, TKF100))
        .thenReturn(fundUnitsOutstandingAccount(new BigDecimal("100000.00000")));

    when(securitiesValueComponent.calculate(any())).thenReturn(new BigDecimal("1000000.00"));
    when(cashPositionComponent.calculate(any())).thenReturn(ZERO);
    when(receivablesComponent.calculate(any())).thenReturn(ZERO);
    when(payablesComponent.calculate(any())).thenReturn(ZERO);
    when(subscriptionsComponent.calculate(any())).thenReturn(ZERO);
    when(navFees.calculateFeesForNav(any(), any(), any(), any()))
        .thenReturn(new NavFeeResult(ZERO, ZERO));
    when(blackrockAdjustmentComponent.calculate(any())).thenReturn(ZERO);
    when(redemptionsComponent.calculate(any())).thenReturn(ZERO);

    NavCalculationResult result = service.calculate(TKF100, calcDate, USUAL_CUTOFF);

    assertThat(result.positionReportDate()).isEqualTo(positionDate);
  }

  @Test
  void calculate_usesSummerTimeCutoffForUnitsOutstanding() {
    LocalDate summerDate = LocalDate.of(2025, 7, 15);
    LocalDate previousWorkingDay = LocalDate.of(2025, 7, 14);

    var account =
        fundUnitsOutstandingAccount(
            List.of(
                new EntryFixture(
                    new BigDecimal("80000.00000"), Instant.parse("2025-07-15T12:00:00Z")),
                new EntryFixture(
                    new BigDecimal("20000.00000"), Instant.parse("2025-07-15T13:30:00Z"))));

    when(navPositions.findLatestNavDateByFundAndAsOfDate(TKF100, previousWorkingDay))
        .thenReturn(Optional.of(previousWorkingDay));
    when(ledgerService.getSystemAccount(FUND_UNITS_OUTSTANDING, TKF100)).thenReturn(account);

    when(securitiesValueComponent.calculate(any())).thenReturn(new BigDecimal("1000000.00"));
    when(cashPositionComponent.calculate(any())).thenReturn(ZERO);
    when(receivablesComponent.calculate(any())).thenReturn(ZERO);
    when(payablesComponent.calculate(any())).thenReturn(ZERO);
    when(subscriptionsComponent.calculate(any())).thenReturn(ZERO);
    when(navFees.calculateFeesForNav(any(), any(), any(), any()))
        .thenReturn(new NavFeeResult(ZERO, ZERO));
    when(blackrockAdjustmentComponent.calculate(any())).thenReturn(ZERO);
    when(redemptionsComponent.calculate(any())).thenReturn(ZERO);

    NavCalculationResult result = service.calculate(TKF100, summerDate, USUAL_CUTOFF);

    assertThat(result.unitsOutstanding()).isEqualByComparingTo("80000.00000");
  }

  @Test
  void calculate_usesFundSpecificCutoffForUnitsOutstanding() {
    // TUK75 cutoff is 11:00 EET = 09:00 UTC (winter)
    LocalDate calcDate = LocalDate.of(2026, 1, 15);
    LocalDate previousWorkingDay = LocalDate.of(2026, 1, 14);

    var account =
        fundUnitsOutstandingAccount(
            TUK75,
            List.of(
                new EntryFixture(
                    new BigDecimal("80000.00000"), Instant.parse("2026-01-15T08:00:00Z")),
                new EntryFixture(
                    new BigDecimal("20000.00000"), Instant.parse("2026-01-15T09:30:00Z"))));

    when(navPositions.findLatestNavDateByFundAndAsOfDate(TUK75, previousWorkingDay))
        .thenReturn(Optional.of(previousWorkingDay));
    when(ledgerService.getSystemAccount(FUND_UNITS_OUTSTANDING, TUK75)).thenReturn(account);

    when(securitiesValueComponent.calculate(any())).thenReturn(new BigDecimal("1000000.00"));
    when(cashPositionComponent.calculate(any())).thenReturn(ZERO);
    when(receivablesComponent.calculate(any())).thenReturn(ZERO);
    when(payablesComponent.calculate(any())).thenReturn(ZERO);
    when(subscriptionsComponent.calculate(any())).thenReturn(ZERO);
    when(navFees.calculateFeesForNav(any(), any(), any(), any()))
        .thenReturn(new NavFeeResult(ZERO, ZERO));
    when(blackrockAdjustmentComponent.calculate(any())).thenReturn(ZERO);
    when(redemptionsComponent.calculate(any())).thenReturn(ZERO);

    NavCalculationResult result = service.calculate(TUK75, calcDate, USUAL_CUTOFF);

    // Only the 80000 entry (08:00 UTC) should be included; 20000 entry (09:30 UTC) is after cutoff
    assertThat(result.unitsOutstanding()).isEqualByComparingTo("80000.00000");
  }

  @Test
  void calculate_securitiesDetailIsValuedAtThePricesTheSecuritiesValueWasCalculatedFrom() {
    LocalDate calcDate = LocalDate.of(2025, 1, 15);
    LocalDate previousWorkingDay = LocalDate.of(2025, 1, 14);
    LocalDate twoWorkingDaysBefore = LocalDate.of(2025, 1, 13);
    // TKF100 cutoff 15:20 EET = 13:20 UTC (winter)
    Instant expectedCutoff = Instant.parse("2025-01-15T13:20:00Z");
    ResolvedPrice priceTheValueUsed =
        ResolvedPrice.builder()
            .usedPrice(new BigDecimal("34.00"))
            .validationStatus(OK)
            .priceDate(twoWorkingDaysBefore)
            .storageKey("IE00BFG1TM61.EUFUND")
            .priceSource(MORNINGSTAR)
            .build();

    givenAWorkingDayWithOnlySecuritiesAndCash(previousWorkingDay, ZERO);
    given(securitiesValueComponent.calculate(any()))
        .willAnswer(
            invocation -> {
              NavComponentContext context = invocation.getArgument(0);
              context.setSecurityPrices(Map.of("IE00BFG1TM61", priceTheValueUsed));
              return new BigDecimal("34000.00");
            });
    given(navLedgerRepository.getSecuritiesUnitBalancesAt(expectedCutoff, TKF100))
        .willReturn(Map.of("IE00BFG1TM61", new BigDecimal("1000.00000")));
    NavCalculationResult result = service.calculate(TKF100, calcDate, USUAL_CUTOFF);

    assertThat(result.securitiesDetail())
        .containsExactly(
            new NavCalculationResult.SecurityDetail(
                "IE00BFG1TM61",
                "IE00BFG1TM61.EUFUND",
                new BigDecimal("1000.00000"),
                new BigDecimal("34.00"),
                new BigDecimal("34000.00"),
                twoWorkingDaysBefore,
                MORNINGSTAR));
  }

  @Test
  void calculate_failsWhenAHeldSecurityHasNoPriceInTheSecuritiesValueThoughTheNavIsPositive() {
    LocalDate calcDate = LocalDate.of(2025, 1, 15);
    LocalDate previousWorkingDay = LocalDate.of(2025, 1, 14);
    Instant expectedCutoff = Instant.parse("2025-01-15T13:20:00Z");

    givenAWorkingDayWithOnlySecuritiesAndCash(previousWorkingDay, new BigDecimal("1000.00"));
    given(securitiesValueComponent.calculate(any()))
        .willAnswer(
            invocation -> {
              NavComponentContext context = invocation.getArgument(0);
              context.setSecurityPrices(Map.of());
              return ZERO;
            });
    given(navLedgerRepository.getSecuritiesUnitBalancesAt(expectedCutoff, TKF100))
        .willReturn(Map.of("IE00BFG1TM61", new BigDecimal("1000.00000")));

    assertThatThrownBy(() -> service.calculate(TKF100, calcDate, USUAL_CUTOFF))
        .isInstanceOf(IllegalStateException.class);
  }

  private void givenAWorkingDayWithOnlySecuritiesAndCash(
      LocalDate previousWorkingDay, BigDecimal cash) {
    given(navPositions.findLatestNavDateByFundAndAsOfDate(TKF100, previousWorkingDay))
        .willReturn(Optional.of(previousWorkingDay));
    given(ledgerService.getSystemAccount(FUND_UNITS_OUTSTANDING, TKF100))
        .willReturn(fundUnitsOutstandingAccount(new BigDecimal("100000.00000")));
    given(cashPositionComponent.calculate(any())).willReturn(cash);
    given(receivablesComponent.calculate(any())).willReturn(ZERO);
    given(payablesComponent.calculate(any())).willReturn(ZERO);
    given(subscriptionsComponent.calculate(any())).willReturn(ZERO);
    given(navFees.calculateFeesForNav(any(), any(), any(), any()))
        .willReturn(new NavFeeResult(ZERO, ZERO));
    given(blackrockAdjustmentComponent.calculate(any())).willReturn(ZERO);
    given(redemptionsComponent.calculate(any())).willReturn(ZERO);
  }

  @Test
  void backfillFees_calculatesFeesForAllDaysIncludingWeekends() {
    LocalDate friday = LocalDate.of(2026, 3, 6);
    LocalDate sunday = LocalDate.of(2026, 3, 8);

    // backfill for fri/sat/sun calls computeFeeBaseValue with +1 day:
    // fri+1=sat, sat+1=sun, sun+1=mon — all resolve via previousWorkingDay to friday
    when(navPositions.findLatestNavDateByFundAndAsOfDate(TKF100, friday))
        .thenReturn(Optional.of(friday));
    when(securitiesValueComponent.calculate(any())).thenReturn(ZERO);
    when(cashPositionComponent.calculate(any())).thenReturn(new BigDecimal("1000000"));
    when(receivablesComponent.calculate(any())).thenReturn(ZERO);
    when(payablesComponent.calculate(any())).thenReturn(ZERO);
    when(subscriptionsComponent.calculate(any())).thenReturn(ZERO);
    when(blackrockAdjustmentComponent.calculate(any())).thenReturn(ZERO);
    when(redemptionsComponent.calculate(any())).thenReturn(ZERO);
    when(navFees.calculateFeesForNav(any(), any(), any(), any()))
        .thenReturn(new NavFeeResult(ZERO, ZERO));

    service.backfillFees(TKF100, friday, sunday);

    verify(navFees, times(3))
        .calculateFeesForNav(eq(TKF100), any(), eq(new BigDecimal("1000000")), any());
    verify(navFees).calculateFeesForNav(eq(TKF100), eq(friday), any(), any());
    verify(navFees).calculateFeesForNav(eq(TKF100), eq(LocalDate.of(2026, 3, 7)), any(), any());
    verify(navFees).calculateFeesForNav(eq(TKF100), eq(sunday), any(), any());
  }

  @Test
  void backfillFees_usesCalendarDatePositionNotPreviousWorkingDay() {
    // Fee for Monday Mar 2 should use Monday's position, not Friday's
    LocalDate monday = LocalDate.of(2026, 3, 2);
    LocalDate tuesday = LocalDate.of(2026, 3, 3);

    // backfill calls computeFeeBaseValue(fund, tuesday) → previousWorkingDay(tuesday) = monday
    when(navPositions.findLatestNavDateByFundAndAsOfDate(TUK75, monday))
        .thenReturn(Optional.of(monday));
    when(securitiesValueComponent.calculate(any())).thenReturn(new BigDecimal("900000000"));
    when(cashPositionComponent.calculate(any())).thenReturn(new BigDecimal("50000000"));
    when(receivablesComponent.calculate(any())).thenReturn(ZERO);
    when(payablesComponent.calculate(any())).thenReturn(ZERO);
    when(subscriptionsComponent.calculate(any())).thenReturn(ZERO);
    when(blackrockAdjustmentComponent.calculate(any())).thenReturn(ZERO);
    when(redemptionsComponent.calculate(any())).thenReturn(ZERO);
    when(navFees.calculateFeesForNav(any(), any(), any(), any()))
        .thenReturn(new NavFeeResult(ZERO, ZERO));

    service.backfillFees(TUK75, monday, monday);

    // Fee date is Monday, base value uses Monday's position (950M)
    verify(navFees)
        .calculateFeesForNav(eq(TUK75), eq(monday), eq(new BigDecimal("950000000")), any());
  }

  @Test
  void backfillFees_skipsDateWithNoPositionReport() {
    LocalDate date = LocalDate.of(2026, 3, 6);
    LocalDate nextDay = LocalDate.of(2026, 3, 7);

    // backfill calls computeFeeBaseValue(fund, date+1) → previousWorkingDay(nextDay) = date
    when(navPositions.findLatestNavDateByFundAndAsOfDate(TKF100, date))
        .thenReturn(Optional.empty());

    service.backfillFees(TKF100, date, date);

    verify(navFees, never()).calculateFeesForNav(any(), any(), any(), any());
  }

  @Test
  void computeFeeBaseValue_usesSameDayPositionOnInceptionDate() {
    LocalDate inceptionDate = TKF100.getInceptionDate();

    when(navPositions.findLatestNavDateByFundAndAsOfDate(TKF100, inceptionDate))
        .thenReturn(Optional.of(inceptionDate));
    when(securitiesValueComponent.calculate(any())).thenReturn(ZERO);
    when(cashPositionComponent.calculate(any())).thenReturn(new BigDecimal("5500000.00"));
    when(receivablesComponent.calculate(any())).thenReturn(ZERO);
    when(payablesComponent.calculate(any())).thenReturn(ZERO);
    when(subscriptionsComponent.calculate(any())).thenReturn(ZERO);
    when(blackrockAdjustmentComponent.calculate(any())).thenReturn(ZERO);
    when(redemptionsComponent.calculate(any())).thenReturn(ZERO);

    var result = service.computeFeeBaseValue(TKF100, inceptionDate);

    assertThat(result).isPresent();
    assertThat(result.get().positionReportDate()).isEqualTo(inceptionDate);
    assertThat(result.get().feeBaseValue()).isEqualByComparingTo("5500000.00");
    verify(publicHolidays, never()).previousWorkingDay(any());
  }

  @Test
  void computeFeeBaseValue_includesPendingSubscriptions() {
    LocalDate calcDate = LocalDate.of(2026, 3, 11);
    LocalDate previousWorkingDay = LocalDate.of(2026, 3, 10);

    when(navPositions.findLatestNavDateByFundAndAsOfDate(TUK75, previousWorkingDay))
        .thenReturn(Optional.of(previousWorkingDay));
    when(securitiesValueComponent.calculate(any())).thenReturn(new BigDecimal("900000.00"));
    when(cashPositionComponent.calculate(any())).thenReturn(new BigDecimal("50000.00"));
    when(receivablesComponent.calculate(any())).thenReturn(new BigDecimal("10000.00"));
    when(payablesComponent.calculate(any())).thenReturn(new BigDecimal("5000.00"));
    when(subscriptionsComponent.calculate(any())).thenReturn(new BigDecimal("24816.87"));
    when(blackrockAdjustmentComponent.calculate(any())).thenReturn(ZERO);
    when(redemptionsComponent.calculate(any())).thenReturn(ZERO);

    var result = service.computeFeeBaseValue(TUK75, calcDate);

    assertThat(result).isPresent();
    assertThat(result.get().feeBaseValue()).isEqualByComparingTo("979816.87");
  }

  @Test
  void computeFeeBaseValue_returnsEmptyWhenNoPositionReport() {
    LocalDate date = LocalDate.of(2026, 1, 15);
    when(navPositions.findLatestNavDateByFundAndAsOfDate(TKF100, LocalDate.of(2026, 1, 14)))
        .thenReturn(Optional.empty());

    var result = service.computeFeeBaseValue(TKF100, date);

    assertThat(result).isEmpty();
  }
}
