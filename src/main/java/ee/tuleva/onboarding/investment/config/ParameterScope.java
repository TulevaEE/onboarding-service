package ee.tuleva.onboarding.investment.config;

import org.jspecify.annotations.Nullable;

record ParameterScope(String parameterName, @Nullable String fundCode, @Nullable String isin) {

  static final String UNIT_RECONCILIATION_THRESHOLD = "UNIT_RECONCILIATION_THRESHOLD";

  static ParameterScope unitReconciliationThresholdOf(String fundCode) {
    return new ParameterScope(UNIT_RECONCILIATION_THRESHOLD, fundCode, null);
  }

  String describe() {
    return "parameter=" + parameterName + ", fund=" + fundCode + ", isin=" + isin;
  }
}
