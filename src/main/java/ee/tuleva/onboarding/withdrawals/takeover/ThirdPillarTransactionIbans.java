package ee.tuleva.onboarding.withdrawals.takeover;

import static java.util.Objects.requireNonNull;

import java.time.LocalDate;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
@RequiredArgsConstructor
class ThirdPillarTransactionIbans {

  private final JdbcClient jdbcClient;

  record CounterpartyIban(String iban, LocalDate firstSeenOn) {}

  List<CounterpartyIban> seenBefore(String personalCode, LocalDate day) {
    return jdbcClient
        .sql(
            """
            SELECT counterparty_bank_account AS iban, MIN(reporting_date) AS first_seen_on
            FROM analytics.third_pillar_transactions
            WHERE personal_id = :personalCode
              AND reporting_date < :day
              AND TRIM(counterparty_code) = TRIM(personal_id)
              AND counterparty_bank_account IS NOT NULL
              AND TRIM(counterparty_bank_account) <> ''
            GROUP BY counterparty_bank_account
            """)
        .param("personalCode", personalCode)
        .param("day", day)
        .query(
            (rs, rowNum) ->
                new CounterpartyIban(
                    requireNonNull(rs.getString("iban")),
                    rs.getObject("first_seen_on", LocalDate.class)))
        .list();
  }
}
