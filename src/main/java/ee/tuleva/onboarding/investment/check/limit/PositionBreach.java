package ee.tuleva.onboarding.investment.check.limit;

import ee.tuleva.onboarding.tulevafund.TulevaFund;
import java.math.BigDecimal;

public record PositionBreach(
    TulevaFund fund,
    String isin,
    String label,
    BigDecimal actualPercent,
    BigDecimal softLimitPercent,
    BigDecimal hardLimitPercent,
    BreachSeverity severity,
    LimitBasis limitBasis) {

  public enum LimitBasis {
    LIMIT_ROW,
    LEGAL_CAP_WITHOUT_A_LIMIT_ROW
  }

  boolean isHeldWithoutALimitRow() {
    return limitBasis == LimitBasis.LEGAL_CAP_WITHOUT_A_LIMIT_ROW;
  }
}
