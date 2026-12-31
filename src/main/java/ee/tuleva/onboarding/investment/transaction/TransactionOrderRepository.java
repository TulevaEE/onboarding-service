package ee.tuleva.onboarding.investment.transaction;

import ee.tuleva.onboarding.tulevafund.TulevaFund;
import jakarta.persistence.LockModeType;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Arrays;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;

public interface TransactionOrderRepository extends JpaRepository<TransactionOrder, Long> {

  List<TransactionOrder> findByBatchId(Long batchId);

  Optional<TransactionOrder> findByOrderUuid(UUID orderUuid);

  @Lock(LockModeType.PESSIMISTIC_WRITE)
  @Query("SELECT o FROM TransactionOrder o WHERE o.id = :id")
  Optional<TransactionOrder> findForUpdateById(Long id);

  List<TransactionOrder> findByOrderVenueAndOrderTimestampGreaterThanEqual(
      OrderVenue orderVenue, Instant since);

  List<TransactionOrder> findByInstrumentIsin(String instrumentIsin);

  List<TransactionOrder> findByFund(TulevaFund fund);

  boolean existsByFundAndOrderTimestampGreaterThanEqual(TulevaFund fund, Instant since);

  List<TransactionOrder>
      findByFundAndOrderStatusInAndOrderTimestampGreaterThanEqualAndOrderTimestampLessThan(
          TulevaFund fund, Collection<OrderStatus> statuses, Instant from, Instant until);

  // EXECUTED orders keep their cash impact until the expected settlement date has passed —
  // reconciliation flips SENT -> EXECUTED before cash actually settles (no settlement data yet).
  @Query(
      """
      SELECT o FROM TransactionOrder o
      WHERE o.fund = :fund
        AND (o.orderStatus = ee.tuleva.onboarding.investment.transaction.OrderStatus.SENT
             AND o.expectedSettlementDate > :asOfDate
          OR o.orderStatus = ee.tuleva.onboarding.investment.transaction.OrderStatus.EXECUTED
             AND o.expectedSettlementDate >= :asOfDate)
      """)
  List<TransactionOrder> findUnsettledOrders(TulevaFund fund, LocalDate asOfDate);

  @Query(
      """
      SELECT o FROM TransactionOrder o
      WHERE o.fund = :fund
        AND o.transactionType = ee.tuleva.onboarding.investment.transaction.TransactionType.SELL
        AND (o.orderStatus = ee.tuleva.onboarding.investment.transaction.OrderStatus.SENT
          OR o.orderStatus = ee.tuleva.onboarding.investment.transaction.OrderStatus.EXECUTED
             AND o.expectedSettlementDate >= :asOfDate
          OR EXISTS (
            SELECT e FROM TransactionExecution e
            WHERE e.orderId = o.id AND e.reportedDate >= :positionDate))
      """)
  List<TransactionOrder> findSalesTheReportMayNotShowYet(
      TulevaFund fund, LocalDate positionDate, LocalDate asOfDate);

  @Query(
      """
      SELECT o FROM TransactionOrder o
      WHERE o.fund = :fund
        AND (o.expectedSettlementDate IS NULL OR o.expectedSettlementDate > :positionDate)
        AND EXISTS (
          SELECT e FROM TransactionExecution e
          WHERE e.orderId = o.id AND e.reportedDate = :positionDate)
      """)
  List<TransactionOrder> findStillListedWithAFillReportedOn(
      TulevaFund fund, LocalDate positionDate);

  @Query(
      """
      SELECT o FROM TransactionOrder o
      WHERE o.fund = :fund
        AND (o.orderStatus = ee.tuleva.onboarding.investment.transaction.OrderStatus.SENT
             AND o.expectedSettlementDate > :asOfDate
          OR o.orderStatus = ee.tuleva.onboarding.investment.transaction.OrderStatus.EXECUTED
             AND o.expectedSettlementDate >= :asOfDate)
        AND o.createdAt < :createdBefore
      """)
  List<TransactionOrder> findUnsettledOrdersAsOf(
      TulevaFund fund, LocalDate asOfDate, Instant createdBefore);

  @Query(
      """
      SELECT o FROM TransactionOrder o
      WHERE o.orderStatus IN (:statuses)
      """)
  List<TransactionOrder> findByOrderStatusIn(Collection<OrderStatus> statuses);

  // Bounded by orderTimestamp so the settlement check does not scan the whole
  // historical EXECUTED backlog (orders never transition to SETTLED today).
  @Query(
      """
      SELECT o FROM TransactionOrder o
      WHERE o.orderStatus IN (:statuses)
        AND o.orderTimestamp >= :since
      """)
  List<TransactionOrder> findByOrderStatusInAndOrderTimestampSince(
      Collection<OrderStatus> statuses, Instant since);

  @Query(
      """
      SELECT new ee.tuleva.onboarding.investment.transaction.TradePrepRunExecution(
        e.executionTimestamp, e.reportedDate)
      FROM TransactionOrder o
        JOIN TransactionCommand c ON c.batchId = o.batch.id
        JOIN TransactionExecution e ON e.orderId = o.id
      WHERE c.mode = :mode
        AND o.fund = :fund
        AND o.orderStatus IN (:statuses)
        AND o.orderTimestamp >= :from
        AND o.orderTimestamp < :until
        AND (e.executionTimestamp IS NOT NULL OR e.reportedDate IS NOT NULL)
      """)
  List<TradePrepRunExecution> findExecutionsOfATradePrepRun(
      TulevaFund fund,
      TransactionMode mode,
      Collection<OrderStatus> statuses,
      Instant from,
      Instant until);

  @Query(
      """
      SELECT new ee.tuleva.onboarding.investment.transaction.TradePrepRunOrder(
        o.instrumentIsin, o.orderTimestamp, o.expectedSettlementDate)
      FROM TransactionOrder o
        JOIN TransactionCommand c ON c.batchId = o.batch.id
      WHERE c.mode = :mode
        AND o.fund = :fund
        AND o.orderStatus = :status
        AND o.orderTimestamp >= :from
        AND o.orderTimestamp < :until
      """)
  List<TradePrepRunOrder> findOrdersOfATradePrepRun(
      TulevaFund fund, TransactionMode mode, OrderStatus status, Instant from, Instant until);

  default List<TransactionOrder> findOverdueOrders(OrderStatus... statuses) {
    return findByOrderStatusIn(Arrays.asList(statuses));
  }
}
