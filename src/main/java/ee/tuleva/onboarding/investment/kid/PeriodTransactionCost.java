package ee.tuleva.onboarding.investment.kid;

import static java.math.MathContext.DECIMAL64;
import static java.math.RoundingMode.HALF_UP;
import static java.time.temporal.ChronoUnit.DAYS;

import com.fasterxml.jackson.annotation.JsonProperty;
import java.math.BigDecimal;
import java.time.LocalDate;

record PeriodTransactionCost(
    LocalDate from,
    LocalDate to,
    BigDecimal implicitCosts,
    BigDecimal directFees,
    BigDecimal tradedValue,
    BigDecimal averageNetAssets) {

  private static final int STORED_AMOUNT_SCALE = 8;
  private static final BigDecimal DAYS_IN_A_YEAR = BigDecimal.valueOf(365);

  PeriodTransactionCost {
    if (from.isAfter(to)) {
      throw new IllegalArgumentException(
          "A period ends on or after its start: from=%s, to=%s".formatted(from, to));
    }
    if (averageNetAssets.signum() <= 0) {
      throw new IllegalArgumentException(
          "Average net assets must be positive: from=%s, to=%s, averageNetAssets=%s"
              .formatted(from, to, averageNetAssets));
    }
    implicitCosts = implicitCosts.setScale(STORED_AMOUNT_SCALE, HALF_UP);
    directFees = directFees.setScale(STORED_AMOUNT_SCALE, HALF_UP);
    tradedValue = tradedValue.setScale(STORED_AMOUNT_SCALE, HALF_UP);
    averageNetAssets = averageNetAssets.setScale(STORED_AMOUNT_SCALE, HALF_UP);
  }

  @JsonProperty
  BigDecimal totalCosts() {
    return annexVIP8aAtLeastTheDirectCosts(implicitCosts.add(directFees));
  }

  @JsonProperty
  long days() {
    return DAYS.between(from, to) + 1;
  }

  @JsonProperty
  BigDecimal costRate() {
    return totalCosts().divide(averageNetAssets, DECIMAL64);
  }

  @JsonProperty
  BigDecimal annualisedCostRate() {
    return costRate().multiply(annualisingFactor(), DECIMAL64);
  }

  @JsonProperty
  BigDecimal annualisedTurnover() {
    return tradedValue.divide(averageNetAssets, DECIMAL64).multiply(annualisingFactor(), DECIMAL64);
  }

  private BigDecimal annexVIP8aAtLeastTheDirectCosts(BigDecimal costs) {
    return costs.max(directFees);
  }

  private BigDecimal annualisingFactor() {
    return DAYS_IN_A_YEAR.divide(BigDecimal.valueOf(days()), DECIMAL64);
  }
}
