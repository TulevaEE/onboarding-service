package ee.tuleva.onboarding.investment.transaction.ingest;

import static java.util.function.Predicate.not;

import ee.tuleva.onboarding.investment.transaction.TransactionExecution;
import ee.tuleva.onboarding.investment.transaction.TransactionExecutionRepository;
import ee.tuleva.onboarding.investment.transaction.TransactionOrder;
import ee.tuleva.onboarding.investment.transaction.TransactionSettlement;
import ee.tuleva.onboarding.investment.transaction.TransactionSettlementRepository;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

@Slf4j
@Component
@RequiredArgsConstructor
class SebMatchedRowProcessor {

  private final SebMatchedRowConsistencyChecker consistencyChecker;
  private final QuantityAmountValidator quantityAmountValidator;
  private final ExecutionPriceConsistencyChecker priceConsistencyChecker;
  private final SebExecutionUpserter executionUpserter;
  private final ReportedQuantityNormalizer quantityNormalizer;
  private final TransactionExecutionRepository executionRepository;
  private final ReconciliationAuditRecorder auditRecorder;
  private final TransactionSettlementRepository settlementRepository;

  RowOutcome process(
      TransactionOrder order,
      SebPendingTransactionRow row,
      LocalDate reportDate,
      LocalDate asOfDate,
      TransactionMatchingProperties matchingProperties,
      ReconciliationRun run) {
    if (!consistencyChecker.isConsistent(order, row, reportDate, run)) {
      executionUpserter.dateByFirstListingOnly(row, reportDate, asOfDate, run);
      return RowOutcome.MATCHED;
    }
    Optional<TransactionSettlement> settlement = settlementRepository.findByOrderId(order.getId());
    if (settlement.isPresent()) {
      handleSettledOrderReappearance(order, settlement.get(), row, reportDate);
      executionUpserter.dateByFirstListingOnly(row, reportDate, asOfDate, run);
      return RowOutcome.MATCHED;
    }
    Optional<QuantityAmountMismatchEvent> blankEconomics =
        quantityAmountValidator.detectBlankEconomics(order, row, matchingProperties);
    if (blankEconomics.isPresent()) {
      reportMismatch(blankEconomics.get().withReportDate(reportDate), row, run);
      executionUpserter.dateByFirstListingOnly(row, reportDate, asOfDate, run);
      return RowOutcome.MATCHED;
    }
    List<TransactionExecution> existingExecutions =
        executionRepository.findAllByOrderId(order.getId()).stream()
            .filter(not(TransactionExecution::isRecordedByRegisterCorrection))
            .toList();
    SebPendingTransactionRow normalizedRow =
        quantityNormalizer.normalize(order, row, existingExecutions);
    Optional<QuantityAmountMismatchEvent> mismatch =
        quantityAmountValidator.validateCumulative(
            order, normalizedRow, existingExecutions, matchingProperties);
    if (mismatch.isPresent()) {
      reportMismatch(mismatch.get().withReportDate(reportDate), normalizedRow, run);
      executionUpserter.dateByFirstListingOnly(row, reportDate, asOfDate, run);
      return RowOutcome.MATCHED;
    }
    BigDecimal reportedQuantity = substitutedReportedQuantity(row, normalizedRow);
    if (executionUpserter.upsert(
        normalizedRow, order, reportDate, asOfDate, reportedQuantity, run)) {
      checkPriceConsistency(order, reportDate, matchingProperties, run);
      return RowOutcome.MATCHED;
    }
    return RowOutcome.SKIPPED;
  }

  private static @Nullable BigDecimal substitutedReportedQuantity(
      SebPendingTransactionRow reportedRow, SebPendingTransactionRow normalizedRow) {
    BigDecimal reported = reportedRow.quantity();
    BigDecimal stored = normalizedRow.quantity();
    if (reported == null || stored == null || stored.compareTo(reported) == 0) {
      return null;
    }
    return reported;
  }

  private void checkPriceConsistency(
      TransactionOrder order,
      LocalDate reportDate,
      TransactionMatchingProperties properties,
      ReconciliationRun run) {
    priceConsistencyChecker
        .check(
            order,
            executionRepository.findAllByOrderId(order.getId()),
            properties.executionPriceConsistencyTolerance())
        .ifPresent(
            event -> {
              log.error(
                  "Cross-piece price divergence: orderId={}, isin={}, min={}, max={}, spread={},"
                      + " tolerance={}, reportDate={}",
                  order.getId(),
                  order.getInstrumentIsin(),
                  event.minUnitPrice(),
                  event.maxUnitPrice(),
                  event.relativeSpread(),
                  event.tolerance(),
                  reportDate);
              run.raise(event.withReportDate(reportDate));
            });
  }

  private void reportMismatch(
      QuantityAmountMismatchEvent event, SebPendingTransactionRow row, ReconciliationRun run) {
    log.info(
        "Quantity/amount mismatch: clientRef={}, ourRef={}, isin={}, kind={}, expected={},"
            + " actual={}, reportDate={}",
        row.clientRef(),
        row.ourRef(),
        row.isin(),
        event.kind(),
        event.expected(),
        event.actual(),
        event.reportDate());
    auditRecorder.recordQuantityAmountMismatch(event);
    run.raise(event);
  }

  private void handleSettledOrderReappearance(
      TransactionOrder order,
      TransactionSettlement settlement,
      SebPendingTransactionRow row,
      LocalDate reportDate) {
    if (!reportDate.isAfter(settlement.getReportDate())) {
      return;
    }
    log.error(
        "Settled order reappeared in pending report: orderId={}, settlementReportDate={},"
            + " reportDate={}, clientRef={}, ourRef={}",
        order.getId(),
        settlement.getReportDate(),
        reportDate,
        row.clientRef(),
        row.ourRef());
    auditRecorder.recordSettlementReappeared(order, settlement, row, reportDate);
  }
}
