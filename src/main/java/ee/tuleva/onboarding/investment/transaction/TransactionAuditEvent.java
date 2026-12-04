package ee.tuleva.onboarding.investment.transaction;

import static ee.tuleva.onboarding.time.ClockHolder.clock;
import static org.hibernate.type.SqlTypes.JSON;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.PrePersist;
import jakarta.persistence.Table;
import jakarta.validation.constraints.NotNull;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.JdbcTypeCode;
import org.jspecify.annotations.Nullable;

@Data
@Builder
@Entity
@Table(name = "investment_transaction_audit_event")
@AllArgsConstructor
@NoArgsConstructor
public class TransactionAuditEvent {

  @Id
  @GeneratedValue(strategy = GenerationType.IDENTITY)
  private Long id;

  @ManyToOne
  @JoinColumn(name = "batch_id")
  @Nullable
  private TransactionBatch batch;

  @Column(name = "order_id")
  @Nullable
  private Long orderId;

  @NotNull private String eventType;

  @Column(name = "dedup_key")
  @Nullable
  private String dedupKey;

  @Nullable private String actor;

  @NotNull
  @Builder.Default
  @JdbcTypeCode(JSON)
  private Map<String, Object> payload = Map.of();

  @Nullable private Instant createdAt;

  @PrePersist
  protected void onCreate() {
    if (createdAt == null) {
      createdAt = clock().instant();
    }
  }

  @SuppressWarnings("unchecked")
  static List<GateFailure> inputGateFailuresIn(List<TransactionAuditEvent> events) {
    return events.stream()
        .map(event -> event.getPayload().get("inputGateFailures"))
        .filter(List.class::isInstance)
        .flatMap(failures -> ((List<Map<String, Object>>) failures).stream())
        .map(GateFailure::fromPayload)
        .toList();
  }

  static @Nullable Map<String, Object> calculationSnapshotIn(List<TransactionAuditEvent> events) {
    return events.stream()
        .filter(event -> "CALCULATION_COMPLETED".equals(event.getEventType()))
        .map(TransactionAuditEvent::getPayload)
        .findFirst()
        .orElse(null);
  }
}
