package ee.tuleva.onboarding.investment.transaction;

import static ee.tuleva.onboarding.investment.transaction.InPositionReport.MAYBE_SHOWN_SO_A_PURCHASE_IS_RESERVED_AND_A_SALE_NOT_COUNTED;
import static ee.tuleva.onboarding.investment.transaction.InPositionReport.NOT_YET_SHOWN_SO_THE_ORDER_CARRIES_ITS_CASH;
import static ee.tuleva.onboarding.investment.transaction.InPositionReport.SHOWN_SO_THE_REPORT_CARRIES_ITS_CASH;
import static ee.tuleva.onboarding.investment.transaction.TransactionType.SELL;

import java.time.LocalDate;
import java.util.Map;
import org.jspecify.annotations.NullMarked;

@NullMarked
record FundFillBookings(
    Map<Long, InPositionReport> cashByExecution, Map<Long, InPositionReport> unitsByExecution) {

  FundFillBookings {
    cashByExecution = Map.copyOf(cashByExecution);
    unitsByExecution = Map.copyOf(unitsByExecution);
  }

  static FundFillBookings none() {
    return new FundFillBookings(Map.of(), Map.of());
  }

  InPositionReport cashOf(TransactionExecution execution, InPositionReport otherwise) {
    return lookUp(cashByExecution, execution, otherwise);
  }

  InPositionReport unitsOf(TransactionExecution execution, InPositionReport otherwise) {
    return lookUp(unitsByExecution, execution, otherwise);
  }

  boolean mayMissTheUnitsOf(TransactionExecution execution, LocalDate positionDate) {
    LocalDate reportedDate = execution.getReportedDate();
    return reportedDate == null
        || reportedDate.isAfter(positionDate)
        || unitsOf(execution, MAYBE_SHOWN_SO_A_PURCHASE_IS_RESERVED_AND_A_SALE_NOT_COUNTED)
            == NOT_YET_SHOWN_SO_THE_ORDER_CARRIES_ITS_CASH;
  }

  boolean mayStillHoldTheUnitsSoldBy(TransactionOrder order, TransactionExecution execution) {
    return order.getTransactionType() == SELL
        && unitsOf(execution, SHOWN_SO_THE_REPORT_CARRIES_ITS_CASH)
            == MAYBE_SHOWN_SO_A_PURCHASE_IS_RESERVED_AND_A_SALE_NOT_COUNTED;
  }

  private InPositionReport lookUp(
      Map<Long, InPositionReport> bookings,
      TransactionExecution execution,
      InPositionReport otherwise) {
    Long id = execution.getId();
    return id == null ? otherwise : bookings.getOrDefault(id, otherwise);
  }
}
