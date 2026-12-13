package ee.tuleva.onboarding.withdrawals.takeover;

import static java.util.Objects.requireNonNull;

import ee.tuleva.onboarding.mandate.MandateType;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
@RequiredArgsConstructor
class EarlierPayoutIbans {

  private static final List<String> PAYOUT_TYPES =
      Arrays.stream(MandateType.values())
          .filter(MandateType::isWithdrawalType)
          .map(MandateType::name)
          .toList();

  private final JdbcClient jdbcClient;

  record PayoutIban(String iban, Instant sentAt) {}

  List<PayoutIban> acceptedBefore(Long userId, Instant signedAt) {
    return jdbcClient
        .sql(
            """
            SELECT jsonb_extract_path_text(m.details, 'bankAccountDetails', 'accountIban') AS iban,
                   p.created_date AS sent_at
            FROM mandate m
            JOIN mandate_process p ON p.mandate_id = m.id
            WHERE m.user_id = :userId
              AND p.successful = TRUE
              AND p.created_date < :signedAt
              AND jsonb_extract_path_text(m.details, 'mandateType') IN (:payoutTypes)
              AND jsonb_extract_path_text(m.details, 'bankAccountDetails', 'accountIban') IS NOT NULL
              AND TRIM(jsonb_extract_path_text(m.details, 'bankAccountDetails', 'accountIban')) <> ''
            """)
        .param("userId", userId)
        .param("signedAt", Timestamp.from(signedAt))
        .param("payoutTypes", PAYOUT_TYPES)
        .query(
            (rs, rowNum) ->
                new PayoutIban(
                    requireNonNull(rs.getString("iban")), rs.getTimestamp("sent_at").toInstant()))
        .list();
  }
}
