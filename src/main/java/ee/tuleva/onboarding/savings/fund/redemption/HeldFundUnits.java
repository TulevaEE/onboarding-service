package ee.tuleva.onboarding.savings.fund.redemption;

import static java.math.BigDecimal.ZERO;
import static java.math.RoundingMode.HALF_UP;

import java.math.BigDecimal;
import lombok.extern.slf4j.Slf4j;

@Slf4j
record HeldFundUnits(BigDecimal available) {

  private static final int FUND_UNITS_SCALE = 5;
  private static final BigDecimal MAX_WITHDRAWAL_TOLERANCE = new BigDecimal("0.01");

  BigDecimal toRedeem(BigDecimal amount, BigDecimal nav) {
    BigDecimal fundUnits = convert(amount, nav);
    validate(fundUnits);
    return fundUnits;
  }

  private BigDecimal convert(BigDecimal amount, BigDecimal nav) {
    BigDecimal fundUnits = amount.divide(nav, FUND_UNITS_SCALE, HALF_UP);
    BigDecimal maxWithdrawalValue = available.multiply(nav);
    BigDecimal difference = amount.subtract(maxWithdrawalValue).abs();

    if (available.signum() > 0 && difference.compareTo(MAX_WITHDRAWAL_TOLERANCE) <= 0) {
      log.info(
          "Max withdrawal detected: requestedAmount={}, maxValue={}, roundingToAllUnits={}",
          amount,
          maxWithdrawalValue,
          available);
      return available;
    }

    return fundUnits;
  }

  private void validate(BigDecimal fundUnits) {
    if (fundUnits.compareTo(available) > 0) {
      throw new InsufficientFundUnitsException(fundUnits, available);
    }

    if (fundUnits.compareTo(ZERO) <= 0) {
      throw new IllegalArgumentException("Fund units must be positive: " + fundUnits);
    }
  }
}
