package ee.tuleva.onboarding.withdrawals.takeover;

import static jakarta.persistence.EnumType.STRING;
import static lombok.AccessLevel.PACKAGE;
import static lombok.AccessLevel.PRIVATE;
import static lombok.AccessLevel.PROTECTED;
import static org.hibernate.type.SqlTypes.JSON;

import ee.tuleva.onboarding.auth.ClientOrigin;
import jakarta.persistence.Entity;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.JdbcTypeCode;
import org.jspecify.annotations.Nullable;

@Entity
@Table(name = "mandate_batch_takeover_check")
@Builder(access = PACKAGE)
@AllArgsConstructor(access = PRIVATE)
@NoArgsConstructor(access = PROTECTED)
class MandateBatchTakeoverCheck {

  @Id
  @GeneratedValue(strategy = GenerationType.IDENTITY)
  private @Nullable Long id;

  private Long mandateBatchId;

  private Long userId;

  private Instant signedAt;

  private Instant evaluatedAt;

  @JdbcTypeCode(JSON)
  private @Nullable ClientOrigin requestOrigin;

  private Locale locale;

  @JdbcTypeCode(JSON)
  private Set<TakeoverSignal> signals;

  @Enumerated(STRING)
  private PayoutTakeoverVerdict verdict;

  private @Nullable Integer maxWithdrawalPercentage;

  @JdbcTypeCode(JSON)
  private @Nullable Map<Long, PayoutIbanSighting> payoutIbanSightings;

  private @Nullable Instant latestContactChangeAt;

  @JdbcTypeCode(JSON)
  private Map<TakeoverSignal, CheckFailure> failedChecks;

  @JdbcTypeCode(JSON)
  private Map<TakeoverSignal, Long> checkDurationsMs;
}
