package ee.tuleva.onboarding.investment.transaction;

import static ee.tuleva.onboarding.investment.transaction.CalculationWarningType.UNCERTAIN_FUND_FILL;
import static ee.tuleva.onboarding.investment.transaction.TransactionType.BUY;
import static java.math.RoundingMode.HALF_UP;

import java.math.BigDecimal;
import java.util.Objects;
import java.util.Set;
import org.jspecify.annotations.NullMarked;

@NullMarked
record CashLeftUncertain(TransactionOrder order, TransactionExecution execution) {

  CalculationWarning warning() {
    return new CalculationWarning(
        UNCERTAIN_FUND_FILL,
        (whatWasDone()
                + ", so the cash after the trades may be understated by up to the amount:"
                + " fund=%s, isin=%s, reference=%s, reportedDate=%s, amount=%s")
            .formatted(
                order.getFund(),
                order.getInstrumentIsin(),
                execution.getBrokerTransactionId(),
                execution.getReportedDate(),
                amount().toPlainString()));
  }

  boolean settledByTheBank(Set<Long> fillsTheBankSettled) {
    Long id = execution.getId();
    return id != null && fillsTheBankSettled.contains(id);
  }

  private String whatWasDone() {
    return order.getTransactionType() == BUY
        ? "⚠️ The position report may already carry this fund purchase, its cash is reserved"
            + " anyway"
        : "⚠️ The position report may already show this fund sale, its proceeds are left out";
  }

  private BigDecimal amount() {
    return Objects.requireNonNull(execution.getTotalConsideration()).abs().setScale(2, HALF_UP);
  }
}
