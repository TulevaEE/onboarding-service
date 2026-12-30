package ee.tuleva.onboarding.investment.check.tracking;

sealed interface OpeningHoldingValuation permits PricePair, UnmatchedExit {}
