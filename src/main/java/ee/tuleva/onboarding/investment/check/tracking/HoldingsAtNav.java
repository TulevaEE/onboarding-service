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
      @Nullable BigDecimal price,
      @Nullable LocalDate priceDate,
      @Nullable BigDecimal marketValue) {}

  Optional<PriceSnapshot> priceOf(String isin) {
    return lines.stream()
        .filter(line -> isin.equals(line.isin()))
        .filter(line -> line.price() != null && line.priceDate() != null)
        .findFirst()
        .map(line -> new PriceSnapshot(line.price(), line.priceDate()));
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
