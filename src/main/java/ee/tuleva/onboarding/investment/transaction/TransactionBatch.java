package ee.tuleva.onboarding.investment.transaction;

import static ee.tuleva.onboarding.time.ClockHolder.clock;
import static jakarta.persistence.EnumType.STRING;
import static org.hibernate.type.SqlTypes.JSON;

import ee.tuleva.onboarding.tulevafund.TulevaFund;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.PrePersist;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import jakarta.validation.constraints.NotNull;
import java.time.Instant;
import java.util.Base64;
import java.util.Map;
import java.util.Optional;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.JdbcTypeCode;

@Data
@Builder
@Entity
@Table(name = "investment_transaction_batch")
@AllArgsConstructor
@NoArgsConstructor
public class TransactionBatch {

  static final String AS_OF_DATE = "asOfDate";

  @Id
  @GeneratedValue(strategy = GenerationType.IDENTITY)
  private Long id;

  @NotNull
  @Enumerated(STRING)
  @Column(name = "fund_code")
  private TulevaFund fund;

  @NotNull private String createdBy;

  @NotNull
  @Enumerated(STRING)
  @Builder.Default
  private BatchStatus status = BatchStatus.DRAFT;

  @NotNull
  @Builder.Default
  @JdbcTypeCode(JSON)
  private Map<String, Object> metadata = Map.of();

  private Instant createdAt;

  private String confirmedBy;

  private Instant confirmedAt;

  private String cancellationReason;

  private String cancelledBy;

  private Instant cancelledAt;

  @Version private Long version;

  Optional<byte[]> exportFile(String type) {
    return metadata.get(type) instanceof String export
        ? Optional.of(Base64.getDecoder().decode(export))
        : Optional.empty();
  }

  @PrePersist
  protected void onCreate() {
    if (createdAt == null) {
      createdAt = clock().instant();
    }
  }
}
