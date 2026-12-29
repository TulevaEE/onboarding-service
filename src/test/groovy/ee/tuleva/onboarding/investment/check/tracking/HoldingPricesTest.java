package ee.tuleva.onboarding.investment.check.tracking;

import static ee.tuleva.onboarding.comparisons.fundvalue.ValidationStatus.OK;
import static ee.tuleva.onboarding.comparisons.fundvalue.ValidationStatus.PRICE_DISCREPANCY;
import static ee.tuleva.onboarding.tulevafund.TulevaFund.TUV100;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

import ee.tuleva.onboarding.comparisons.fundvalue.PositionPriceResolver;
import ee.tuleva.onboarding.comparisons.fundvalue.ResolvedPrice;
import ee.tuleva.onboarding.comparisons.fundvalue.ValidationStatus;
import ee.tuleva.onboarding.deadline.PublicHolidays;
import ee.tuleva.onboarding.investment.check.tracking.HoldingsAtNav.Line;
import ee.tuleva.onboarding.investment.check.tracking.TrackingDifferenceCalculator.PriceSnapshot;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class HoldingPricesTest {

  private static final String ISIN = "IE00B4L5Y983";
  private static final LocalDate DAY_BEFORE_CHRISTMAS_EVE = LocalDate.of(2026, 12, 23);
  private static final LocalDate THE_DAY_BEFORE = LocalDate.of(2026, 12, 22);
  private static final Instant FIVE_MINUTES_AFTER_THE_FIRST_WORKING_DAY_CUTOFF_AFTER_CHRISTMAS =
      Instant.parse("2026-12-28T13:25:00Z");

  @Mock NavReportHoldings navReportHoldings;
  @Mock PositionPriceResolver positionPriceResolver;

  private HoldingPrices holdingPrices;

  @BeforeEach
  void setUp() {
    holdingPrices =
        new HoldingPrices(navReportHoldings, positionPriceResolver, new PublicHolidays());
  }

  @Test
  void takesThePriceAndPriceDateTheNavUsedEvenWhenTheFeedHasAFresherOne() {
    given(navReportHoldings.find(TUV100, DAY_BEFORE_CHRISTMAS_EVE))
        .willReturn(
            new HoldingsAtNav(
                List.of(new Line(ISIN, new BigDecimal("14.50"), THE_DAY_BEFORE, BigDecimal.TEN))));

    var price = holdingPrices.on(TUV100, DAY_BEFORE_CHRISTMAS_EVE).apply(ISIN);

    assertThat(price).isEqualTo(new PriceSnapshot(new BigDecimal("14.50"), THE_DAY_BEFORE));
    verify(positionPriceResolver, never()).resolve(any(), any(), any());
  }

  @Test
  void fallsBackToTheFeedAtFiveMinutesPastTheCutoffOfTheCalculationDayWhenTheNavHasNoLine() {
    given(navReportHoldings.find(TUV100, DAY_BEFORE_CHRISTMAS_EVE))
        .willReturn(new HoldingsAtNav(List.of()));
    given(
            positionPriceResolver.resolve(
                ISIN,
                DAY_BEFORE_CHRISTMAS_EVE,
                FIVE_MINUTES_AFTER_THE_FIRST_WORKING_DAY_CUTOFF_AFTER_CHRISTMAS))
        .willReturn(resolved("14.20", OK));

    var price = holdingPrices.on(TUV100, DAY_BEFORE_CHRISTMAS_EVE).apply(ISIN);

    assertThat(price)
        .isEqualTo(new PriceSnapshot(new BigDecimal("14.20"), DAY_BEFORE_CHRISTMAS_EVE));
  }

  @Test
  void fallsBackToTheFeedWhenTheNavLineCarriesNoPriceDate() {
    given(navReportHoldings.find(TUV100, DAY_BEFORE_CHRISTMAS_EVE))
        .willReturn(
            new HoldingsAtNav(
                List.of(new Line(ISIN, new BigDecimal("14.50"), null, BigDecimal.TEN))));
    given(
            positionPriceResolver.resolve(
                ISIN,
                DAY_BEFORE_CHRISTMAS_EVE,
                FIVE_MINUTES_AFTER_THE_FIRST_WORKING_DAY_CUTOFF_AFTER_CHRISTMAS))
        .willReturn(resolved("14.20", OK));

    var price = holdingPrices.on(TUV100, DAY_BEFORE_CHRISTMAS_EVE).apply(ISIN);

    assertThat(price)
        .isEqualTo(new PriceSnapshot(new BigDecimal("14.20"), DAY_BEFORE_CHRISTMAS_EVE));
  }

  @Test
  void leavesTheHoldingUnpricedWhenTheFeedPriceFailedValidation() {
    given(navReportHoldings.find(TUV100, DAY_BEFORE_CHRISTMAS_EVE))
        .willReturn(new HoldingsAtNav(List.of()));
    given(positionPriceResolver.resolve(any(), any(), any()))
        .willReturn(resolved("14.20", PRICE_DISCREPANCY));

    var price = holdingPrices.on(TUV100, DAY_BEFORE_CHRISTMAS_EVE).apply(ISIN);

    assertThat(price).isEqualTo(new PriceSnapshot(null, null));
  }

  @Test
  void leavesTheHoldingUnpricedWhenNeitherTheNavNorTheFeedPricesIt() {
    given(navReportHoldings.find(TUV100, DAY_BEFORE_CHRISTMAS_EVE))
        .willReturn(new HoldingsAtNav(List.of()));
    given(positionPriceResolver.resolve(any(), any(), any())).willReturn(Optional.empty());

    var price = holdingPrices.on(TUV100, DAY_BEFORE_CHRISTMAS_EVE).apply(ISIN);

    assertThat(price).isEqualTo(new PriceSnapshot(null, null));
  }

  private static Optional<ResolvedPrice> resolved(String price, ValidationStatus status) {
    return Optional.of(
        ResolvedPrice.builder()
            .usedPrice(new BigDecimal(price))
            .priceDate(DAY_BEFORE_CHRISTMAS_EVE)
            .validationStatus(status)
            .build());
  }
}
