package ee.tuleva.onboarding.investment.check.tracking;

import java.math.BigDecimal;
import org.jspecify.annotations.Nullable;

record CustodianNetAssets(@Nullable BigDecimal total, SecuritiesHeld securities) {

  @Nullable BigDecimal withSecuritiesValuedAt(SecuritiesHeld valuedSecurities) {
    return total == null ? null : total.subtract(securities.value()).add(valuedSecurities.value());
  }
}
