package ee.tuleva.onboarding.investment.fees.rate;

import java.math.BigDecimal;

record ProviderMinimum(BigDecimal amount, String currency) {

  private static final String USD = "USD";

  boolean inUsd() {
    return USD.equals(currency);
  }
}
