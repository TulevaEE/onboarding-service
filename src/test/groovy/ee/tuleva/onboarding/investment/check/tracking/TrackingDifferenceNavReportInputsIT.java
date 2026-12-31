package ee.tuleva.onboarding.investment.check.tracking;

import static ee.tuleva.onboarding.comparisons.fundvalue.ValidationStatus.OK;
import static ee.tuleva.onboarding.investment.TrackingCheckType.MODEL_PORTFOLIO;
import static ee.tuleva.onboarding.investment.config.InvestmentParameter.TRACKING_BREACH_THRESHOLD;
import static ee.tuleva.onboarding.investment.config.InvestmentParameter.TRACKING_MAX_DAILY_RETURN;
import static ee.tuleva.onboarding.investment.fees.FeeType.MANAGEMENT;
import static ee.tuleva.onboarding.investment.position.AccountType.CASH;
import static ee.tuleva.onboarding.investment.position.AccountType.LIABILITY;
import static ee.tuleva.onboarding.investment.position.AccountType.RECEIVABLES;
import static ee.tuleva.onboarding.investment.position.AccountType.SECURITY;
import static ee.tuleva.onboarding.investment.position.AccountType.UNITS;
import static ee.tuleva.onboarding.investment.report.ReportProvider.SEB;
import static ee.tuleva.onboarding.investment.report.ReportType.PENDING_TRANSACTIONS;
import static ee.tuleva.onboarding.tulevafund.TulevaFund.TUK75;
import static java.time.ZoneOffset.UTC;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.BDDMockito.given;

import ee.tuleva.onboarding.comparisons.fundvalue.PositionPriceResolver;
import ee.tuleva.onboarding.comparisons.fundvalue.ResolvedPrice;
import ee.tuleva.onboarding.investment.InvestmentStackConfiguration;
import ee.tuleva.onboarding.investment.SettableClock;
import ee.tuleva.onboarding.investment.config.InvestmentParameter;
import ee.tuleva.onboarding.investment.fees.FeeAccrual;
import ee.tuleva.onboarding.investment.fees.FeeAccrualRepository;
import ee.tuleva.onboarding.investment.portfolio.ModelPortfolioAllocation;
import ee.tuleva.onboarding.investment.portfolio.ModelPortfolioAllocationRepository;
import ee.tuleva.onboarding.investment.position.AccountType;
import ee.tuleva.onboarding.investment.position.FundPosition;
import ee.tuleva.onboarding.investment.position.FundPositionRepository;
import ee.tuleva.onboarding.investment.report.InvestmentReport;
import ee.tuleva.onboarding.investment.report.InvestmentReportRepository;
import ee.tuleva.onboarding.savings.fund.nav.NavReportRepository;
import ee.tuleva.onboarding.savings.fund.nav.NavReportRow;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;

@DataJpaTest
@Import(InvestmentStackConfiguration.class)
class TrackingDifferenceNavReportInputsIT {

  private static final LocalDate TUESDAY = LocalDate.of(2026, 4, 7);
  private static final LocalDate WEDNESDAY = LocalDate.of(2026, 4, 8);
  private static final LocalDate THURSDAY = LocalDate.of(2026, 4, 9);
  private static final LocalDate DAY_BEFORE_INDEPENDENCE_DAY = LocalDate.of(2026, 2, 23);
  private static final LocalDate INDEPENDENCE_DAY = LocalDate.of(2026, 2, 24);
  private static final LocalDate DAY_AFTER_INDEPENDENCE_DAY = LocalDate.of(2026, 2, 25);
  private static final LocalDate MODEL_EFFECTIVE_DATE = LocalDate.of(2026, 1, 1);
  private static final String HELD_ISIN = "IE00B4L5Y983";
  private static final String OTHER_ISIN = "IE00BFNM3P36";
  private static final BigDecimal UNITS_OUTSTANDING = new BigDecimal("100000");

  @Autowired TrackingDifferenceService service;
  @Autowired NavTrackingDifferenceGate gate;
  @Autowired ModelPortfolioAllocationRepository modelPortfolioAllocationRepository;
  @Autowired FundPositionRepository fundPositionRepository;
  @Autowired NavReportRepository navReportRepository;
  @Autowired InvestmentReportRepository investmentReportRepository;
  @Autowired FeeAccrualRepository feeAccrualRepository;
  @Autowired PositionPriceResolver positionPriceResolver;
  @Autowired JdbcClient jdbcClient;
  @Autowired SettableClock clock;

