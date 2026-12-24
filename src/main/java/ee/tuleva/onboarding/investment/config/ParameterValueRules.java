package ee.tuleva.onboarding.investment.config;

import static ee.tuleva.onboarding.investment.config.InvestmentParameter.CASH_BUFFER_DRIFT_CONSECUTIVE_RUNS;
import static ee.tuleva.onboarding.investment.config.InvestmentParameter.CASH_BUFFER_SETTLEMENT_HORIZON_DAYS;
import static ee.tuleva.onboarding.investment.config.InvestmentParameter.ESCALATION_LOOKBACK_DAYS;
import static ee.tuleva.onboarding.investment.config.InvestmentParameter.ESCALATION_THRESHOLD_DAYS;
import static ee.tuleva.onboarding.investment.config.InvestmentParameter.FUND_VALUE_INTEGRITY_MAX_SOURCE_LAG_WORKING_DAYS;
import static ee.tuleva.onboarding.investment.config.InvestmentParameter.MODEL_REBALANCE_WARNING_CALENDAR_DAYS;
import static ee.tuleva.onboarding.investment.config.InvestmentParameter.REBATE_ADJUSTMENT_DEADLINE_WORKING_DAYS;
import static java.math.BigDecimal.ONE;
import static java.math.BigDecimal.ZERO;
import static org.springframework.http.HttpStatus.BAD_REQUEST;

import java.math.BigDecimal;
import java.util.EnumSet;
import java.util.Set;
import org.jspecify.annotations.Nullable;
import org.springframework.web.server.ResponseStatusException;

final class ParameterValueRules {

  private static final Set<InvestmentParameter> COUNTED_IN_WHOLE_DAYS_OR_RUNS =
      EnumSet.of(
          ESCALATION_LOOKBACK_DAYS,
          ESCALATION_THRESHOLD_DAYS,
          CASH_BUFFER_SETTLEMENT_HORIZON_DAYS,
          CASH_BUFFER_DRIFT_CONSECUTIVE_RUNS,
          REBATE_ADJUSTMENT_DEADLINE_WORKING_DAYS,
          MODEL_REBALANCE_WARNING_CALENDAR_DAYS,
          FUND_VALUE_INTEGRITY_MAX_SOURCE_LAG_WORKING_DAYS);

  private static final Digits PARAMETER_DIGITS = new Digits(9, 10);
  private static final Digits UNIT_DIGITS = new Digits(12, 8);

  private ParameterValueRules() {}

  static void requireSane(InvestmentParameter parameter, BigDecimal value) {
    PARAMETER_DIGITS.requireFits(value);
    if (COUNTED_IN_WHOLE_DAYS_OR_RUNS.contains(parameter)) {
      requireWholeAndPositive(parameter, value);
      return;
    }
    requireNotNegative(value);
  }

  static void requireSane(BigDecimal warningUnits, @Nullable BigDecimal failUnits) {
    UNIT_DIGITS.requireFits(warningUnits);
    requireNotNegative(warningUnits);
    if (failUnits == null) {
      return;
    }
    UNIT_DIGITS.requireFits(failUnits);
    if (failUnits.compareTo(warningUnits) < 0) {
      throw refused(
          "Fail threshold below the warning threshold: warningUnits="
              + warningUnits.toPlainString()
              + ", failUnits="
              + failUnits.toPlainString());
    }
  }

  private static void requireWholeAndPositive(InvestmentParameter parameter, BigDecimal value) {
    if (value.stripTrailingZeros().scale() > 0 || value.compareTo(ONE) < 0) {
      throw refused(
          "Parameter counted in whole days or runs: parameter="
              + parameter
              + ", value="
              + value.toPlainString());
    }
  }

  private static void requireNotNegative(BigDecimal value) {
    if (value.signum() < 0) {
      throw refused("Negative parameter value: value=" + value.toPlainString());
    }
  }

  private static ResponseStatusException refused(String description) {
    return new ResponseStatusException(BAD_REQUEST, description);
  }

  private record Digits(int integerDigits, int fractionDigits) {

    void requireFits(BigDecimal value) {
      var stripped = value.stripTrailingZeros();
      var integerPart = value.abs().setScale(0, java.math.RoundingMode.DOWN);
      if (stripped.scale() > fractionDigits
          || (integerPart.compareTo(ZERO) > 0 && integerPart.precision() > integerDigits)) {
        throw refused(
            "Parameter value beyond the stored precision: value="
                + value.toPlainString()
                + ", integerDigits="
                + integerDigits
                + ", fractionDigits="
                + fractionDigits);
      }
    }
  }
}
