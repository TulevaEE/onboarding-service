package ee.tuleva.onboarding.investment.transaction;

import ee.tuleva.onboarding.tulevafund.TulevaFund;

public record FundGateFailure(TulevaFund fund, String reason) {}
