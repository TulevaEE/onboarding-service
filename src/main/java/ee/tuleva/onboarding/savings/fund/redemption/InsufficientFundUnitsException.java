package ee.tuleva.onboarding.savings.fund.redemption;

import java.math.BigDecimal;

class InsufficientFundUnitsException extends RuntimeException {

  InsufficientFundUnitsException(BigDecimal requested, BigDecimal available) {
    super("Insufficient fund units: requested=" + requested + ", available=" + available);
  }
}
