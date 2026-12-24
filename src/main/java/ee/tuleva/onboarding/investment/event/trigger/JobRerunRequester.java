package ee.tuleva.onboarding.investment.event.trigger;

import ee.tuleva.onboarding.admin.StatedOperator;
import org.jspecify.annotations.Nullable;

record JobRerunRequester(String recordedAs, @Nullable String operatorStatementId) {

  static JobRerunRequester stated(StatedOperator operator) {
    return new JobRerunRequester(operator.email(), operator.jti());
  }

  static JobRerunRequester tokenHolder(String name) {
    return new JobRerunRequester(name, null);
  }

  String loggedAs() {
    return operatorStatementId == null ? recordedAs : "operator-statement:" + operatorStatementId;
  }
}
