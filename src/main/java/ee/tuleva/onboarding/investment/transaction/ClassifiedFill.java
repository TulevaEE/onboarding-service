package ee.tuleva.onboarding.investment.transaction;

import static java.math.BigDecimal.ZERO;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Set;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

@NullMarked
record ClassifiedFill(
    TransactionExecution execution, InPositionReport units, InPositionReport cash) {

  BigDecimal unreportedConsideration() {
    return notYetShown() ? absOrZero(execution.getTotalConsideration()) : ZERO;
  }

  BigDecimal unreportedQuantity() {
    return notYetShown() ? absOrZero(execution.getExecutedQuantity()) : ZERO;
  }

  BigDecimal cashTheOrderCarries(TransactionOrder order) {
    return aSaleWhoseUnitsTheReportMayStillHold(order)
        ? ZERO
        : cash.cashToCount(order, absOrZero(execution.getTotalConsideration()));
  }

  private boolean aSaleWhoseUnitsTheReportMayStillHold(TransactionOrder order) {
    return order.getTransactionType() == TransactionType.SELL
        && units == InPositionReport.MAYBE_SHOWN_SO_A_PURCHASE_IS_RESERVED_AND_A_SALE_NOT_COUNTED;
  }

  private boolean notYetShown() {
    return units == InPositionReport.NOT_YET_SHOWN_SO_THE_ORDER_CARRIES_ITS_CASH;
  }

  boolean leavesItsCashUncertain(TransactionOrder order, LocalDate positionDate) {
    return InPositionReport.isAFundFillTheReportMayBookOnlyTheNextDay(
            order, execution, positionDate)
        && carriesAKnownAmount()
        && (cash == InPositionReport.MAYBE_SHOWN_SO_A_PURCHASE_IS_RESERVED_AND_A_SALE_NOT_COUNTED
            || (cash == InPositionReport.NOT_YET_SHOWN_SO_THE_ORDER_CARRIES_ITS_CASH
                && aSaleWhoseUnitsTheReportMayStillHold(order)));
  }

  private boolean carriesAKnownAmount() {
    BigDecimal total = execution.getTotalConsideration();
    return total != null && total.signum() != 0;
  }

  boolean bookedIn(Set<Long> executionIdsInTheBalance) {
    Long id = execution.getId();
    return id != null && executionIdsInTheBalance.contains(id);
  }

  private static BigDecimal absOrZero(@Nullable BigDecimal value) {
    return value == null ? ZERO : value.abs();
  }
}
