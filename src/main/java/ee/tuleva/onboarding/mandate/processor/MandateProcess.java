package ee.tuleva.onboarding.mandate.processor;

import static ee.tuleva.onboarding.time.ClockHolder.clock;

import ee.tuleva.onboarding.applicationtype.ApplicationType;
import ee.tuleva.onboarding.mandate.Mandate;
import jakarta.annotation.Nullable;
import jakarta.persistence.*;
import jakarta.validation.constraints.NotNull;
import java.time.Instant;
import java.util.Optional;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

@Entity
@Table(name = "mandate_process")
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class MandateProcess {

  @Id
  @GeneratedValue(strategy = GenerationType.IDENTITY)
  private Long id;

  @ManyToOne
  @JoinColumn(name = "mandate_id", nullable = false)
  private Mandate mandate;

  private String processId;

  @Enumerated(EnumType.STRING)
  private ApplicationType type;

  private Boolean successful;

  @Nullable private Integer errorCode;

  @Nullable private String errorMessage;

  @Nullable private String errorMessageEst;

  @NotNull private Instant createdDate;

  @PrePersist
  protected void onCreate() {
    createdDate = clock().instant();
  }

  public Optional<Boolean> isSuccessful() {
    return Optional.ofNullable(successful);
  }

  public Optional<Boolean> getSuccessful() {
    return Optional.ofNullable(successful);
  }

  public Optional<Integer> getErrorCode() {
    return Optional.ofNullable(errorCode);
  }
}
