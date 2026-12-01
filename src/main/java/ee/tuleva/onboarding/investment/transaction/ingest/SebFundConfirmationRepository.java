package ee.tuleva.onboarding.investment.transaction.ingest;

import ee.tuleva.onboarding.investment.transaction.TransactionType;
import ee.tuleva.onboarding.tulevafund.TulevaFund;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
@RequiredArgsConstructor
class SebFundConfirmationRepository {

  private static final String SELECT_BY_TRADE_REFERENCE =
      """
      SELECT trade_reference, fund_code, instrument_isin, transaction_type,
             order_received_at, pricing_date, source_file_key, source_uploaded_at
      FROM investment_seb_fund_confirmation
      WHERE trade_reference = :tradeReference
      """;

  private final JdbcClient jdbcClient;

  Optional<RecordedSebFundConfirmation> findByTradeReference(String tradeReference) {
    return select(SELECT_BY_TRADE_REFERENCE, tradeReference);
  }

  Optional<RecordedSebFundConfirmation> lockByTradeReference(String tradeReference) {
    return select(SELECT_BY_TRADE_REFERENCE + "FOR UPDATE", tradeReference);
  }

  boolean insertUnlessRecorded(RecordedSebFundConfirmation confirmation, Instant now) {
    return write(
            """
            INSERT INTO investment_seb_fund_confirmation (
              trade_reference, fund_code, instrument_isin, transaction_type,
              order_received_at, pricing_date, source_file_key, source_uploaded_at,
              created_at, updated_at)
            VALUES (
              :tradeReference, :fundCode, :isin, :side,
              :orderReceivedAt, :pricingDate, :sourceFileKey, :sourceUploadedAt,
              :now, :now)
            ON CONFLICT DO NOTHING
            """,
            confirmation,
            now)
        == 1;
  }

  void update(RecordedSebFundConfirmation confirmation, Instant now) {
    write(
        """
        UPDATE investment_seb_fund_confirmation
        SET fund_code = :fundCode,
            instrument_isin = :isin,
            transaction_type = :side,
            order_received_at = :orderReceivedAt,
            pricing_date = :pricingDate,
            source_file_key = :sourceFileKey,
            source_uploaded_at = :sourceUploadedAt,
            updated_at = :now
        WHERE trade_reference = :tradeReference
        """,
        confirmation,
        now);
  }

  private Optional<RecordedSebFundConfirmation> select(String sql, String tradeReference) {
    return jdbcClient
        .sql(sql)
        .param("tradeReference", tradeReference)
        .query((rs, rowNum) -> toRecorded(rs))
        .optional();
  }

  private int write(String sql, RecordedSebFundConfirmation confirmation, Instant now) {
    return jdbcClient
        .sql(sql)
        .param("tradeReference", confirmation.tradeReference())
        .param("fundCode", confirmation.fund().name())
        .param("isin", confirmation.isin())
        .param("side", confirmation.side().name())
        .param("orderReceivedAt", Timestamp.from(confirmation.orderReceivedAt()))
        .param("pricingDate", confirmation.pricingDate())
        .param("sourceFileKey", confirmation.sourceFileKey())
        .param("sourceUploadedAt", Timestamp.from(confirmation.sourceUploadedAt()))
        .param("now", Timestamp.from(now))
        .update();
  }

  private static RecordedSebFundConfirmation toRecorded(ResultSet rs) throws SQLException {
    return new RecordedSebFundConfirmation(
        rs.getString("trade_reference"),
        TulevaFund.valueOf(rs.getString("fund_code")),
        rs.getString("instrument_isin"),
        TransactionType.valueOf(rs.getString("transaction_type")),
        rs.getTimestamp("order_received_at").toInstant(),
        rs.getObject("pricing_date", LocalDate.class),
        rs.getString("source_file_key"),
        rs.getTimestamp("source_uploaded_at").toInstant());
  }
}
