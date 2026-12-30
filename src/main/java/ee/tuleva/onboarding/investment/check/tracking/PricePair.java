package ee.tuleva.onboarding.investment.check.tracking;

import ee.tuleva.onboarding.investment.check.tracking.TrackingDifferenceCalculator.PriceSnapshot;

record PricePair(PriceSnapshot today, PriceSnapshot previous) implements OpeningHoldingValuation {}
