package ee.tuleva.onboarding.investment.transaction.ingest;

import ee.tuleva.onboarding.investment.report.InvestmentReport;
import ee.tuleva.onboarding.investment.transaction.TransactionExecutionRepository;
import ee.tuleva.onboarding.investment.transaction.TransactionOrder;
import ee.tuleva.onboarding.investment.transaction.TransactionOrderRepository;
import java.util.List;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
class UnmatchedPendingTransactionFinder {

  private final SebPendingTransactionExtractor extractor;
  private final SebPendingTransactionMatcher matcher;
  private final SebPendingTransactionComplexMatcher complexMatcher;
  private final TransactionMatchingPolicy matchingPolicy;
  private final TransactionOrderRepository orderRepository;
  private final TransactionExecutionRepository executionRepository;
  private final SebClientNameToFundResolver fundResolver;

  record InconsistentMatchedRow(
      SebPendingTransactionRow row, TransactionOrder order, String reason) {}

  List<SebPendingTransactionRow> collectUnmatched(InvestmentReport report) {
    TransactionMatchingProperties matchingProperties = matchingPolicy.current();
    return extractor.extract(report).stream()
        .filter(row -> !isAlreadyLinkedToExecution(row))
        .filter(row -> matcher.match(row).isEmpty())
        .filter(row -> complexMatcher.match(row, matchingProperties).isEmpty())
        .filter(row -> !complexMatcher.hasNearMissCandidate(row, matchingProperties))
        .toList();
  }

  List<InconsistentMatchedRow> collectInconsistent(InvestmentReport report) {
    return extractor.extract(report).stream()
        .map(this::toInconsistentMatchedRow)
        .flatMap(Optional::stream)
        .toList();
  }

  private Optional<InconsistentMatchedRow> toInconsistentMatchedRow(SebPendingTransactionRow row) {
    if (row.clientRef() == null) {
      return Optional.empty();
    }
    return orderRepository
        .findByOrderUuid(row.clientRef())
        .flatMap(
            order ->
                inconsistencyReason(order, row)
                    .map(reason -> new InconsistentMatchedRow(row, order, reason)));
  }

  private Optional<String> inconsistencyReason(
      TransactionOrder order, SebPendingTransactionRow row) {
    return MatchedRowInconsistency.of(
            order, row, fundResolver.resolve(row.clientName()).orElse(null))
        .map(MatchedRowInconsistency::reason);
  }

  private boolean isAlreadyLinkedToExecution(SebPendingTransactionRow row) {
    if (row.ourRef() != null
        && executionRepository.findByBrokerTransactionId(row.ourRef()).isPresent()) {
      return true;
    }
    if (row.clientRef() != null) {
      return orderRepository
          .findByOrderUuid(row.clientRef())
          .map(order -> !executionRepository.findAllByOrderId(order.getId()).isEmpty())
          .orElse(false);
    }
    return false;
  }
}
