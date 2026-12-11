package ee.tuleva.onboarding.investment.transaction;

import static ee.tuleva.onboarding.investment.transaction.InstrumentTradingSettings.FastSell.FAST_SELL;

import ee.tuleva.onboarding.investment.config.InstrumentTradingException;
import ee.tuleva.onboarding.investment.transaction.InstrumentTradingSettings.Setting;
import org.jspecify.annotations.Nullable;

public record InstrumentTradingSettingResponse(
    String isin,
    String name,
    InstrumentType instrumentType,
    OrderVenue defaultOrderVenue,
    boolean defaultFastSell,
    OrderVenue orderVenue,
    boolean fastSell,
    @Nullable InstrumentTradingException exception) {

  static InstrumentTradingSettingResponse of(Setting setting) {
    return new InstrumentTradingSettingResponse(
        setting.isin(),
        setting.name(),
        setting.type(),
        setting.type().tradingDefaults().orderVenue(),
        setting.type().tradingDefaults().fastSell() == FAST_SELL,
        setting.orderVenue(),
        setting.sellsFast(),
        setting.exception());
  }
}
