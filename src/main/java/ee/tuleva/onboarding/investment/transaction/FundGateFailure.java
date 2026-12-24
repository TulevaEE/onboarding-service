package ee.tuleva.onboarding.investment.transaction;

import ee.tuleva.onboarding.tulevafund.TulevaFund;
import java.util.Map;

public record FundGateFailure(
    TulevaFund fund, InputGateFailureKind kind, String reason, Map<String, Object> details) {

  public FundGateFailure {
    details = Map.copyOf(details);
  }

  static FundGateFailure of(TulevaFund fund, GateFailure failure) {
    return new FundGateFailure(fund, failure.kind(), failure.reason(), failure.details());
  }
}
