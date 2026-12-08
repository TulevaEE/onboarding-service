package ee.tuleva.onboarding.comparisons.fundvalue.validation;

import static ee.tuleva.onboarding.comparisons.fundvalue.PriceSource.DEUTSCHE_BOERSE;
import static ee.tuleva.onboarding.comparisons.fundvalue.PriceSource.EODHD;

import ee.tuleva.onboarding.comparisons.fundvalue.PriceSource;
import ee.tuleva.onboarding.instrument.InstrumentReference;

record InstrumentSource(
    PriceSource priceSource, String name, String displayName, String storageKey, int scale) {

  static final int DATABASE_SCALE = 5;

  boolean isDeutscheBoerse() {
    return priceSource == DEUTSCHE_BOERSE;
  }

  boolean pricesTheNavOf(InstrumentReference instrument) {
    return priceSource != EODHD || instrument.getEodhdPricingStorageKey().isPresent();
  }
}
