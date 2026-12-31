package ee.tuleva.onboarding.investment.check.tracking;

import static ee.tuleva.onboarding.comparisons.fundvalue.ValidationStatus.OK;
import static ee.tuleva.onboarding.comparisons.fundvalue.ValidationStatus.PRICE_DISCREPANCY;
import static ee.tuleva.onboarding.tulevafund.TulevaFund.TUV100;
import static java.math.BigDecimal.TEN;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

import ee.tuleva.onboarding.comparisons.fundvalue.PositionPriceResolver;
import ee.tuleva.onboarding.comparisons.fundvalue.ResolvedPrice;
import ee.tuleva.onboarding.comparisons.fundvalue.ValidationStatus;
import ee.tuleva.onboarding.deadline.PublicHolidays;
import ee.tuleva.onboarding.investment.check.tracking.HoldingsAtNav.Line;
import ee.tuleva.onboarding.investment.check.tracking.TrackingDifferenceCalculator.PriceSnapshot;
import ee.tuleva.onboarding.investment.transaction.ExecutedPrice;
import ee.tuleva.onboarding.investment.transaction.ExecutedPriceSource;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class HoldingPricesTest {

  private static final String ISIN = "IE00B4L5Y983";
  private static final String OTHER_ISIN = "IE00BFNM3P36";
  private static final LocalDate DAY_BEFORE_CHRISTMAS_EVE = LocalDate.of(2026, 12, 23);
  private static final LocalDate THE_DAY_BEFORE = LocalDate.of(2026, 12, 22);
  private static final Instant FIVE_MINUTES_AFTER_THE_FIRST_WORKING_DAY_CUTOFF_AFTER_CHRISTMAS =
      Instant.parse("2026-12-28T13:25:00Z");
  private static final Instant FIVE_MINUTES_AFTER_THE_CUTOFF_OF_THE_DAY_BEFORE_CHRISTMAS_EVE =
      Instant.parse("2026-12-23T13:25:00Z");

  @Mock NavReportHoldings navReportHoldings;
  @Mock PositionPriceResolver positionPriceResolver;
  @Mock ExecutedPriceSource executedPriceSource;

  private HoldingPrices holdingPrices;

  @BeforeEach
  void setUp() {
    holdingPrices =
        new HoldingPrices(
            navReportHoldings, positionPriceResolver, new PublicHolidays(), executedPriceSource);
  }

  @Test
  void takesThePricesAndPriceDatesTheNavUsedOnBothDaysEvenWhenTheFeedHasFresherOnes() {
    givenTheNavPriced(
        THE_DAY_BEFORE, new Line(ISIN, null, new BigDecimal("14.40"), THE_DAY_BEFORE, TEN));
    givenTheNavPriced(
        DAY_BEFORE_CHRISTMAS_EVE,
        new Line(ISIN, null, new BigDecimal("14.50"), THE_DAY_BEFORE, TEN));

    var prices = pricesOf(ISIN);

    assertThat(prices)
        .isEqualTo(
            new PricePair(
                new PriceSnapshot(new BigDecimal("14.50"), THE_DAY_BEFORE),
                new PriceSnapshot(new BigDecimal("14.40"), THE_DAY_BEFORE)));
    verify(positionPriceResolver, never()).resolve(any(), any(), any());
  }

  @Test
  void pricesBothDaysFromTheFeedAtFivePastEachCalculationDaysCutoffWhenTheCheckDayHasNoNavLine() {
    givenTheNavPriced(
        THE_DAY_BEFORE, new Line(ISIN, null, new BigDecimal("14.40"), THE_DAY_BEFORE, TEN));
    givenTheNavPriced(DAY_BEFORE_CHRISTMAS_EVE);
    given(
            positionPriceResolver.resolve(
                ISIN,
                DAY_BEFORE_CHRISTMAS_EVE,
                FIVE_MINUTES_AFTER_THE_FIRST_WORKING_DAY_CUTOFF_AFTER_CHRISTMAS))
        .willReturn(resolved("14.20", DAY_BEFORE_CHRISTMAS_EVE, OK));
    given(
            positionPriceResolver.resolve(
                ISIN,
                THE_DAY_BEFORE,
                FIVE_MINUTES_AFTER_THE_CUTOFF_OF_THE_DAY_BEFORE_CHRISTMAS_EVE))
        .willReturn(resolved("14.10", THE_DAY_BEFORE, OK));

    var prices = pricesOf(ISIN);

    assertThat(prices)
        .isEqualTo(
            new PricePair(
                new PriceSnapshot(new BigDecimal("14.20"), DAY_BEFORE_CHRISTMAS_EVE),
                new PriceSnapshot(new BigDecimal("14.10"), THE_DAY_BEFORE)));
  }

  @Test
  void pricesBothDaysFromTheFeedWhenThePreviousDaysNavLineCarriesNoPriceDate() {
    givenTheNavPriced(THE_DAY_BEFORE, new Line(ISIN, null, new BigDecimal("14.40"), null, TEN));
    givenTheNavPriced(
        DAY_BEFORE_CHRISTMAS_EVE,
        new Line(ISIN, null, new BigDecimal("14.50"), DAY_BEFORE_CHRISTMAS_EVE, TEN));
    given(positionPriceResolver.resolve(eq(ISIN), eq(DAY_BEFORE_CHRISTMAS_EVE), any()))
        .willReturn(resolved("14.20", DAY_BEFORE_CHRISTMAS_EVE, OK));
    given(positionPriceResolver.resolve(eq(ISIN), eq(THE_DAY_BEFORE), any()))
        .willReturn(resolved("14.10", THE_DAY_BEFORE, OK));

    var prices = pricesOf(ISIN);

    assertThat(prices)
        .isEqualTo(
            new PricePair(
                new PriceSnapshot(new BigDecimal("14.20"), DAY_BEFORE_CHRISTMAS_EVE),
                new PriceSnapshot(new BigDecimal("14.10"), THE_DAY_BEFORE)));
  }

  @Test
  void leavesADayUnpricedWhenItsFeedPriceFailedValidation() {
    givenTheNavPriced(THE_DAY_BEFORE);
    givenTheNavPriced(DAY_BEFORE_CHRISTMAS_EVE);
    given(positionPriceResolver.resolve(eq(ISIN), eq(DAY_BEFORE_CHRISTMAS_EVE), any()))
        .willReturn(resolved("14.20", DAY_BEFORE_CHRISTMAS_EVE, PRICE_DISCREPANCY));
    given(positionPriceResolver.resolve(eq(ISIN), eq(THE_DAY_BEFORE), any()))
        .willReturn(resolved("14.10", THE_DAY_BEFORE, OK));

    var prices = pricesOf(ISIN);

    assertThat(prices)
        .isEqualTo(
            new PricePair(
                new PriceSnapshot(null, null),
                new PriceSnapshot(new BigDecimal("14.10"), THE_DAY_BEFORE)));
  }

  @Test
  void leavesTheHoldingUnpricedWhenNeitherTheNavNorTheFeedPricesIt() {
    givenTheNavPriced(THE_DAY_BEFORE);
    givenTheNavPriced(DAY_BEFORE_CHRISTMAS_EVE);
    given(positionPriceResolver.resolve(any(), any(), any())).willReturn(Optional.empty());

    var prices = pricesOf(ISIN);

    assertThat(prices)
        .isEqualTo(new PricePair(new PriceSnapshot(null, null), new PriceSnapshot(null, null)));
  }

  @Test
  void valuesAnOpeningHoldingTheNavNoLongerListsAtItsOpeningNavPriceAndTheSalePriceOfAllItsUnits() {
    givenTheNavPriced(THE_DAY_BEFORE, openingLine("5000"), otherLine());
    givenTheNavPriced(DAY_BEFORE_CHRISTMAS_EVE, otherLine());
    givenTheTradeListSold(
        new ExecutedPrice(
            new BigDecimal("102.00"), new BigDecimal("5000"), DAY_BEFORE_CHRISTMAS_EVE));

    var prices = openingPricesOf(ISIN);

    assertThat(prices)
        .isEqualTo(
            new PricePair(
                new PriceSnapshot(new BigDecimal("102.00"), DAY_BEFORE_CHRISTMAS_EVE),
                new PriceSnapshot(new BigDecimal("100.00"), THE_DAY_BEFORE)));
    verifyNoInteractions(positionPriceResolver);
  }

  @Test
  void reportsAnExitAsUnmatchedWhileTheTradeListHasNoSaleOfIt() {
    givenTheNavPriced(THE_DAY_BEFORE, openingLine("5000"), otherLine());
    givenTheNavPriced(DAY_BEFORE_CHRISTMAS_EVE, otherLine());
    given(
            executedPriceSource.executedSellPricesByFundTradedSince(
                THE_DAY_BEFORE, DAY_BEFORE_CHRISTMAS_EVE))
        .willReturn(Map.of());

    var prices = openingPricesOf(ISIN);

    assertThat(prices).isEqualTo(new UnmatchedExit(ISIN, new BigDecimal("5000"), null));
    verifyNoInteractions(positionPriceResolver);
  }

  @Test
  void reportsAnExitAsUnmatchedWhenTheClosingNavListsNoSecuritiesAndNoSaleIsListed() {
    givenTheNavPriced(THE_DAY_BEFORE, openingLine("5000"));
    givenTheNavPriced(DAY_BEFORE_CHRISTMAS_EVE);
    given(
            executedPriceSource.executedSellPricesByFundTradedSince(
                THE_DAY_BEFORE, DAY_BEFORE_CHRISTMAS_EVE))
        .willReturn(Map.of());

    var prices = openingPricesOf(ISIN);

    assertThat(prices).isEqualTo(new UnmatchedExit(ISIN, new BigDecimal("5000"), null));
    verifyNoInteractions(positionPriceResolver);
  }

  @Test
  void reportsAnExitAsUnmatchedWhenTheTradeListCannotBeRead() {
    givenTheNavPriced(THE_DAY_BEFORE, openingLine("5000"), otherLine());
    givenTheNavPriced(DAY_BEFORE_CHRISTMAS_EVE, otherLine());
    given(
            executedPriceSource.executedSellPricesByFundTradedSince(
                THE_DAY_BEFORE, DAY_BEFORE_CHRISTMAS_EVE))
        .willThrow(new IllegalStateException("unreadable trade list"));

    var prices = openingPricesOf(ISIN);

    assertThat(prices).isEqualTo(new UnmatchedExit(ISIN, new BigDecimal("5000"), null));
  }

  @Test
  void reportsAnExitAsUnmatchedWhenTheDaysSalesCoverOnlyPartOfTheUnitsItOpenedWith() {
    givenTheNavPriced(THE_DAY_BEFORE, openingLine("5000"), otherLine());
    givenTheNavPriced(DAY_BEFORE_CHRISTMAS_EVE, otherLine());
    givenTheTradeListSold(
        new ExecutedPrice(
            new BigDecimal("101.50"), new BigDecimal("3000"), DAY_BEFORE_CHRISTMAS_EVE));

    var prices = openingPricesOf(ISIN);

    assertThat(prices)
        .isEqualTo(new UnmatchedExit(ISIN, new BigDecimal("5000"), new BigDecimal("3000")));
    verifyNoInteractions(positionPriceResolver);
  }

  @Test
  void closesAnExitWhoseListedUnitsTheCustodianRoundedToTenSignificantDigits() {
    givenTheNavPriced(THE_DAY_BEFORE, openingLine("18811874.096"), otherLine());
    givenTheNavPriced(DAY_BEFORE_CHRISTMAS_EVE, otherLine());
    givenTheTradeListSold(
        new ExecutedPrice(
            new BigDecimal("102.00"), new BigDecimal("18811874.1"), DAY_BEFORE_CHRISTMAS_EVE));

    var prices = openingPricesOf(ISIN);

    assertThat(prices)
        .isEqualTo(
            new PricePair(
                new PriceSnapshot(new BigDecimal("102.00"), DAY_BEFORE_CHRISTMAS_EVE),
                new PriceSnapshot(new BigDecimal("100.00"), THE_DAY_BEFORE)));
  }

  @Test
  void closesAnExitWhoseFillsTheCustodianRoundedToTenSignificantDigitsOneByOne() {
    givenTheNavPriced(THE_DAY_BEFORE, openingLine("18811874.096"), otherLine());
    givenTheNavPriced(DAY_BEFORE_CHRISTMAS_EVE, otherLine());
    givenTheTradeListSold(
        new ExecutedPrice(
            new BigDecimal("102.00"),
            new BigDecimal("10000000.04").add(new BigDecimal("8811874.052")),
            DAY_BEFORE_CHRISTMAS_EVE));

    var prices = openingPricesOf(ISIN);

    assertThat(prices)
        .isEqualTo(
            new PricePair(
                new PriceSnapshot(new BigDecimal("102.00"), DAY_BEFORE_CHRISTMAS_EVE),
                new PriceSnapshot(new BigDecimal("100.00"), THE_DAY_BEFORE)));
  }

  @Test
  void closesAFractionalExitTheNavReportListedRoundedToThreeDecimals() {
    givenTheNavPriced(THE_DAY_BEFORE, openingLine("100.123"), otherLine());
    givenTheNavPriced(DAY_BEFORE_CHRISTMAS_EVE, otherLine());
    givenTheTradeListSold(
        new ExecutedPrice(
            new BigDecimal("102.00"), new BigDecimal("100.1234"), DAY_BEFORE_CHRISTMAS_EVE));

    var prices = openingPricesOf(ISIN);

    assertThat(prices)
        .isEqualTo(
            new PricePair(
                new PriceSnapshot(new BigDecimal("102.00"), DAY_BEFORE_CHRISTMAS_EVE),
                new PriceSnapshot(new BigDecimal("100.00"), THE_DAY_BEFORE)));
  }

  @Test
  void reportsAnExitAsUnmatchedWhenTheOpeningNavLineCarriesNoUnits() {
    givenTheNavPriced(
        THE_DAY_BEFORE,
        new Line(ISIN, null, new BigDecimal("100.00"), THE_DAY_BEFORE, TEN),
        otherLine());
    givenTheNavPriced(DAY_BEFORE_CHRISTMAS_EVE, otherLine());
    givenTheTradeListSold(
        new ExecutedPrice(
            new BigDecimal("102.00"), new BigDecimal("5000"), DAY_BEFORE_CHRISTMAS_EVE));

    var prices = openingPricesOf(ISIN);

    assertThat(prices).isEqualTo(new UnmatchedExit(ISIN, null, new BigDecimal("5000")));
  }

  @Test
  void pricesAnOpeningHoldingTheNavListsOnBothDaysWithoutReadingTheTradeList() {
    givenTheNavPriced(THE_DAY_BEFORE, openingLine("5000"));
    givenTheNavPriced(
        DAY_BEFORE_CHRISTMAS_EVE,
        new Line(
            ISIN, new BigDecimal("5000"), new BigDecimal("101.00"), DAY_BEFORE_CHRISTMAS_EVE, TEN));

    var prices = openingPricesOf(ISIN);

    assertThat(prices)
        .isEqualTo(
            new PricePair(
                new PriceSnapshot(new BigDecimal("101.00"), DAY_BEFORE_CHRISTMAS_EVE),
                new PriceSnapshot(new BigDecimal("100.00"), THE_DAY_BEFORE)));
    verifyNoInteractions(executedPriceSource, positionPriceResolver);
  }

  @Test
  void stillPricesAnOpeningHoldingFromTheFeedWhenNeitherDayHasNavLines() {
    givenTheNavPriced(THE_DAY_BEFORE);
    givenTheNavPriced(DAY_BEFORE_CHRISTMAS_EVE);
    given(positionPriceResolver.resolve(eq(ISIN), eq(DAY_BEFORE_CHRISTMAS_EVE), any()))
        .willReturn(resolved("14.20", DAY_BEFORE_CHRISTMAS_EVE, OK));
    given(positionPriceResolver.resolve(eq(ISIN), eq(THE_DAY_BEFORE), any()))
        .willReturn(resolved("14.10", THE_DAY_BEFORE, OK));

    var prices = openingPricesOf(ISIN);

    assertThat(prices)
        .isEqualTo(
            new PricePair(
                new PriceSnapshot(new BigDecimal("14.20"), DAY_BEFORE_CHRISTMAS_EVE),
                new PriceSnapshot(new BigDecimal("14.10"), THE_DAY_BEFORE)));
    verifyNoInteractions(executedPriceSource);
  }

  @Test
  void theModelPortfolioPricesAHoldingTheNavNoLongerListsFromTheFeedOnBothDays() {
    givenTheNavPriced(THE_DAY_BEFORE, openingLine("5000"), otherLine());
    givenTheNavPriced(DAY_BEFORE_CHRISTMAS_EVE, otherLine());
    given(positionPriceResolver.resolve(eq(ISIN), eq(DAY_BEFORE_CHRISTMAS_EVE), any()))
        .willReturn(resolved("102.00", DAY_BEFORE_CHRISTMAS_EVE, OK));
    given(positionPriceResolver.resolve(eq(ISIN), eq(THE_DAY_BEFORE), any()))
        .willReturn(resolved("101.00", THE_DAY_BEFORE, OK));

    var prices = pricesOf(ISIN);

    assertThat(prices)
        .isEqualTo(
            new PricePair(
                new PriceSnapshot(new BigDecimal("102.00"), DAY_BEFORE_CHRISTMAS_EVE),
                new PriceSnapshot(new BigDecimal("101.00"), THE_DAY_BEFORE)));
    verifyNoInteractions(executedPriceSource);
  }

  private OpeningHoldingValuation openingPricesOf(String isin) {
    return holdingPrices
        .ofOpeningHoldings(TUV100, THE_DAY_BEFORE, DAY_BEFORE_CHRISTMAS_EVE)
        .apply(isin);
  }

  private void givenTheTradeListSold(ExecutedPrice sale) {
    given(
            executedPriceSource.executedSellPricesByFundTradedSince(
                THE_DAY_BEFORE, DAY_BEFORE_CHRISTMAS_EVE))
        .willReturn(Map.of(TUV100, Map.of(ISIN, sale)));
  }

  private static Line openingLine(String quantity) {
    return new Line(ISIN, new BigDecimal(quantity), new BigDecimal("100.00"), THE_DAY_BEFORE, TEN);
  }

  private static Line otherLine() {
    return new Line(OTHER_ISIN, TEN, TEN, THE_DAY_BEFORE, new BigDecimal("100"));
  }

  private PricePair pricesOf(String isin) {
    return holdingPrices.between(TUV100, THE_DAY_BEFORE, DAY_BEFORE_CHRISTMAS_EVE).apply(isin);
  }

  private void givenTheNavPriced(LocalDate navDate, Line... lines) {
    given(navReportHoldings.find(TUV100, navDate)).willReturn(new HoldingsAtNav(List.of(lines)));
  }

  private static Optional<ResolvedPrice> resolved(
      String price, LocalDate priceDate, ValidationStatus status) {
    return Optional.of(
        ResolvedPrice.builder()
            .usedPrice(new BigDecimal(price))
            .priceDate(priceDate)
            .validationStatus(status)
            .build());
  }
}
