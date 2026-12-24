package ee.tuleva.onboarding.investment.transaction;

import static java.util.Objects.requireNonNull;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
@NullMarked
class OrderSends {

  private final JdbcClient jdbcClient;

  long record(OrderSend send) {
    var keyHolder = new GeneratedKeyHolder();
    @Nullable DashboardPackage dashboard = send.dashboard();
    jdbcClient
        .sql(
            """
            INSERT INTO investment_order_send (
                trade_date, package_number, files_made_at, fingerprint, sent_by, sender_name,
                first_confirmed_by, dashboard_package_id, dashboard_package_version,
                operator_statement_id, created_at)
            VALUES (
                :tradeDate, :packageNumber, :filesMadeAt, :fingerprint, :sentBy, :senderName,
                :firstConfirmedBy, :dashboardPackageId, :dashboardPackageVersion,
                :operatorStatementId, :createdAt)
            """)
        .param("tradeDate", send.tradeDate())
        .param("packageNumber", send.packageNumber())
        .param("filesMadeAt", Timestamp.from(send.filesMadeAt()))
        .param("fingerprint", send.confirmedFingerprint())
        .param("sentBy", send.sender().email())
        .param("senderName", send.sender().name())
        .param("firstConfirmedBy", dashboard == null ? null : dashboard.firstConfirmedBy())
        .param("dashboardPackageId", dashboard == null ? null : dashboard.packageId())
        .param("dashboardPackageVersion", dashboard == null ? null : dashboard.packageVersion())
        .param("operatorStatementId", dashboard == null ? null : dashboard.operatorStatementId())
        .param("createdAt", Timestamp.from(send.createdAt()))
        .update(keyHolder, "id");
    long id = requireNonNull(keyHolder.getKey(), "No id for the recorded send").longValue();
    send.batchIds()
        .forEach(
            batchId ->
                jdbcClient
                    .sql(
                        "INSERT INTO investment_order_send_batch (order_send_id, batch_id)"
                            + " VALUES (:orderSendId, :batchId)")
                    .param("orderSendId", id)
                    .param("batchId", batchId)
                    .update());
    return id;
  }

  Optional<RecordedSend> find(long id) {
    return jdbcClient
        .sql("SELECT * FROM investment_order_send WHERE id = :id")
        .param("id", id)
        .query((resultSet, rowNumber) -> recordedSend(resultSet, batchIdsOf(id)))
        .optional();
  }

  private List<Long> batchIdsOf(long id) {
    return jdbcClient
        .sql(
            "SELECT batch_id FROM investment_order_send_batch WHERE order_send_id = :id"
                + " ORDER BY batch_id")
        .param("id", id)
        .query((row, rowNumber) -> row.getLong("batch_id"))
        .list();
  }

  private static RecordedSend recordedSend(ResultSet row, List<Long> batchIds) throws SQLException {
    return new RecordedSend(
        row.getLong("id"),
        new OrderSend(
            row.getObject("trade_date", LocalDate.class),
            row.getTimestamp("files_made_at").toInstant(),
            row.getInt("package_number"),
            row.getString("fingerprint"),
            new OrderSender(row.getString("sent_by"), row.getString("sender_name")),
            batchIds,
            dashboardPackage(row),
            row.getTimestamp("created_at").toInstant()));
  }

  private static @Nullable DashboardPackage dashboardPackage(ResultSet row) throws SQLException {
    String packageId = row.getString("dashboard_package_id");
    if (packageId == null) {
      return null;
    }
    return new DashboardPackage(
        packageId,
        row.getLong("dashboard_package_version"),
        row.getString("first_confirmed_by"),
        row.getString("operator_statement_id"));
  }
}
