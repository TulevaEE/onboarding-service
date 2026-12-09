package ee.tuleva.onboarding.investment.transaction.ingest;

import static ee.tuleva.onboarding.investment.report.ReportProvider.SEB;
import static ee.tuleva.onboarding.investment.report.ReportType.PENDING_TRANSACTIONS;
import static ee.tuleva.onboarding.investment.transaction.ingest.ReconciliationMode.LIVE;

import ee.tuleva.onboarding.investment.report.InvestmentReportService;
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
  private final InvestmentReportService reportService;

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
        && isSebsLatestReport(reportDate)
        && auditRecorder.recordFirstMisbookingAlert(order, found.reason(), reportDate)) {
      run.raise(new MisbookedOrderRowEvent(order, row, found.reason(), reportDate));
    }
    return false;
  }

  private boolean isSebsLatestReport(LocalDate reportDate) {
    return reportService
        .getLatestReport(SEB, PENDING_TRANSACTIONS)
        .map(latest -> !reportDate.isBefore(latest.getReportDate()))
        .orElse(true);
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
