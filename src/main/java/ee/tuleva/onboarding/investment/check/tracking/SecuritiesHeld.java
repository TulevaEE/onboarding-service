package ee.tuleva.onboarding.investment.check.tracking;

import static java.math.BigDecimal.ZERO;

import ee.tuleva.onboarding.investment.position.FundPosition;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.stream.Collectors;
import org.jspecify.annotations.Nullable;

record SecuritiesHeld(List<Holding> holdings) {

  private static final int WEIGHT_SCALE = 6;

  record Holding(@Nullable String isin, @Nullable BigDecimal marketValue) {

    boolean isValued() {
      return marketValue != null && marketValue.signum() != 0;
    }

    boolean isValuedWithoutIsin() {
      return isin == null && isValued();
    }
  }

  static SecuritiesHeld reportedBy(List<FundPosition> positions) {
    return new SecuritiesHeld(
        positions.stream()
            .map(position -> new Holding(position.getAccountId(), position.getMarketValue()))
            .toList());
  }

  BigDecimal value() {
    return holdings.stream()
        .map(Holding::marketValue)
        .filter(Objects::nonNull)
        .reduce(ZERO, BigDecimal::add);
  }

  @Nullable Map<String, BigDecimal> weights() {
    var value = value();
    if (value.signum() <= 0 || holdings.stream().anyMatch(Holding::isValuedWithoutIsin)) {
      return null;
    }
    return holdings.stream()
        .filter(Holding::isValued)
        .collect(
            Collectors.toMap(
                holding -> Objects.requireNonNull(holding.isin()),
                holding ->
                    Objects.requireNonNull(holding.marketValue())
                        .divide(value, WEIGHT_SCALE, RoundingMode.HALF_UP),
                BigDecimal::add,
                LinkedHashMap::new));
  }
}