  @BeforeEach
  void setUp() {
    clock.fixAt(Instant.parse("2026-04-10T16:00:00Z"), ZoneId.of("Europe/Tallinn"));
    storeParameter(TRACKING_BREACH_THRESHOLD, new BigDecimal("0.002"));
    storeParameter(TRACKING_MAX_DAILY_RETURN, new BigDecimal("0.5"));
    modelPortfolioAllocationRepository.save(
        ModelPortfolioAllocation.builder()
            .fund(TUK75)
            .effectiveDate(MODEL_EFFECTIVE_DATE)
            .isin(HELD_ISIN)
            .weight(BigDecimal.ONE)
            .build());
  }

  @AfterEach
  void resetTheClock() {
    clock.reset();
  }

  @Test
  void aPriceStoredAfterTheNavRanButBeforeTheCheckCutoffNoLongerBreachesTheNavResidual() {
    storeCustodianDay(WEDNESDAY, "1000000");
    storeCustodianDay(THURSDAY, "1020000");
    storeNav(WEDNESDAY, "10.0000", "100.00", TUESDAY, "1000000");
    storeNav(THURSDAY, "10.2000", "102.00", THURSDAY, "1020000");
    givenTheFeedPrice(WEDNESDAY, "101.00");
    givenTheFeedPrice(THURSDAY, "102.00");

    var modelPortfolio = modelPortfolioCheck(service.checkFund(TUK75, THURSDAY));

    assertThat(modelPortfolio.navResidual()).isEqualByComparingTo("0");
    assertThat(modelPortfolio.navResidualBreach()).isFalse();
    assertThat(modelPortfolio.benchmarkReturn()).isEqualByComparingTo("0.02");
  }

  @Test
  void aHoldingTheNavReportDoesNotPriceIsStillPricedFromTheFeed() {
    storeCustodianDay(WEDNESDAY, "1000000");
    storeCustodianDay(THURSDAY, "1010000");
    storeNavWithoutHoldings(WEDNESDAY, "10.0000");
    storeNavWithoutHoldings(THURSDAY, "10.1000");
    givenTheFeedPrice(WEDNESDAY, "100.00");
    givenTheFeedPrice(THURSDAY, "101.00");

    var modelPortfolio = modelPortfolioCheck(service.checkFund(TUK75, THURSDAY));

    assertThat(modelPortfolio.benchmarkReturn()).isEqualByComparingTo("0.01");
    assertThat(modelPortfolio.navResidualBreach()).isFalse();
  }

  @Test
  void theBridgeLeavesNothingUnexplainedWhenTheCustodianPricesAHoldingADayBehindTheNav() {
    storeCustodianDay(WEDNESDAY, "1000000");
    storeCustodianDay(THURSDAY, "1010000");
    storeNav(WEDNESDAY, "10.0000", "100.00", WEDNESDAY, "1000000");
    storeNav(THURSDAY, "10.2000", "102.00", THURSDAY, "1020000");

    var bridge = modelPortfolioCheck(service.checkFund(TUK75, THURSDAY)).navFlow();

    assertThat(bridge).isNotNull();
    assertThat(bridge.openingNetAssets()).isEqualByComparingTo("1000000");
    assertThat(bridge.closingNetAssets()).isEqualByComparingTo("1020000");
    assertThat(bridge.marketPnl()).isEqualByComparingTo("20000");
    assertThat(bridge.unexplained()).isEqualByComparingTo("0");
  }

  @Test
  void
      theResidualAndTheBridgeWeighTheOpeningHoldingsAtTheNavsValuesWhenTheCustodianPricesOneADayBehind() {
    storeCustodianDay(WEDNESDAY, "500000");
    storeSecurity(WEDNESDAY, OTHER_ISIN, null, "400000");
    storePosition(WEDNESDAY, CASH, null, null, new BigDecimal("100000"));
    storeCustodianDay(THURSDAY, "510000");
    storeSecurity(THURSDAY, OTHER_ISIN, null, "500000");
    storePosition(THURSDAY, CASH, null, null, new BigDecimal("100000"));
    var wednesday = storeNav(WEDNESDAY, "11.0000", "100.00", WEDNESDAY, "500000");
    storeNavHolding(WEDNESDAY, wednesday, OTHER_ISIN, "50.00", "500000");
    var thursday = storeNav(THURSDAY, "11.1000", "102.00", THURSDAY, "510000");
    storeNavHolding(THURSDAY, thursday, OTHER_ISIN, "50.00", "500000");

    var modelPortfolio = modelPortfolioCheck(service.checkFund(TUK75, THURSDAY));

    assertThat(modelPortfolio.navResidual()).isEqualByComparingTo("0");
    var bridge = modelPortfolio.navFlow();
    assertThat(bridge).isNotNull();
    assertThat(bridge.openingNetAssets()).isEqualByComparingTo("1100000");
    assertThat(bridge.closingNetAssets()).isEqualByComparingTo("1110000");
    assertThat(bridge.marketPnl()).isEqualByComparingTo("10000");
    assertThat(bridge.unexplained()).isEqualByComparingTo("0");
  }

