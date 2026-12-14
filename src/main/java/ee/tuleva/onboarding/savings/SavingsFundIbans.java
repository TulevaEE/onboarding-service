package ee.tuleva.onboarding.savings;

import static ee.tuleva.onboarding.savings.fund.redemption.RedemptionRequest.Status.PROCESSED;
import static java.util.Objects.requireNonNull;

import ee.tuleva.onboarding.party.PartyId;
import ee.tuleva.onboarding.savings.fund.OwnDepositHistory;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.stream.Stream;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
public class SavingsFundIbans {

  private final OwnDepositHistory ownDepositHistory;
  private final JdbcClient jdbcClient;

  public record SeenIban(String iban, Instant firstSeenAt) {}

  public List<SeenIban> seenUntil(PartyId party, Instant until) {
    return Stream.concat(
            ownDepositHistory.firstDepositPerRemitterIban(party, until).stream()
                .map(deposit -> new SeenIban(deposit.remitterIban(), deposit.recordedAt())),
            firstPayoutPerCustomerIban(party, until).stream())
        .toList();
  }

  private List<SeenIban> firstPayoutPerCustomerIban(PartyId party, Instant paidUntil) {
    return jdbcClient
        .sql(
            """
            SELECT customer_iban, MIN(processed_at) AS first_paid_at
            FROM redemption_request
            WHERE party_type = :partyType AND party_code = :partyCode
              AND status = :paidOut
              AND processed_at <= :paidUntil
            GROUP BY customer_iban
            """)
        .param("partyType", party.type().name())
        .param("partyCode", party.code())
        .param("paidOut", PROCESSED.name())
        .param("paidUntil", Timestamp.from(paidUntil))
        .query(
            (rs, rowNum) ->
                new SeenIban(
                    requireNonNull(rs.getString("customer_iban")),
                    rs.getTimestamp("first_paid_at").toInstant()))
        .list();
  }
}
