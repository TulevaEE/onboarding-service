package ee.tuleva.onboarding.investment.config;

import ee.tuleva.onboarding.admin.StatedOperator;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.Objects;
import java.util.Optional;
import java.util.stream.IntStream;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.stereotype.Repository;

@Repository
@RequiredArgsConstructor
class ParameterSourceStore {

  private final JdbcClient jdbcClient;

  Optional<ParameterSourceType> lockedSourceTypeOf(String parameterName) {
    var locked =
        jdbcClient
            .sql(
                "SELECT parameter_name FROM investment_parameter_source"
                    + " WHERE parameter_name = :name FOR UPDATE")
            .param("name", parameterName)
            .query(String.class)
            .optional();
    return locked.flatMap(this::sourceTypeOf);
  }

  Optional<ParameterSourceType> sourceTypeOf(String parameterName) {
    return jdbcClient
        .sql("SELECT source_type FROM v_investment_parameter_source WHERE parameter_name = :name")
        .param("name", parameterName)
        .query(String.class)
        .optional()
        .map(ParameterSourceType::valueOf);
  }

  boolean proposalApplied(String proposalId) {
    return jdbcClient
            .sql(
                "SELECT count(*) FROM investment_parameter_source_change"
                    + " WHERE dashboard_proposal_id = :proposalId")
            .param("proposalId", proposalId)
            .query(Long.class)
            .single()
        > 0;
  }

  long record(
      ParameterSourceRequest request,
      ParameterSourceType previous,
      StatedOperator operator,
      Instant at) {
    var source = request.source();
    var evidence = request.evidence();
    var keyHolder = new GeneratedKeyHolder();
    jdbcClient
        .sql(
            """
            INSERT INTO investment_parameter_source_change
              (parameter_name, previous_source_type, source_type, source_document, source_point,
               dashboard_proposal_id, proposed_by, proposer_name, proposed_at, requested_by,
               operator_statement_id, created_at)
            VALUES
              (:name, :previous, :type, :document, :point,
               :proposalId, :proposedBy, :proposerName, :proposedAt, :requestedBy,
               :statementId, :createdAt)
            """)
        .param("name", request.parameter())
        .param("previous", previous.name())
        .param("type", source.type().name())
        .param("document", source.document())
        .param("point", source.point())
        .param("proposalId", evidence.proposalId())
        .param("proposedBy", evidence.proposal().email())
        .param("proposerName", evidence.proposal().name())
        .param("proposedAt", Timestamp.from(evidence.proposal().at()))
        .param("requestedBy", operator.email())
        .param("statementId", operator.jti())
        .param("createdAt", Timestamp.from(at))
        .update(keyHolder, "id");
    long id =
        Objects.requireNonNull(keyHolder.getKeyAs(Long.class), "No id for parameter source change");
    recordApprovals(id, evidence);
    return id;
  }

  private void recordApprovals(long sourceChangeId, ParameterSourceRequest.Evidence evidence) {
    var approvals = evidence.approvals();
    IntStream.range(0, approvals.size())
        .forEach(
            index ->
                jdbcClient
                    .sql(
                        """
                        INSERT INTO investment_parameter_source_change_approval
                          (source_change_id, approval_number, approved_by, approver_name,
                           approved_at)
                        VALUES (:id, :number, :approvedBy, :approverName, :approvedAt)
                        """)
                    .param("id", sourceChangeId)
                    .param("number", index + 1)
                    .param("approvedBy", approvals.get(index).email())
                    .param("approverName", approvals.get(index).name())
                    .param("approvedAt", Timestamp.from(approvals.get(index).at()))
                    .update());
  }
}
