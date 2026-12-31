package ee.tuleva.onboarding.investment.check.tracking;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.Map;
import org.jspecify.annotations.Nullable;

record NetAssets(
    SecuritiesHeld openingSecurities, @Nullable BigDecimal opening, @Nullable BigDecimal closing) {

  private static final int FRACTION_SCALE = 6;

  BigDecimal openingSecuritiesValue() {
    return openingSecurities.value();
  }

  @Nullable BigDecimal openingSecuritiesFraction() {
    var openingNetAssets = opening;
    if (openingNetAssets == null || openingNetAssets.signum() <= 0) {
      return null;
    }
    return openingSecuritiesValue().divide(openingNetAssets, FRACTION_SCALE, RoundingMode.HALF_UP);
  }

  @Nullable Map<String, BigDecimal> openingWeights() {
    return openingSecurities.weights();
  }
}