  @Test
  void theBridgeShowsTheAccruedFeeInFullWhenTheCustodianValuesTheSecuritiesBelowTheNav() {
    storeCustodianDay(WEDNESDAY, "800000");
    storeCustodianDay(THURSDAY, "800000");
    storePosition(THURSDAY, LIABILITY, null, null, new BigDecimal("-100"));
    storeNav(WEDNESDAY, "10.0000", "100.00", WEDNESDAY, "1000000");
    storeNav(THURSDAY, "9.9990", "100.00", THURSDAY, "1000000");
    storeManagementFee(THURSDAY, "100");

    var bridge = modelPortfolioCheck(service.checkFund(TUK75, THURSDAY)).navFlow();

    assertThat(bridge).isNotNull();
    assertThat(bridge.feeAccrual()).isEqualByComparingTo("100");
    assertThat(bridge.unexplained()).isEqualByComparingTo("0");
  }

  @Test
  void aPurchaseTheCustodianBooksWithItsPayableOnTradeDateLeavesNothingUnexplained() {
    storeSecurity(WEDNESDAY, HELD_ISIN, new BigDecimal("10000"), "1000000");
    storePosition(WEDNESDAY, CASH, null, null, new BigDecimal("200000"));
    storePosition(WEDNESDAY, UNITS, null, UNITS_OUTSTANDING, null);
    storeSecurity(THURSDAY, HELD_ISIN, new BigDecimal("11000"), "1100000");
    storePosition(THURSDAY, CASH, null, null, new BigDecimal("200000"));
    storePosition(THURSDAY, LIABILITY, null, null, new BigDecimal("-101000"));
    storePosition(THURSDAY, UNITS, null, UNITS_OUTSTANDING, null);
    storeNav(WEDNESDAY, "12.0000", "100.00", WEDNESDAY, "1000000");
    storeNav(THURSDAY, "12.1000", "101.00", THURSDAY, "1111000");

    var modelPortfolio = modelPortfolioCheck(service.checkFund(TUK75, THURSDAY));

    assertThat(modelPortfolio.navResidual()).isEqualByComparingTo("0");
    var bridge = modelPortfolio.navFlow();
    assertThat(bridge).isNotNull();
    assertThat(bridge.tradeFlow().atMark()).isEqualByComparingTo("101000");
    assertThat(bridge.openingNetAssets()).isEqualByComparingTo("1200000");
    assertThat(bridge.closingNetAssets()).isEqualByComparingTo("1210000");
    assertThat(bridge.unexplained()).isEqualByComparingTo("0");
  }

  @Test
  void aHoldingSoldOutDuringTheDayIsValuedAtItsSalePriceAndNotAtALaterFeedPrice() {
    storeTheSaleOfHalfTheFund();
    storeTheCustodiansTradeList(THURSDAY, sell(THURSDAY, "5000", "102.00"));
    givenTheFeedPrice(WEDNESDAY, "101.00");
    givenTheFeedPrice(THURSDAY, "102.00");

    var modelPortfolio = modelPortfolioCheck(service.checkFund(TUK75, THURSDAY));

    assertThat(modelPortfolio.navResidual()).isEqualByComparingTo("0");
    assertThat(modelPortfolio.navResidualBreach()).isFalse();
    var bridge = modelPortfolio.navFlow();
    assertThat(bridge).isNotNull();
    assertThat(bridge.openingNetAssets()).isEqualByComparingTo("1000000");
    assertThat(bridge.closingNetAssets()).isEqualByComparingTo("1010000");
    assertThat(bridge.marketPnl()).isEqualByComparingTo("10000");
    assertThat(bridge.unexplained()).isEqualByComparingTo("0");
  }

