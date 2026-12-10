package ee.tuleva.onboarding.investment.config;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.time.LocalDate;
import org.jspecify.annotations.Nullable;

public record InstrumentTradingExceptionRequest(
    @NotNull @Size(min = 12, max = 12) String isin,
    @NotNull LocalDate effectiveDate,
    @Nullable @Pattern(regexp = "SEB|FT") String orderVenue,
    @Nullable Boolean fastSell,
    @NotNull @Valid ParameterChangeEvidence evidence) {

  static final String INSTRUMENT_TRADING_EXCEPTION = "INSTRUMENT_TRADING_EXCEPTION";

  ParameterScope scope() {
    return new ParameterScope(INSTRUMENT_TRADING_EXCEPTION, null, isin);
  }
}
