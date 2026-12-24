package ee.tuleva.onboarding.investment.transaction;

import ee.tuleva.onboarding.tulevafund.TulevaFund;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

public interface TransactionAuditEventRepository
    extends JpaRepository<TransactionAuditEvent, Long> {

  List<TransactionAuditEvent> findByBatchIdOrderByCreatedAt(Long batchId);

  List<TransactionAuditEvent> findByBatchIdAndEventType(Long batchId, String eventType);

  List<TransactionAuditEvent> findByBatchFundAndEventTypeOrderByIdDesc(
      TulevaFund fund, String eventType);

  List<TransactionAuditEvent> findByEventType(String eventType);

  long countByEventType(String eventType);

  List<TransactionAuditEvent> findByEventTypeAndDedupKey(String eventType, String dedupKey);

  List<TransactionAuditEvent> findByOrderIdAndEventType(Long orderId, String eventType);

  Optional<TransactionAuditEvent> findFirstByEventTypeAndDedupKeyGreaterThanEqualOrderByDedupKeyAsc(
      String eventType, String dedupKey);

  @Query(
      """
      SELECT COUNT(e) FROM TransactionAuditEvent e
      WHERE e.eventType = :eventType
        AND e.orderId IN (SELECT o.id FROM TransactionOrder o WHERE o.batch.id = :batchId)
      """)
  long countOrderEventsInBatch(Long batchId, String eventType);

  @Query(
      """
      SELECT COUNT(e) FROM TransactionAuditEvent e LEFT JOIN e.batch b
      WHERE e.eventType IN (:eventTypes)
        AND e.createdAt >= :since
        AND (b.fund = :fund
          OR e.orderId IN (SELECT o.id FROM TransactionOrder o WHERE o.fund = :fund))
      """)
  long countFundEventsSince(TulevaFund fund, Collection<String> eventTypes, Instant since);
}
