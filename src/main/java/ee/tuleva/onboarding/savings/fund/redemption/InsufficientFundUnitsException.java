package ee.tuleva.onboarding.savings.fund.redemption;

import ee.tuleva.onboarding.ledger.UnitBalanceViolationException;
import java.math.BigDecimal;

class InsufficientFundUnitsException extends RuntimeException {

  InsufficientFundUnitsException(BigDecimal requested, BigDecimal available) {
    super("Insufficient fund units: requested=" + requested + ", available=" + available);
  }

  InsufficientFundUnitsException(BigDecimal requested, UnitBalanceViolationException cause) {
    super("Insufficient fund units, a concurrent request took them: requested=" + requested, cause);
  }
}
