package ee.tuleva.onboarding.investment.transaction.ingest;

import static ee.tuleva.onboarding.investment.report.ReportProvider.SEB;
import static ee.tuleva.onboarding.investment.report.ReportType.PENDING_TRANSACTIONS;
import static java.util.stream.Collectors.toSet;

import ee.tuleva.onboarding.investment.report.InvestmentReport;
import ee.tuleva.onboarding.investment.report.InvestmentReportService;
import ee.tuleva.onboarding.investment.report.SebReportHeaders;
import java.time.LocalDate;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

@Slf4j
@Component
@RequiredArgsConstructor
class LatestPendingReport {

  private final InvestmentReportService reportService;
  private final SebPendingTransactionExtractor extractor;

  boolean isLatest(LocalDate reportDate) {
    return reportService
        .getLatestReport(SEB, PENDING_TRANSACTIONS)
        .map(InvestmentReport::getReportDate)
        .map(latest -> !reportDate.isBefore(latest))
        .orElse(true);
  }

  Optional<PendingListing> listing() {
    return reportService.getLatestReport(SEB, PENDING_TRANSACTIONS).flatMap(this::listingOf);
  }

  private Optional<PendingListing> listingOf(InvestmentReport report) {
    SebPendingTransactionExtractor.ExtractionResult extraction =
        extractor.extractWithDiagnostics(report);
    if (!extraction.isComplete()) {
      log.warn(
          "Latest SEB pending report has malformed rows, no settlement from the bank:"
              + " reportDate={}, malformedCount={}",
          report.getReportDate(),
          extraction.malformedCount());
      return Optional.empty();
    }
    LocalDate asOfDate = SebReportHeaders.asOfDate(report);
    if (asOfDate == null) {
      log.warn(
          "Latest SEB pending report has no readable 'As of' date, no settlement from the bank:"
              + " reportDate={}",
          report.getReportDate());
      return Optional.empty();
    }
    List<SebPendingTransactionRow> rows = extraction.rows();
    return Optional.of(
        new PendingListing(
            asOfDate,
            rows.stream()
                .map(SebPendingTransactionRow::clientRef)
                .filter(Objects::nonNull)
                .collect(toSet()),
            rows.stream()
                .map(SebPendingTransactionRow::ourRef)
                .filter(Objects::nonNull)
                .collect(toSet()),
            rows.stream()
                .filter(row -> row.clientRef() == null && row.ourRef() == null)
                .map(SebPendingTransactionRow::isin)
                .filter(Objects::nonNull)
                .collect(toSet()),
            rows.stream()
                .filter(row -> row.ourRef() == null)
                .map(SebPendingTransactionRow::clientRef)
                .filter(Objects::nonNull)
                .collect(toSet())));
  }
}
