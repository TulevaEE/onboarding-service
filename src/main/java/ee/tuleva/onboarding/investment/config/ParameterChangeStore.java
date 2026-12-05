package ee.tuleva.onboarding.investment.config;

import ee.tuleva.onboarding.admin.StatedOperator;
import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.stream.IntStream;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.stereotype.Repository;

@Repository
@RequiredArgsConstructor
class ParameterChangeStore {

  private final JdbcClient jdbcClient;

  ParameterSourceType sourceTypeOf(String parameterName) {
    return jdbcClient
        .sql("SELECT source_type FROM investment_parameter_source WHERE parameter_name = :name")
        .param("name", parameterName)
        .query(String.class)
        .optional()
        .map(ParameterSourceType::valueOf)
        .orElseThrow(
            () ->
                new IllegalStateException(
                    "Parameter has no stored source: parameter=" + parameterName));
  }

  boolean hasValues(ParameterScope scope) {
    return jdbcClient
            .sql(
                "SELECT count(*) FROM investment_parameter WHERE parameter_name = :name AND "
                    + whereNullable("fund_code", "fund", scope.fundCode())
                    + " AND "
                    + whereNullable("isin", "isin", scope.isin()))
            .params(scopeParams(scope))
            .query(Long.class)
            .single()
        > 0;
  }

  boolean hasUnitThresholds(String fundCode) {
    return jdbcClient
            .sql(
                "SELECT count(*) FROM investment_unit_reconciliation_threshold"
                    + " WHERE fund_code = :fund")
            .param("fund", fundCode)
            .query(Long.class)
            .single()
        > 0;
  }

  boolean proposalApplied(String proposalId) {
    return jdbcClient
            .sql(
                "SELECT count(*) FROM investment_parameter_change"
                    + " WHERE dashboard_proposal_id = :proposalId")
            .param("proposalId", proposalId)
            .query(Long.class)
            .single()
        > 0;
  }

  long recordChange(
      ParameterScope scope,
      LocalDate effectiveDate,
      ParameterChangeType type,
      ParameterChangeEvidence evidence,
      StatedOperator operator,
      Instant at) {
    var keyHolder = new GeneratedKeyHolder();
    jdbcClient
        .sql(
            """
            INSERT INTO investment_parameter_change
              (parameter_name, fund_code, isin, effective_date, change_type, reason,
               change_source_type, change_source_reference, dashboard_proposal_id,
               proposed_by, proposer_name, proposed_at, requested_by, operator_statement_id,
               created_at)
            VALUES
              (:name, :fund, :isin, :effectiveDate, :changeType, :reason,
               :changeSourceType, :changeSourceReference, :proposalId,
               :proposedBy, :proposerName, :proposedAt, :requestedBy, :statementId,
               :createdAt)
            """)
        .params(scopeParams(scope))
        .param("effectiveDate", effectiveDate)
        .param("changeType", type.name())
        .param("reason", evidence.reason())
        .param("changeSourceType", evidence.changeSource().type().name())
        .param("changeSourceReference", evidence.changeSource().reference())
        .param("proposalId", evidence.proposalId())
        .param("proposedBy", evidence.proposal().email())
        .param("proposerName", evidence.proposal().name())
        .param("proposedAt", Timestamp.from(evidence.proposal().at()))
        .param("requestedBy", operator.email())
        .param("statementId", operator.jti())
        .param("createdAt", Timestamp.from(at))
        .update(keyHolder, "id");
    long changeId =
        Objects.requireNonNull(keyHolder.getKeyAs(Long.class), "No id for parameter change");
    recordApprovals(changeId, evidence);
    return changeId;
  }

  void recordParameterValue(
      ParameterScope scope, LocalDate effectiveDate, BigDecimal value, long changeId) {
    insertParameterRow(scope, effectiveDate, value, changeId);
  }

  void recordParameterWithdrawal(ParameterScope scope, LocalDate effectiveDate, long changeId) {
    insertParameterRow(scope, effectiveDate, null, changeId);
  }

  void recordUnitThreshold(
      String fundCode,
      LocalDate effectiveDate,
      BigDecimal warningUnits,
      @Nullable BigDecimal failUnits,
      long changeId) {
    jdbcClient
        .sql(
            """
            INSERT INTO investment_unit_reconciliation_threshold
              (fund_code, effective_date, warning_units, fail_units, change_id)
            VALUES (:fund, :effectiveDate, :warningUnits, :failUnits, :changeId)
            """)
        .param("fund", fundCode)
        .param("effectiveDate", effectiveDate)
        .param("warningUnits", warningUnits)
        .param("failUnits", failUnits)
        .param("changeId", changeId)
        .update();
  }

  private void insertParameterRow(
      ParameterScope scope, LocalDate effectiveDate, @Nullable BigDecimal value, long changeId) {
    jdbcClient
        .sql(
            """
            INSERT INTO investment_parameter
              (effective_date, parameter_name, fund_code, isin, numeric_value, change_id)
            VALUES (:effectiveDate, :name, :fund, :isin, :value, :changeId)
            """)
        .params(scopeParams(scope))
        .param("effectiveDate", effectiveDate)
        .param("value", value)
        .param("changeId", changeId)
        .update();
  }

  private void recordApprovals(long changeId, ParameterChangeEvidence evidence) {
    var approvals = evidence.approvals();
    IntStream.range(0, approvals.size())
        .forEach(
            index ->
                jdbcClient
                    .sql(
                        """
                        INSERT INTO investment_parameter_change_approval
                          (change_id, approval_number, approved_by, approver_name, approved_at)
                        VALUES (:changeId, :number, :approvedBy, :approverName, :approvedAt)
                        """)
                    .param("changeId", changeId)
                    .param("number", index + 1)
                    .param("approvedBy", approvals.get(index).email())
                    .param("approverName", approvals.get(index).name())
                    .param("approvedAt", Timestamp.from(approvals.get(index).at()))
                    .update());
  }

  private static String whereNullable(String column, String param, @Nullable String value) {
    return value == null ? column + " IS NULL" : column + " = :" + param;
  }

  private static Map<String, @Nullable Object> scopeParams(ParameterScope scope) {
    Map<String, @Nullable Object> params = new HashMap<>();
    params.put("name", scope.parameterName());
    params.put("fund", scope.fundCode());
    params.put("isin", scope.isin());
    return params;
  }
}
