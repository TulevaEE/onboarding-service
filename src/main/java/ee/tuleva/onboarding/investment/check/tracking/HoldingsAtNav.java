package ee.tuleva.onboarding.investment.check.tracking;

import ee.tuleva.onboarding.investment.check.tracking.TrackingDifferenceCalculator.PriceSnapshot;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import org.jspecify.annotations.Nullable;

record HoldingsAtNav(List<Line> lines) {

  record Line(
      @Nullable String isin,
      @Nullable BigDecimal quantity,
      @Nullable BigDecimal price,
      @Nullable LocalDate priceDate,
      @Nullable BigDecimal marketValue) {

    boolean isPriced() {
      return price != null && priceDate != null;
    }

    PriceSnapshot priceSnapshot() {
      return new PriceSnapshot(price, priceDate);
    }
  }

  Optional<PriceSnapshot> priceOf(String isin) {
    return pricedLineOf(isin).map(Line::priceSnapshot);
  }

  Optional<Line> exitOf(String isin, HoldingsAtNav opening) {
    if (lines.stream().anyMatch(line -> isin.equals(line.isin()))) {
      return Optional.empty();
    }
    return opening.pricedLineOf(isin);
  }

  private Optional<Line> pricedLineOf(String isin) {
    return lines.stream()
        .filter(line -> isin.equals(line.isin()))
        .filter(Line::isPriced)
        .findFirst();
  }

  @Nullable SecuritiesHeld securities() {
    if (lines.isEmpty()) {
      return null;
    }
    return new SecuritiesHeld(
        lines.stream()
            .map(line -> new SecuritiesHeld.Holding(line.isin(), line.marketValue()))
            .toList());
  }
}
