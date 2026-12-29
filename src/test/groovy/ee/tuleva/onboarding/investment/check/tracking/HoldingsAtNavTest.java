package ee.tuleva.onboarding.investment.check.tracking;

import static org.assertj.core.api.Assertions.assertThat;

import ee.tuleva.onboarding.investment.check.tracking.HoldingsAtNav.Line;
import ee.tuleva.onboarding.investment.check.tracking.SecuritiesHeld.Holding;
import ee.tuleva.onboarding.investment.check.tracking.TrackingDifferenceCalculator.PriceSnapshot;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import org.junit.jupiter.api.Test;

class HoldingsAtNavTest {

  private static final LocalDate PRICE_DATE = LocalDate.of(2026, 12, 22);

  @Test
  void pricesAHoldingAtTheNavLinesPriceAndPriceDate() {
    var holdings =
        new HoldingsAtNav(
            List.of(
                new Line("ISIN_A", new BigDecimal("10.5"), PRICE_DATE, new BigDecimal("105")),
                new Line("ISIN_B", new BigDecimal("20.5"), PRICE_DATE, new BigDecimal("205"))));

    assertThat(holdings.priceOf("ISIN_B"))
        .contains(new PriceSnapshot(new BigDecimal("20.5"), PRICE_DATE));
  }

  @Test
  void pricesNothingTheNavHasNoLineFor() {
    var holdings =
        new HoldingsAtNav(
            List.of(new Line("ISIN_A", new BigDecimal("10.5"), PRICE_DATE, BigDecimal.TEN)));

    assertThat(holdings.priceOf("ISIN_B")).isEmpty();
  }

  @Test
  void pricesNothingFromALineWithoutAPriceOrAPriceDate() {
    var holdings =
        new HoldingsAtNav(
            List.of(
                new Line("ISIN_A", null, PRICE_DATE, BigDecimal.TEN),
                new Line("ISIN_B", new BigDecimal("20.5"), null, BigDecimal.TEN)));

    assertThat(holdings.priceOf("ISIN_A")).isEmpty();
    assertThat(holdings.priceOf("ISIN_B")).isEmpty();
  }

  @Test
  void holdsTheSecuritiesOfEveryNavLineIncludingOnesWithoutAnIsin() {
    var holdings =
        new HoldingsAtNav(
            List.of(
                new Line("ISIN_A", BigDecimal.ONE, PRICE_DATE, new BigDecimal("100.25")),
                new Line(null, null, null, new BigDecimal("50.50")),
                new Line("ISIN_B", BigDecimal.ONE, PRICE_DATE, null)));

    assertThat(holdings.securities())
        .isEqualTo(
            new SecuritiesHeld(
                List.of(
                    new Holding("ISIN_A", new BigDecimal("100.25")),
                    new Holding(null, new BigDecimal("50.50")),
                    new Holding("ISIN_B", null))));
  }

  @Test
  void holdsNoSecuritiesWithoutAnyNavLine() {
    assertThat(new HoldingsAtNav(List.of()).securities()).isNull();
  }
}
