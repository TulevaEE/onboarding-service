package ee.tuleva.onboarding.investment.transaction.ingest;

import static ee.tuleva.onboarding.investment.report.ReportProvider.SEB;
import static ee.tuleva.onboarding.investment.report.ReportType.PENDING_TRANSACTIONS;
import static ee.tuleva.onboarding.investment.transaction.ingest.ReconciliationAuditRecorder.REASON_FUND_MISMATCH;

import ee.tuleva.onboarding.investment.report.InvestmentReport;
import ee.tuleva.onboarding.investment.report.InvestmentReportService;
import ee.tuleva.onboarding.investment.transaction.TransactionOrder;
import java.math.BigDecimal;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
class SebListingsOfOrdersElsewhere {

  private final InvestmentReportService reportService;
  private final SebPendingTransactionExtractor extractor;
  private final SebClientNameToFundResolver fundResolver;

  Optional<String> latestOf(TransactionOrder order) {
    return reportService
        .getLatestReport(SEB, PENDING_TRANSACTIONS)
        .flatMap(report -> listingElsewhereIn(report, order));
  }

  private Optional<String> listingElsewhereIn(InvestmentReport report, TransactionOrder order) {
    return extractor.extract(report).stream()
        .filter(row -> order.getOrderUuid().equals(row.clientRef()))
        .flatMap(
            row -> anotherBookingOf(order, row).map(found -> describe(report, row, found)).stream())
        .findFirst();
  }

  private Optional<MatchedRowInconsistency> anotherBookingOf(
      TransactionOrder order, SebPendingTransactionRow row) {
    return MatchedRowInconsistency.of(
            order, row, fundResolver.resolve(row.clientName()).orElse(null))
        .filter(MatchedRowInconsistency::isAnotherBooking);
  }

  private static String describe(
      InvestmentReport report, SebPendingTransactionRow row, MatchedRowInconsistency found) {
    return "SEB's pending report of "
        + report.getReportDate()
        + " lists it as "
        + shown(row.side(), "(no side)")
        + " "
        + shown(row.isin(), "(no ISIN)")
        + " "
        + shown(row.quantity(), "(no quantity)")
        + (REASON_FUND_MISMATCH.equals(found.reason())
            ? " on the account of " + row.clientName()
            : "")
        + " (Our ref "
        + shown(row.ourRef(), "not given yet")
        + ")";
  }

  private static String shown(@Nullable Object value, String whenMissing) {
    if (value instanceof BigDecimal number) {
      return number.stripTrailingZeros().toPlainString();
    }
    return value == null ? whenMissing : value.toString();
  }
}
