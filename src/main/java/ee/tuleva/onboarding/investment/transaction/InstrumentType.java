package ee.tuleva.onboarding.investment.transaction;

import static ee.tuleva.onboarding.investment.transaction.InstrumentTradingSettings.FastSell.FAST_SELL;
import static ee.tuleva.onboarding.investment.transaction.InstrumentTradingSettings.FastSell.NO_FAST_SELL;
import static ee.tuleva.onboarding.investment.transaction.OrderVenue.FT;
import static ee.tuleva.onboarding.investment.transaction.OrderVenue.SEB;

import ee.tuleva.onboarding.investment.transaction.InstrumentTradingSettings.FastSell;

public enum InstrumentType {
  ETF,
  FUND;

  TradingDefaults tradingDefaults() {
    return switch (this) {
      case ETF -> new TradingDefaults(FT, FAST_SELL);
      case FUND -> new TradingDefaults(SEB, NO_FAST_SELL);
    };
  }

  record TradingDefaults(OrderVenue orderVenue, FastSell fastSell) {}
}
