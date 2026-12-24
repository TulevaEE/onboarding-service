package ee.tuleva.onboarding.investment.epis;

import static ee.tuleva.onboarding.time.ClockHolder.clock;
import static jakarta.persistence.EnumType.STRING;

import jakarta.persistence.Entity;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.PrePersist;
import jakarta.persistence.PreUpdate;
import jakarta.persistence.Table;
import jakarta.validation.constraints.NotNull;
import java.time.Instant;
import java.time.LocalDate;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@Builder
@Entity
@Table(name = "peva_rava_cycle")
@AllArgsConstructor
@NoArgsConstructor
public class PevaRavaCycleEntity {

  @Id
  @GeneratedValue(strategy = GenerationType.IDENTITY)
  private Long id;

  @NotNull private LocalDate lockDate;

  @NotNull private LocalDate execDate;

  @NotNull
  @Enumerated(STRING)
  @Builder.Default
  private PevaRavaPhase phase = PevaRavaPhase.IGNORE;

  private Instant createdAt;

  private Instant updatedAt;

  static PevaRavaCycleEntity forCycle(PevaRavaCycle cycle) {
    return PevaRavaCycleEntity.builder()
        .lockDate(cycle.lockDate())
        .execDate(cycle.execDate())
        .build();
  }

  @PrePersist
  protected void onCreate() {
    Instant now = clock().instant();
    if (createdAt == null) {
      createdAt = now;
    }
    if (updatedAt == null) {
      updatedAt = now;
    }
  }

  @PreUpdate
  protected void onUpdate() {
    updatedAt = clock().instant();
  }
}
