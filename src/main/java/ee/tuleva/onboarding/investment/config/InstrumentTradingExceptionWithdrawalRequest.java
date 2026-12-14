package ee.tuleva.onboarding.investment.config;

import static ee.tuleva.onboarding.investment.config.InstrumentTradingExceptionRequest.INSTRUMENT_TRADING_EXCEPTION;
import static ee.tuleva.onboarding.investment.config.TradingSetting.FAST_SELL;
import static ee.tuleva.onboarding.investment.config.TradingSetting.ORDER_VENUE;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.time.LocalDate;
import java.util.Set;

public record InstrumentTradingExceptionWithdrawalRequest(
    @NotNull @Size(min = 12, max = 12) String isin,
    @NotNull LocalDate effectiveDate,
    @NotEmpty Set<@NotNull TradingSetting> settings,
    @NotNull @Valid ParameterChangeEvidence evidence) {

  ParameterScope scope() {
    return new ParameterScope(INSTRUMENT_TRADING_EXCEPTION, null, isin);
  }

  boolean withdrawsOnlySettingsOf(InstrumentTradingException inForce) {
    return (!settings.contains(ORDER_VENUE) || inForce.orderVenue() != null)
        && (!settings.contains(FAST_SELL) || inForce.fastSell() != null);
  }

  InstrumentTradingException leaving(InstrumentTradingException inForce, long changeId) {
    return new InstrumentTradingException(
        isin,
        effectiveDate,
        settings.contains(ORDER_VENUE) ? null : inForce.orderVenue(),
        settings.contains(FAST_SELL) ? null : inForce.fastSell(),
        changeId);
  }
}
