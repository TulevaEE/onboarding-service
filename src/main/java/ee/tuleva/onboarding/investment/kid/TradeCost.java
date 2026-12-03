package ee.tuleva.onboarding.investment.kid;

import static ee.tuleva.onboarding.investment.transaction.InstrumentType.ETF;
import static ee.tuleva.onboarding.investment.transaction.TransactionType.BUY;
import static java.math.BigDecimal.ZERO;
import static java.math.MathContext.DECIMAL64;

import com.fasterxml.jackson.annotation.JsonProperty;
import ee.tuleva.onboarding.investment.transaction.InstrumentType;
import ee.tuleva.onboarding.investment.transaction.TransactionType;
import java.math.BigDecimal;
import java.time.LocalDate;

record TradeCost(
    long executionId,
    LocalDate tradeDate,
    String isin,
    InstrumentType instrumentType,
    TransactionType side,
    BigDecimal quantity,
    BigDecimal fillPrice,
    LocalDate arrivalPriceDate,
    BigDecimal arrivalPrice,
    BigDecimal directFees) {

  @JsonProperty
  BigDecimal implicitCost() {
    return instrumentType == ETF
        ? annexVIP18CostAgainstTheCloseAtItsPredeterminedTime()
        : annexVIP5LDutiesAndChargesAgainstTheNav();
  }

  @JsonProperty
  BigDecimal tradedValue() {
    return fillPrice.multiply(quantity);
  }

  BigDecimal costCountingOnlyCosts() {
    return implicitCost().max(ZERO).add(directFees);
  }

  BigDecimal costPerTradedValue() {
    return costCountingOnlyCosts().divide(tradedValue(), DECIMAL64);
  }

  private BigDecimal annexVIP18CostAgainstTheCloseAtItsPredeterminedTime() {
    var paidAboveTheClose = fillPrice.subtract(arrivalPrice);
    return (side == BUY ? paidAboveTheClose : paidAboveTheClose.negate()).multiply(quantity);
  }

  private BigDecimal annexVIP5LDutiesAndChargesAgainstTheNav() {
    return fillPrice.subtract(arrivalPrice).abs().multiply(quantity);
  }
}
