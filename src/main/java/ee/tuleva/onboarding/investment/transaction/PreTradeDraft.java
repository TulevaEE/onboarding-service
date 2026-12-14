package ee.tuleva.onboarding.investment.transaction;

import ee.tuleva.onboarding.tulevafund.TulevaFund;
import java.time.LocalDate;
import org.jspecify.annotations.NullMarked;

@NullMarked
record PreTradeDraft(
    TransactionCommand command,
    FundTransactionInput modelInput,
    FundTransactionInput input,
    CalculationInputs inputReports,
    FundCalculationResult result,
    CalculatedOrders calculated,
    TransactionBatch batch) {

  TulevaFund fund() {
    return command.getFund();
  }

  LocalDate asOfDate() {
    return command.getAsOfDate();
  }
}
