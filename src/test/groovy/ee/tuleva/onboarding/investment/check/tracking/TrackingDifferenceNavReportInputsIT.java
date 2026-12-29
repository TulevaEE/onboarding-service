package ee.tuleva.onboarding.investment.check.tracking;

import static ee.tuleva.onboarding.comparisons.fundvalue.ValidationStatus.OK;
import static ee.tuleva.onboarding.investment.TrackingCheckType.MODEL_PORTFOLIO;
import static ee.tuleva.onboarding.investment.config.InvestmentParameter.TRACKING_BREACH_THRESHOLD;
import static ee.tuleva.onboarding.investment.config.InvestmentParameter.TRACKING_MAX_DAILY_RETURN;
import static ee.tuleva.onboarding.investment.position.AccountType.CASH;
import static ee.tuleva.onboarding.investment.position.AccountType.LIABILITY;
import static ee.tuleva.onboarding.investment.position.AccountType.SECURITY;
import static ee.tuleva.onboarding.investment.position.AccountType.UNITS;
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
import ee.tuleva.onboarding.investment.portfolio.ModelPortfolioAllocation;
import ee.tuleva.onboarding.investment.portfolio.ModelPortfolioAllocationRepository;
import ee.tuleva.onboarding.investment.position.AccountType;
import ee.tuleva.onboarding.investment.position.FundPosition;
import ee.tuleva.onboarding.investment.position.FundPositionRepository;
import ee.tuleva.onboarding.savings.fund.nav.NavReportRepository;
import ee.tuleva.onboarding.savings.fund.nav.NavReportRow;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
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
  private static final LocalDate MODEL_EFFECTIVE_DATE = LocalDate.of(2026, 1, 1);
  private static final String HELD_ISIN = "IE00B4L5Y983";
  private static final String OTHER_ISIN = "IE00BFNM3P36";
  private static final BigDecimal UNITS_OUTSTANDING = new BigDecimal("100000");

  @Autowired TrackingDifferenceService service;
  @Autowired ModelPortfolioAllocationRepository modelPortfolioAllocationRepository;
  @Autowired FundPositionRepository fundPositionRepository;
  @Autowired NavReportRepository navReportRepository;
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

  private static TrackingDifferenceResult modelPortfolioCheck(FundCheck check) {
    return check.results().stream()
        .filter(result -> result.checkType() == MODEL_PORTFOLIO)
        .findFirst()
        .orElseThrow();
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
    storeNavLine(navDate, calculationId, HELD_ISIN, holdingPrice, holdingPriceDate, holdingValue);
    return calculationId;
  }

  private void storeNavHolding(
      LocalDate navDate, UUID calculationId, String isin, String price, String value) {
    storeNavLine(navDate, calculationId, isin, price, navDate, value);
  }

  private void storeNavLine(
      LocalDate navDate,
      UUID calculationId,
      String isin,
      String price,
      LocalDate priceDate,
      String value) {
    navReportRepository.save(
        sentLine(navDate, calculationId)
            .accountType("SECURITY")
            .accountName("Synthetic equity fund")
            .accountId(isin)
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