  @Test
  void aHoldingSoldOutOverTwoDaysIsValuedAtTheSalePriceOfTheDayItLeftTheNav() {
    storeTheSaleOfHalfTheFund();
    storeTheCustodiansTradeList(
        THURSDAY, sell(WEDNESDAY, "3000", "99.00"), sell(THURSDAY, "5000", "102.00"));
    givenTheFeedPrice(WEDNESDAY, "101.00");
    givenTheFeedPrice(THURSDAY, "102.00");

    var modelPortfolio = modelPortfolioCheck(service.checkFund(TUK75, THURSDAY));

    assertThat(modelPortfolio.navResidual()).isEqualByComparingTo("0");
    assertThat(modelPortfolio.navFlow()).isNotNull();
    assertThat(modelPortfolio.navFlow().unexplained()).isEqualByComparingTo("0");
  }

  @Test
  void aHoldingSoldOutWithoutItsSaleOnTheTradeListIsNamedInsteadOfPricedFromTheFeed() {
    storeTheSaleOfHalfTheFund();
    givenTheFeedPrice(WEDNESDAY, "101.00");
    givenTheFeedPrice(THURSDAY, "102.00");

    var modelPortfolio = modelPortfolioCheck(service.checkFund(TUK75, THURSDAY));

    assertThat(modelPortfolio.navResidual()).isNull();
    assertThat(modelPortfolio.navFlow()).isNull();
    assertThat(modelPortfolio.unmatchedExits())
        .extracting(UnmatchedExit::describe)
        .containsExactly("isin=" + HELD_ISIN + ", openingUnits=5000, listedSaleUnits=none");
  }

  @Test
  void aHoldingThatLeftTheNavReportWithoutAListedSaleHoldsTheNav() {
    storeTheSaleOfHalfTheFund();
    givenTheFeedPrice(WEDNESDAY, "101.00");
    givenTheFeedPrice(THURSDAY, "102.00");

    var hold = gate.check(TUK75, THURSDAY);

    assertThat(hold).isPresent();
    assertThat(hold.get())
        .contains("fund=TUK75")
        .contains("isin=" + HELD_ISIN)
        .contains("openingUnits=5000")
        .contains("listedSaleUnits=none");
  }

  @Test
  void aHoldingThatLeftTheNavReportWithOnlyPartOfItsUnitsSoldOnTheTradeListHoldsTheNav() {
    storeTheSaleOfHalfTheFund();
    storeTheCustodiansTradeList(THURSDAY, sell(THURSDAY, "3000", "102.00"));
    givenTheFeedPrice(WEDNESDAY, "101.00");
    givenTheFeedPrice(THURSDAY, "102.00");

    var hold = gate.check(TUK75, THURSDAY);

    assertThat(hold).isPresent();
    assertThat(hold.get()).contains("openingUnits=5000").contains("listedSaleUnits=3000");
  }

  @Test
  void everyHoldingLeavingTheNavReportWithoutAListedSaleHoldsTheNav() {
    storeSecurity(WEDNESDAY, HELD_ISIN, new BigDecimal("10000"), "1000000");
    storePosition(WEDNESDAY, UNITS, null, UNITS_OUTSTANDING, null);
    storePosition(THURSDAY, UNITS, null, UNITS_OUTSTANDING, null);
    var wednesday = storeNavWithoutHoldings(WEDNESDAY, "10.0000");
    storeNavLine(WEDNESDAY, wednesday, HELD_ISIN, "10000", "100.00", WEDNESDAY, "1000000");
    storeNavWithoutHoldings(THURSDAY, "0.0100");
    givenTheFeedPrice(WEDNESDAY, "100.00");
    givenTheFeedPrice(THURSDAY, "100.00");

    var hold = gate.check(TUK75, THURSDAY);

    assertThat(hold).isPresent();
    assertThat(hold.get())
        .contains("isin=" + HELD_ISIN)
        .contains("openingUnits=10000")
        .contains("listedSaleUnits=none");
  }

  @Test
  void theHoldClearsOnceTheSaleOfAllTheHoldingsUnitsIsOnTheTradeList() {
    storeTheSaleOfHalfTheFund();
    storeTheCustodiansTradeList(THURSDAY, sell(THURSDAY, "5000", "102.00"));
    givenTheFeedPrice(WEDNESDAY, "101.00");
    givenTheFeedPrice(THURSDAY, "102.00");

    assertThat(gate.check(TUK75, THURSDAY)).isEmpty();
  }

