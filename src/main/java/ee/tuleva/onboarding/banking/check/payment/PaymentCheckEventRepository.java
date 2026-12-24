package ee.tuleva.onboarding.banking.check.payment;

import static org.springframework.transaction.annotation.Propagation.REQUIRES_NEW;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.CrudRepository;
import org.springframework.transaction.annotation.Transactional;

public interface PaymentCheckEventRepository extends CrudRepository<PaymentCheckEvent, Long> {
  Optional<PaymentCheckEvent> findByCheckTypeAndExternalKey(
      PaymentCheckType checkType, String externalKey);

  List<PaymentCheckEvent> findBySeverityAndLastSeenAtGreaterThanEqualAndLastSeenAtLessThan(
      PaymentCheckSeverity severity, Instant from, Instant until);

  List<PaymentCheckEvent> findByAlertFailedTrueOrderById();

  @Modifying
  @Transactional(propagation = REQUIRES_NEW)
  @Query("UPDATE PaymentCheckEvent e SET e.alertFailed = true WHERE e.id = :id")
  void markAlertFailed(Long id);

  @Modifying
  @Transactional
  @Query(
      "UPDATE PaymentCheckEvent e SET e.alertFailed = false"
          + " WHERE e.id = :id AND e.lastSeenAt = :lastSeenAt")
  void markAlertDelivered(Long id, Instant lastSeenAt);
}
