package ee.tuleva.onboarding.investment.officialvalues;

import static jakarta.persistence.EnumType.STRING;
import static org.hibernate.type.SqlTypes.JSON;

import ee.tuleva.onboarding.admin.StatedMachine;
import ee.tuleva.onboarding.tulevafund.TulevaFund;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.Immutable;
import org.hibernate.annotations.JdbcTypeCode;
import org.jspecify.annotations.Nullable;

@Entity
@Immutable
@Table(name = "investment_official_values_check")
@NoArgsConstructor(access = AccessLevel.PROTECTED)
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class OfficialValuesCheck {

  @Id
  @GeneratedValue(strategy = GenerationType.IDENTITY)
  private @Nullable Long id;

  private String document;

  @Column(name = "commit_sha")
  private String commit;

  private @Nullable String version;
  private @Nullable LocalDate effectiveFrom;
  private @Nullable String pr;
  private @Nullable String protokoll;

  @Enumerated(STRING)
  private OfficialValueKind kind;

  @Enumerated(STRING)
  private Verdict verdict;

  @JdbcTypeCode(JSON)
  private List<Reason> reasons;

  @JdbcTypeCode(JSON)
  private List<Difference> differences;

  @JdbcTypeCode(JSON)
  private List<Map<String, String>> documentRows;

  private String actor;
  private String statementKeyId;
  private String statementId;
  private Instant receivedAt;

  static OfficialValuesCheck of(
      OfficialValuesCheckRequest request,
      Outcome outcome,
      StatedMachine machine,
      Instant receivedAt) {
    return new OfficialValuesCheck(
        null,
        request.document(),
        request.commit(),
        request.version(),
        request.effectiveFrom(),
        request.pr(),
        request.protokoll(),
        request.kind(),
        outcome.reasons().isEmpty() ? Verdict.APPLICABLE : Verdict.INVALID,
        outcome.reasons(),
        outcome.differences(),
        request.rows(),
        machine.actor(),
        machine.keyId(),
        machine.jti(),
        receivedAt);
  }

  StoredCheck stored() {
    if (id == null) {
      throw new IllegalStateException("Official values check not stored: document=" + document);
    }
    return new StoredCheck(
        id,
        document,
        commit,
        version,
        effectiveFrom,
        pr,
        protokoll,
        kind,
        verdict,
        reasons,
        differences,
        documentRows,
        actor,
        statementKeyId,
        statementId,
        receivedAt);
  }

  public enum Verdict {
    APPLICABLE,
    INVALID
  }

  public enum ValueField {
    EFFECTIVE_DATE,
    SOFT_LIMIT_PERCENT,
    HARD_LIMIT_PERCENT,
    RESERVE_SOFT,
    RESERVE_HARD,
    MIN_TRANSACTION,
    WEIGHT_PERCENT,
    WEIGHT_PERCENT_ABOVE_HARD_LIMIT
  }

  public enum ReasonCode {
    UNPARSEABLE,
    PR_MISSING,
    DECISION_REFERENCE_MISSING,
    NO_ROWS,
    UNREADABLE_ROW,
    DUPLICATE_ROW,
    VERSION_DATES_DIFFER_WITHIN_FUND,
    ISIN_NOT_IN_INSTRUMENT_REFERENCE,
    MONITORING_THRESHOLD_NOT_BELOW_LIMIT,
    OPTIMAL_RESERVE_NOT_ABOVE_MINIMUM,
    WEIGHTS_DO_NOT_SUM_TO_ONE,
    DATABASE_HOLDS_ANOTHER_VALUE_FOR_THIS_DATE,
    MODEL_WEIGHT_ABOVE_HARD_LIMIT,
    MODEL_WEIGHT_WITHOUT_A_STORED_HARD_LIMIT,
    MODEL_WEIGHT_ON_AN_INACTIVE_INSTRUMENT,
    NEGATIVE_MODEL_WEIGHT,
    NEGATIVE_FUND_LIMIT,
    NEGATIVE_POSITION_LIMIT,
    INSTRUMENT_WITHOUT_TRADING_TYPE
  }

  public record Reason(
      ReasonCode code, @Nullable TulevaFund fund, @Nullable String isin, @Nullable String detail) {

    Reason(ReasonCode code) {
      this(code, null, null, null);
    }

    Reason(ReasonCode code, TulevaFund fund, @Nullable String isin) {
      this(code, fund, isin, null);
    }
  }

  public record Difference(
      TulevaFund fund,
      @Nullable String isin,
      ValueField field,
      @Nullable String inDocument,
      @Nullable String inDatabase) {}

  record Outcome(List<Reason> reasons, List<Difference> differences) {}
}