  @Test
  void aHoldingSoldOutOnAnEstonianPublicHolidayWhileTheMarketsWereOpenDoesNotHoldTheNav() {
    storeTheSaleOfHalfTheFund(DAY_BEFORE_INDEPENDENCE_DAY, DAY_AFTER_INDEPENDENCE_DAY);
    storeTheCustodiansTradeList(
        DAY_AFTER_INDEPENDENCE_DAY, sell(INDEPENDENCE_DAY, "5000", "102.00"));
    givenTheFeedPrice(DAY_BEFORE_INDEPENDENCE_DAY, "101.00");
    givenTheFeedPrice(DAY_AFTER_INDEPENDENCE_DAY, "102.00");

    assertThat(gate.check(TUK75, DAY_AFTER_INDEPENDENCE_DAY)).isEmpty();
  }

  @Test
  void theHoldClearsOnceTheHoldingsLineIsBackInTheNavReport() {
    storeSecurity(WEDNESDAY, HELD_ISIN, new BigDecimal("5000"), "500000");
    storeSecurity(WEDNESDAY, OTHER_ISIN, new BigDecimal("10000"), "500000");
    storePosition(WEDNESDAY, UNITS, null, UNITS_OUTSTANDING, null);
    storeSecurity(THURSDAY, HELD_ISIN, new BigDecimal("5000"), "510000");
    storeSecurity(THURSDAY, OTHER_ISIN, new BigDecimal("10000"), "500000");
    storePosition(THURSDAY, UNITS, null, UNITS_OUTSTANDING, null);
    var wednesday = storeNavWithoutHoldings(WEDNESDAY, "10.0000");
    storeNavLine(WEDNESDAY, wednesday, HELD_ISIN, "5000", "100.00", WEDNESDAY, "500000");
    storeNavLine(WEDNESDAY, wednesday, OTHER_ISIN, "10000", "50.00", WEDNESDAY, "500000");
    var thursday = storeNavWithoutHoldings(THURSDAY, "10.1000");
    storeNavLine(THURSDAY, thursday, HELD_ISIN, "5000", "102.00", THURSDAY, "510000");
    storeNavLine(THURSDAY, thursday, OTHER_ISIN, "10000", "50.00", THURSDAY, "500000");

    assertThat(gate.check(TUK75, THURSDAY)).isEmpty();
  }

  private void storeTheSaleOfHalfTheFund() {
    storeTheSaleOfHalfTheFund(WEDNESDAY, THURSDAY);
  }

  private void storeTheSaleOfHalfTheFund(LocalDate openingDate, LocalDate closingDate) {
    storeSecurity(openingDate, HELD_ISIN, new BigDecimal("5000"), "500000");
    storeSecurity(openingDate, OTHER_ISIN, new BigDecimal("10000"), "500000");
    storePosition(openingDate, UNITS, null, UNITS_OUTSTANDING, null);
    storeSecurity(closingDate, OTHER_ISIN, new BigDecimal("10000"), "500000");
    storePosition(closingDate, RECEIVABLES, null, null, new BigDecimal("510000"));
    storePosition(closingDate, UNITS, null, UNITS_OUTSTANDING, null);
    var opening = storeNavWithoutHoldings(openingDate, "10.0000");
    storeNavLine(openingDate, opening, HELD_ISIN, "5000", "100.00", openingDate, "500000");
    storeNavLine(openingDate, opening, OTHER_ISIN, "10000", "50.00", openingDate, "500000");
    var closing = storeNavWithoutHoldings(closingDate, "10.1000");
    storeNavLine(closingDate, closing, OTHER_ISIN, "10000", "50.00", closingDate, "500000");
  }

  @SafeVarargs
  private void storeTheCustodiansTradeList(LocalDate asOfDate, Map<String, Object>... sells) {
    investmentReportRepository.save(
        InvestmentReport.builder()
            .provider(SEB)
            .reportType(PENDING_TRANSACTIONS)
            .reportDate(asOfDate.plusDays(1))
            .rawData(List.of(sells))
            .metadata(Map.of("asOfDate", asOfDate.toString()))
            .createdAt(clock.instant())
            .build());
  }

  private static Map<String, Object> sell(LocalDate tradeDate, String quantity, String price) {
    return Map.of(
        "Our ref",
        "REF-" + HELD_ISIN + "-" + tradeDate,
        "Client name",
        TUK75.getDisplayName(),
        "ISIN",
        HELD_ISIN,
        "Quantity",
        quantity,
        "Price",
        price,
        "Buy/Sell",
        "SELL",
        "Trade date",
        tradeDate.atStartOfDay(UTC).toInstant().toString());
  }

