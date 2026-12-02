package ee.tuleva.onboarding.comparisons.fundvalue.validation;

import static ee.tuleva.onboarding.comparisons.fundvalue.PriceSource.DEUTSCHE_BOERSE;

import ee.tuleva.onboarding.comparisons.fundvalue.PriceSource;

record InstrumentSource(
    PriceSource priceSource, String name, String displayName, String storageKey, int scale) {

  boolean isDeutscheBoerse() {
    return priceSource == DEUTSCHE_BOERSE;
  }
}
