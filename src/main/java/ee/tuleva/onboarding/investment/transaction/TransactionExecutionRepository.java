package ee.tuleva.onboarding.investment.transaction;

import ee.tuleva.onboarding.tulevafund.TulevaFund;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

public interface TransactionExecutionRepository extends JpaRepository<TransactionExecution, Long> {

  @Query(
      """
      SELECT COUNT(e) > 0 FROM TransactionExecution e
      WHERE e.updatedAt >= :since
        AND e.orderId IN (SELECT o.id FROM TransactionOrder o WHERE o.fund = :fund)
      """)
  boolean existsForFundUpdatedSince(TulevaFund fund, Instant since);

  List<TransactionExecution> findAllByOrderId(Long orderId);

  Optional<TransactionExecution> findByBrokerTransactionId(String brokerTransactionId);

  List<TransactionExecution> findAllByBrokerTransactionId(String brokerTransactionId);

  List<TransactionExecution> findByOrderIdIn(Collection<Long> orderIds);

  @Query(
      """
      SELECT DISTINCT o.instrumentIsin FROM TransactionOrder o, TransactionExecution e
      WHERE e.orderId = o.id
        AND o.fund = :fund
        AND e.reportedDate >= :from
        AND e.reportedDate <= :until
        AND e.id NOT IN (:executionIds)
      """)
  Set<String> findIsinsOfOtherFillsReportedFromUntil(
      TulevaFund fund, LocalDate from, LocalDate until, Collection<Long> executionIds);

  List<TransactionExecution> findAllByBrokerTransactionIdIn(
      Collection<String> brokerTransactionIds);

  @Query(
      """
      SELECT e FROM TransactionExecution e
      WHERE e.orderId IN (:orderIds)
        AND e.executionTimestamp >= :fromInclusive
        AND e.executionTimestamp < :toExclusive
      """)
  List<TransactionExecution> findByOrderIdInAndExecutionTimestampInRange(
      Collection<Long> orderIds, Instant fromInclusive, Instant toExclusive);

  @Query(
      value =
          """
          SELECT COALESCE(SUM(
              COALESCE(e.commission_amount, 0) + COALESCE(e.settlement_fee_amount, 0)
          ), 0)
          FROM investment_transaction_execution e
          JOIN investment_transaction_order o ON e.order_id = o.id
          WHERE o.fund_code = :fundCode
            AND e.execution_timestamp >= :fromInclusive
            AND e.execution_timestamp < :toExclusive
          """,
      nativeQuery = true)
  BigDecimal sumCommissionsForFundAndPeriod(
      String fundCode, Instant fromInclusive, Instant toExclusive);

  @Query(
      value =
          """
          SELECT COALESCE(SUM(e.settlement_fee_amount), 0)
          FROM investment_transaction_execution e
          JOIN investment_transaction_order o ON e.order_id = o.id
          WHERE o.fund_code = :fundCode
            AND e.execution_timestamp >= :fromInclusive
            AND e.execution_timestamp < :toExclusive
          """,
      nativeQuery = true)
  BigDecimal sumSettlementFeesForFundAndPeriod(
      String fundCode, Instant fromInclusive, Instant toExclusive);
}
