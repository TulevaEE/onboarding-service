package ee.tuleva.onboarding.investment.officialvalues;

import static jakarta.persistence.EnumType.STRING;
import static org.hibernate.type.SqlTypes.JSON;

import ee.tuleva.onboarding.investment.officialvalues.OfficialValuesCheck.Difference;
import ee.tuleva.onboarding.investment.officialvalues.OfficialValuesCheck.Reason;
import jakarta.persistence.Entity;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.List;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.Immutable;
import org.hibernate.annotations.JdbcTypeCode;
import org.jspecify.annotations.Nullable;

@Entity
@Immutable
@Table(name = "investment_official_values_application")
@NoArgsConstructor(access = AccessLevel.PROTECTED)
@AllArgsConstructor(access = AccessLevel.PRIVATE)
class OfficialValuesApplication {

  @Id
  @GeneratedValue(strategy = GenerationType.IDENTITY)
  private @Nullable Long id;

  private long checkId;

  @Enumerated(STRING)
  private ApplicationOutcome outcome;

  @JdbcTypeCode(JSON)
  private List<Reason> reasons;

  @JdbcTypeCode(JSON)
  private List<Difference> differences;

  private int rowsInserted;
  private int rowsLinked;
  private Instant decidedAt;

  static OfficialValuesApplication applied(
      long checkId, Written written, List<Difference> warnings, Instant at) {
    return new OfficialValuesApplication(
        null,
        checkId,
        ApplicationOutcome.APPLIED,
        List.of(),
        warnings,
        written.inserted(),
        written.linked(),
        at);
  }

  static OfficialValuesApplication refused(long checkId, List<Reason> reasons, Instant at) {
    return new OfficialValuesApplication(
        null, checkId, ApplicationOutcome.REFUSED, reasons, List.of(), 0, 0, at);
  }

  static OfficialValuesApplication superseded(long checkId, Instant at) {
    return new OfficialValuesApplication(
        null, checkId, ApplicationOutcome.SUPERSEDED, List.of(), List.of(), 0, 0, at);
  }

  Decision decision() {
    return new Decision(checkId, outcome, reasons, differences, rowsInserted, rowsLinked);
  }

  enum ApplicationOutcome {
    APPLIED,
    REFUSED,
    SUPERSEDED
  }

  record Decision(
      long checkId,
      ApplicationOutcome outcome,
      List<Reason> reasons,
      List<Difference> warnings,
      int rowsInserted,
      int rowsLinked) {}

  record Written(int inserted, int linked) {

    static final Written NOTHING = new Written(0, 0);

    Written plus(Written other) {
      return new Written(inserted + other.inserted, linked + other.linked);
    }
  }
}
