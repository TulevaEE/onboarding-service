package ee.tuleva.onboarding.investment.check.limit;

import static ee.tuleva.onboarding.investment.check.limit.LimitSeverity.ownershipSeverity;
import static java.math.RoundingMode.HALF_UP;

import ee.tuleva.onboarding.investment.check.limit.LimitSeverity.Reading;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.jspecify.annotations.Nullable;

public record OwnershipBasis(
    BigDecimal softLimitPercent,
    BigDecimal hardLimitPercent,
    @Nullable LocalDate sizesCheckedOn,
    Map<String, BigDecimal> fundSizesInEur,
    Set<String> leftOutByDesign) {

  private static final BigDecimal HUNDRED = new BigDecimal("100");

  public OwnershipBasis {
    fundSizesInEur = Map.copyOf(fundSizesInEur);
    leftOutByDesign = Set.copyOf(leftOutByDesign);
  }

  public Optional<ProjectedOwnership> project(String isin, BigDecimal holdingValue) {
    BigDecimal size = fundSizesInEur.get(isin);
    if (size == null || size.signum() <= 0) {
      return Optional.empty();
    }
    BigDecimal percent = holdingValue.multiply(HUNDRED).divide(size, 4, HALF_UP);
    return Optional.of(
        new ProjectedOwnership(
            percent,
            softLimitPercent,
            hardLimitPercent,
            ownershipSeverity(new Reading(percent, softLimitPercent, hardLimitPercent))));
  }

  public record ProjectedOwnership(
      BigDecimal percent,
      BigDecimal softLimitPercent,
      BigDecimal hardLimitPercent,
      BreachSeverity severity) {}
}
