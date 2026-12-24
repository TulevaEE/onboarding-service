package ee.tuleva.onboarding.investment.config;

import ee.tuleva.onboarding.tulevafund.TulevaFund;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import java.math.BigDecimal;
import java.time.LocalDate;
import org.jspecify.annotations.Nullable;

public record UnitReconciliationThresholdVersionRequest(
    @NotNull TulevaFund fund,
    @NotNull LocalDate effectiveDate,
    @NotNull BigDecimal warningUnits,
    @Nullable BigDecimal failUnits,
    @NotNull @Valid ParameterChangeEvidence evidence) {

  ParameterScope scope() {
    return ParameterScope.unitReconciliationThresholdOf(fund.name());
  }
}
