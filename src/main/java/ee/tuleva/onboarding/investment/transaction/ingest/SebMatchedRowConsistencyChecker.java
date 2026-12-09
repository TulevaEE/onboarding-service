package ee.tuleva.onboarding.investment.transaction.ingest;

import static ee.tuleva.onboarding.investment.transaction.ingest.ReconciliationMode.LIVE;

import ee.tuleva.onboarding.investment.transaction.TransactionOrder;
import ee.tuleva.onboarding.tulevafund.TulevaFund;
import java.time.LocalDate;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

@Slf4j
@Component
@RequiredArgsConstructor
class SebMatchedRowConsistencyChecker {

  private final SebClientNameToFundResolver fundResolver;
  private final ReconciliationAuditRecorder auditRecorder;
  private final LatestPendingReport latestPendingReport;

  boolean isConsistent(
      TransactionOrder order,
      SebPendingTransactionRow row,
      LocalDate reportDate,
      ReconciliationRun run) {
    TulevaFund rowFund = fundResolver.resolve(row.clientName()).orElse(null);
    Optional<MatchedRowInconsistency> inconsistency =
        MatchedRowInconsistency.of(order, row, rowFund);
    if (inconsistency.isEmpty()) {
      return true;
    }
    MatchedRowInconsistency found = inconsistency.get();
    logRejected(order, row, rowFund, found, reportDate);
    auditRecorder.recordInconsistentMatchedRow(order, row, found, reportDate);
    if (found.isAnotherBooking()
        && run.mode() == LIVE
        && latestPendingReport.isLatest(reportDate)
        && !auditRecorder.misbookingAlerted(order)) {
      run.raise(new MisbookedOrderRowEvent(order, row, found.reason(), reportDate));
    }
    return false;
  }

  private static void logRejected(
      TransactionOrder order,
      SebPendingTransactionRow row,
      @Nullable TulevaFund rowFund,
      MatchedRowInconsistency found,
      LocalDate reportDate) {
    log.error(
        "Matched SEB row cannot be recorded as the order's execution: reason={}, orderId={},"
            + " orderFund={}, rowFund={}, clientName={}, orderIsin={}, rowIsin={}, orderSide={},"
            + " rowSide={}, clientRef={}, ourRef={}, reportDate={}",
        found.reason(),
        order.getId(),
        order.getFund(),
        rowFund,
        row.clientName(),
        order.getInstrumentIsin(),
        row.isin(),
        order.getTransactionType(),
        row.side(),
        row.clientRef(),
        row.ourRef(),
        reportDate);
  }
}
