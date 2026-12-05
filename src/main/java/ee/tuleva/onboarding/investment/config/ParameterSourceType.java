package ee.tuleva.onboarding.investment.config;

import java.util.EnumSet;
import java.util.Set;

public enum ParameterSourceType {
  SISEKORD,
  FUND_TERMS,
  PROSPECTUS,
  PORTFOLIO_MANAGER_DECISION,
  OPERATIONAL_RULES,
  UNKNOWN;

  private static final Set<ParameterSourceType> CHANGED_ONLY_BY_TWO =
      EnumSet.of(SISEKORD, FUND_TERMS, PROSPECTUS, UNKNOWN);

  int approvalsRequired() {
    return CHANGED_ONLY_BY_TWO.contains(this) ? 2 : 1;
  }
}
