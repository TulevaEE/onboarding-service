package ee.tuleva.onboarding.investment.transaction;

import static ee.tuleva.onboarding.investment.transaction.InPositionReport.SHOWN_SO_THE_REPORT_CARRIES_ITS_CASH;

import ee.tuleva.onboarding.ledger.TradeSettlementBooking;
import java.math.BigDecimal;
import java.time.LocalDate;
import org.jspecify.annotations.NullMarked;

@NullMarked
sealed interface SettledInTheBalance {

  TradeSettlementBooking booking();

  static SettledInTheBalance of(
      TradeSettlementBooking booking,
      TransactionOrder order,
      TransactionExecution execution,
      LocalDate reportDate,
      FundFillBookings fundFills) {
    InPositionReport cash =
        fundFills.cashOf(execution, InPositionReport.ofFill(order, execution, reportDate));
    if (cash != SHOWN_SO_THE_REPORT_CARRIES_ITS_CASH
        && fundFills.mayStillHoldTheUnitsSoldBy(order, execution)) {
      return new SoldUnitsMayStillBeHeld(booking, execution.getId());
    }
    return cash.cashToCount(order, BigDecimal.ONE).signum() != 0
        ? new CarriedByAPendingFill(booking, execution.getId(), cash)
        : new AgainstTheReportRows(booking, execution.getId(), cash);
  }

  record AgainstTheReportRows(
      TradeSettlementBooking booking, Long executionId, InPositionReport cash)
      implements SettledInTheBalance {}

  record CarriedByAPendingFill(
      TradeSettlementBooking booking, Long executionId, InPositionReport cash)
      implements SettledInTheBalance {}

  record Unmatched(TradeSettlementBooking booking) implements SettledInTheBalance {}

  record NotClassified(TradeSettlementBooking booking) implements SettledInTheBalance {}

  record SoldUnitsMayStillBeHeld(TradeSettlementBooking booking, Long executionId)
      implements SettledInTheBalance {}
}
