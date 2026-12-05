package ee.tuleva.onboarding.investment.transaction;

import static java.time.ZoneOffset.UTC;
import static java.util.Objects.requireNonNull;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.jdbc.support.KeyHolder;
import org.springframework.stereotype.Repository;

@Repository
@RequiredArgsConstructor
@NullMarked
public class RegisterCorrectionRepository {

  private static final String CORRECTIONS =
      """
      SELECT id, correction_kind, order_id, execution_id, previous_date, corrected_date, reason,
             proposed_by, proposed_by_name, proposed_at, approved_by, approved_by_name,
             approved_at, dashboard_proposal_id, operator_statement_id, created_at
      FROM investment_register_correction
      """;

  private final JdbcClient jdbcClient;

  public RegisterCorrection save(RegisterCorrection correction) {
    KeyHolder keys = new GeneratedKeyHolder();
    jdbcClient
        .sql(
            """
                INSERT INTO investment_register_correction
                  (correction_kind, order_id, execution_id, previous_date, corrected_date, reason,
                   proposed_by, proposed_by_name, proposed_at, approved_by, approved_by_name,
                   approved_at, dashboard_proposal_id, operator_statement_id, created_at)
                VALUES (:kind, :orderId, :executionId, :previousDate, :correctedDate, :reason,
                  :proposedBy, :proposedByName, :proposedAt, :approvedBy, :approvedByName,
                  :approvedAt, :dashboardProposalId, :operatorStatementId, :createdAt)
                """)
        .param("kind", correction.correctionKind().name())
        .param("orderId", correction.orderId())
        .param("executionId", correction.executionId())
        .param("previousDate", correction.previousDate())
        .param("correctedDate", correction.correctedDate())
        .param("reason", correction.reason())
        .param("proposedBy", correction.proposedBy())
        .param("proposedByName", correction.proposedByName())
        .param("proposedAt", atUtc(correction.proposedAt()))
        .param("approvedBy", correction.approvedBy())
        .param("approvedByName", correction.approvedByName())
        .param("approvedAt", atUtc(correction.approvedAt()))
        .param("dashboardProposalId", correction.dashboardProposalId())
        .param("operatorStatementId", correction.operatorStatementId())
        .param("createdAt", atUtc(correction.createdAt()))
        .update(keys, "id");
    return correction.toBuilder().id(requireNonNull(keys.getKey()).longValue()).build();
  }

  public boolean existsByDashboardProposalId(String dashboardProposalId) {
    return jdbcClient
            .sql(
                "SELECT COUNT(*) FROM investment_register_correction"
                    + " WHERE dashboard_proposal_id = :proposalId")
            .param("proposalId", dashboardProposalId)
            .query(Long.class)
            .single()
        > 0;
  }

  public List<RegisterCorrection> findByOrderId(long orderId) {
    return jdbcClient
        .sql(CORRECTIONS + " WHERE order_id = :orderId ORDER BY id")
        .param("orderId", orderId)
        .query(RegisterCorrectionRepository::correction)
        .list();
  }

  public List<RegisterCorrection> findByKindAndExecutionIds(
      RegisterCorrectionKind kind, Collection<Long> executionIds) {
    return jdbcClient
        .sql(
            CORRECTIONS
                + " WHERE correction_kind = :kind AND execution_id IN (:executionIds) ORDER BY id")
        .param("kind", kind.name())
        .param("executionIds", executionIds)
        .query(RegisterCorrectionRepository::correction)
        .list();
  }

  public Optional<RegisterCorrection> findLatestByKindAndExecutionId(
      RegisterCorrectionKind kind, long executionId) {
    return jdbcClient
        .sql(
            CORRECTIONS
                + " WHERE correction_kind = :kind AND execution_id = :executionId"
                + " ORDER BY id DESC LIMIT 1")
        .param("kind", kind.name())
        .param("executionId", executionId)
        .query(RegisterCorrectionRepository::correction)
        .optional();
  }

  public Optional<RegisterCorrection> findLatestByKindAndOrderId(
      RegisterCorrectionKind kind, long orderId) {
    return jdbcClient
        .sql(
            CORRECTIONS
                + " WHERE correction_kind = :kind AND order_id = :orderId"
                + " ORDER BY id DESC LIMIT 1")
        .param("kind", kind.name())
        .param("orderId", orderId)
        .query(RegisterCorrectionRepository::correction)
        .optional();
  }

  private static OffsetDateTime atUtc(Instant instant) {
    return instant.atOffset(UTC);
  }

  private static RegisterCorrection correction(ResultSet rs, int rowNum) throws SQLException {
    return new RegisterCorrection(
        rs.getLong("id"),
        RegisterCorrectionKind.valueOf(rs.getString("correction_kind")),
        rs.getLong("order_id"),
        nullableLong(rs, "execution_id"),
        rs.getObject("previous_date", LocalDate.class),
        rs.getObject("corrected_date", LocalDate.class),
        rs.getString("reason"),
        rs.getString("proposed_by"),
        rs.getString("proposed_by_name"),
        instant(rs, "proposed_at"),
        rs.getString("approved_by"),
        rs.getString("approved_by_name"),
        instant(rs, "approved_at"),
        rs.getString("dashboard_proposal_id"),
        rs.getString("operator_statement_id"),
        instant(rs, "created_at"));
  }

  private static @Nullable Long nullableLong(ResultSet rs, String column) throws SQLException {
    long value = rs.getLong(column);
    return rs.wasNull() ? null : value;
  }

  private static Instant instant(ResultSet rs, String column) throws SQLException {
    return rs.getObject(column, OffsetDateTime.class).toInstant();
  }
}
