package ee.tuleva.onboarding.investment.fees.instrument;

import static java.math.BigDecimal.ZERO;
import static java.util.stream.Collectors.toMap;
import static java.util.stream.Collectors.toSet;

import ee.tuleva.onboarding.investment.position.FundPosition;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Stream;

record SebPositions(
    LocalDate positionDate,
    Map<String, BigDecimal> units,
    Set<String> isinsReportedWithoutAQuantity) {

  static SebPositions of(LocalDate positionDate, List<FundPosition> securities) {
    return new SebPositions(
        positionDate, unitsOf(securities), isinsReportedWithoutAQuantity(securities));
  }

  boolean reports(String isin) {
    return units.containsKey(isin);
  }

  boolean quantityUnknown(String isin) {
    return isinsReportedWithoutAQuantity.contains(isin);
  }

  Optional<BigDecimal> unitsOf(String isin) {
    return quantityUnknown(isin) ? Optional.empty() : Optional.of(units.getOrDefault(isin, ZERO));
  }

  private static Map<String, BigDecimal> unitsOf(List<FundPosition> securities) {
    return securities.stream()
        .flatMap(SebPositions::unitsOf)
        .collect(toMap(Map.Entry::getKey, Map.Entry::getValue, BigDecimal::add));
  }

  private static Stream<Map.Entry<String, BigDecimal>> unitsOf(FundPosition position) {
    var isin = position.getAccountId();
    var quantity = position.getQuantity();
    return isin == null || quantity == null ? Stream.empty() : Stream.of(Map.entry(isin, quantity));
  }

  private static Set<String> isinsReportedWithoutAQuantity(List<FundPosition> securities) {
    return securities.stream()
        .filter(position -> position.getQuantity() == null)
        .map(FundPosition::getAccountId)
        .filter(Objects::nonNull)
        .collect(toSet());
  }
}
