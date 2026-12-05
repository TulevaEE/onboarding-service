package ee.tuleva.onboarding.investment.config;

import ee.tuleva.onboarding.tulevafund.TulevaFund;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import java.time.LocalDate;
import org.jspecify.annotations.Nullable;

public record ParameterVersionRequest(
    @NotNull InvestmentParameter parameter,
    @Nullable TulevaFund fund,
    @Nullable @Size(min = 12, max = 12) String isin,
    @NotNull LocalDate effectiveDate,
    @NotNull BigDecimal value,
    @NotNull @Valid ParameterChangeEvidence evidence) {

  ParameterScope scope() {
    return new ParameterScope(parameter.name(), fund == null ? null : fund.name(), isin);
  }
}