  private static TrackingDifferenceResult modelPortfolioCheck(FundCheck check) {
    return check.results().stream()
        .filter(result -> result.checkType() == MODEL_PORTFOLIO)
        .findFirst()
        .orElseThrow();
  }

  private void storeManagementFee(LocalDate accrualDate, String dailyAmount) {
    feeAccrualRepository.save(
        FeeAccrual.builder()
            .fund(TUK75)
            .feeType(MANAGEMENT)
            .accrualDate(accrualDate)
            .feeMonth(accrualDate.withDayOfMonth(1))
            .baseValue(new BigDecimal("1000000"))
            .annualRate(new BigDecimal("0.0365"))
            .dailyAmountGross(new BigDecimal(dailyAmount))
            .daysInYear(365)
            .build());
  }

  private void storeCustodianDay(LocalDate navDate, String securitiesValue) {
    storeSecurity(navDate, HELD_ISIN, null, securitiesValue);
    storePosition(navDate, UNITS, null, UNITS_OUTSTANDING, null);
  }

  private void storeSecurity(
      LocalDate navDate, String isin, BigDecimal quantity, String marketValue) {
    storePosition(navDate, SECURITY, isin, quantity, new BigDecimal(marketValue));
  }

  private void storePosition(
      LocalDate navDate,
      AccountType accountType,
      String isin,
      BigDecimal quantity,
      BigDecimal marketValue) {
    fundPositionRepository.save(
        FundPosition.builder()
            .fund(TUK75)
            .navDate(navDate)
            .accountType(accountType)
            .accountName(isin == null ? "Synthetic " + accountType : "Synthetic " + isin)
            .accountId(isin)
            .quantity(quantity)
            .marketValue(marketValue)
            .build());
  }

  private UUID storeNav(
      LocalDate navDate,
      String navPerUnit,
      String holdingPrice,
      LocalDate holdingPriceDate,
      String holdingValue) {
    var calculationId = storeNavWithoutHoldings(navDate, navPerUnit);
    storeNavLine(
        navDate, calculationId, HELD_ISIN, null, holdingPrice, holdingPriceDate, holdingValue);
    return calculationId;
  }

  private void storeNavHolding(
      LocalDate navDate, UUID calculationId, String isin, String price, String value) {
    storeNavLine(navDate, calculationId, isin, null, price, navDate, value);
  }

  private void storeNavLine(
      LocalDate navDate,
      UUID calculationId,
      String isin,
      String quantity,
      String price,
      LocalDate priceDate,
      String value) {
    navReportRepository.save(
        sentLine(navDate, calculationId)
            .accountType("SECURITY")
            .accountName("Synthetic equity fund " + isin)
            .accountId(isin)
            .quantity(quantity == null ? null : new BigDecimal(quantity))
            .marketPrice(new BigDecimal(price))
            .priceDate(priceDate)
            .marketValue(new BigDecimal(value))
            .build());
  }

  private UUID storeNavWithoutHoldings(LocalDate navDate, String navPerUnit) {
    var calculationId = UUID.randomUUID();
    navReportRepository.save(
        sentLine(navDate, calculationId)
            .accountType("NAV")
            .accountName("Net asset value per unit")
            .marketPrice(new BigDecimal(navPerUnit))
            .build());
    return calculationId;
  }

  private static NavReportRow.NavReportRowBuilder sentLine(LocalDate navDate, UUID calculationId) {
    return NavReportRow.builder()
        .navDate(navDate)
        .fundCode(TUK75.getCode())
        .calculationId(calculationId)
        .publishedAt(navDate.plusDays(1).atTime(9, 0).toInstant(UTC));
  }

  private void givenTheFeedPrice(LocalDate priceDate, String price) {
    given(positionPriceResolver.resolve(eq(HELD_ISIN), eq(priceDate), any(Instant.class)))
        .willReturn(
            Optional.of(
                ResolvedPrice.builder()
                    .usedPrice(new BigDecimal(price))
                    .priceDate(priceDate)
                    .validationStatus(OK)
                    .build()));
  }

  private void storeParameter(InvestmentParameter parameter, BigDecimal numericValue) {
    jdbcClient
        .sql(
            """
            INSERT INTO investment_parameter (effective_date, parameter_name, numeric_value)
            VALUES (:effectiveDate, :name, :numericValue)
            """)
        .param("effectiveDate", MODEL_EFFECTIVE_DATE)
        .param("name", parameter.name())
        .param("numericValue", numericValue)
        .update();
  }
}
