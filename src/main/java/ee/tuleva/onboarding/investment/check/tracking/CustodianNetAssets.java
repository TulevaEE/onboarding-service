package ee.tuleva.onboarding.investment.check.tracking;

import java.math.BigDecimal;
import org.jspecify.annotations.Nullable;

record CustodianNetAssets(@Nullable BigDecimal total, BigDecimal securities) {

  @Nullable BigDecimal withSecuritiesValuedAt(BigDecimal securitiesValue) {
    return total == null ? null : total.subtract(securities).add(securitiesValue);
  }
}
