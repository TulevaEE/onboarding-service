package ee.tuleva.onboarding.ledger;

import static ee.tuleva.onboarding.ledger.LedgerTransaction.TransactionType.MANAGEMENT_FEE_PAYMENT;
import static ee.tuleva.onboarding.ledger.SystemAccount.MANAGEMENT_FEE;
import static ee.tuleva.onboarding.ledger.SystemAccount.SECURITIES_UNITS;

import ee.tuleva.onboarding.tulevafund.TulevaFund;
import java.math.BigDecimal;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
@RequiredArgsConstructor
public class NavLedgerRepository {

  private final JdbcClient jdbcClient;

  public BigDecimal sumBalanceByAccountName(String accountName) {
    return jdbcClient
        .sql(
            """
            SELECT COALESCE(SUM(e.amount), 0) AS total_balance
            FROM ledger.entry e
            JOIN ledger.account a ON e.account_id = a.id
            WHERE a.name = :accountName
              AND a.purpose = 'USER_ACCOUNT'
            """)
        .param("accountName", accountName)
        .query(BigDecimal.class)
        .single();
  }

  public BigDecimal getFundUnitsBalance(String accountName) {
    return jdbcClient
        .sql(
            """
            SELECT COALESCE(SUM(e.amount), 0) AS total_balance
            FROM ledger.entry e
            JOIN ledger.account a ON e.account_id = a.id
            WHERE a.name = :accountName
              AND a.purpose = 'USER_ACCOUNT'
              AND a.asset_type = 'FUND_UNIT'
            """)
        .param("accountName", accountName)
        .query(BigDecimal.class)
        .single();
  }

  public BigDecimal getSystemAccountBalance(String accountName) {
    return jdbcClient
        .sql(
            """
            SELECT COALESCE(SUM(e.amount), 0) AS total_balance
            FROM ledger.entry e
            JOIN ledger.account a ON e.account_id = a.id
            WHERE a.name = :accountName
              AND a.purpose = 'SYSTEM_ACCOUNT'
            """)
        .param("accountName", accountName)
        .query(BigDecimal.class)
        .single();
  }

  public BigDecimal getSystemAccountBalanceBefore(String accountName, Instant before) {
    return jdbcClient
        .sql(
            """
            SELECT COALESCE(SUM(e.amount), 0) AS total_balance
            FROM ledger.entry e
            JOIN ledger.account a ON e.account_id = a.id
            JOIN ledger.transaction t ON e.transaction_id = t.id
            WHERE a.name = :accountName
              AND a.purpose = 'SYSTEM_ACCOUNT'
              AND t.transaction_date < :before
            """)
        .param("accountName", accountName)
        .param("before", Timestamp.from(before))
        .query(BigDecimal.class)
        .single();
  }

  public List<LedgerEntryAmount> findEntriesByTransactionTypeBetween(
      String accountName,
      LedgerTransaction.TransactionType transactionType,
      Instant fromInclusive,
      Instant toExclusive) {
    return jdbcClient
        .sql(
            """
            SELECT t.id AS transaction_id, t.transaction_date, e.amount
            FROM ledger.entry e
            JOIN ledger.account a ON e.account_id = a.id
            JOIN ledger.transaction t ON e.transaction_id = t.id
            WHERE a.name = :accountName
              AND a.purpose = 'SYSTEM_ACCOUNT'
              AND t.transaction_type = CAST(:transactionType AS ledger.transaction_type)
              AND t.transaction_date >= :fromInclusive
              AND t.transaction_date < :toExclusive
            ORDER BY t.transaction_date, t.id
            """)
        .param("accountName", accountName)
        .param("transactionType", transactionType.name())
        .param("fromInclusive", Timestamp.from(fromInclusive))
        .param("toExclusive", Timestamp.from(toExclusive))
        .query(NavLedgerRepository::entryAmount)
        .list();
  }

  public List<LedgerEntryAmount> findManagementFeePaymentsBetween(
      TulevaFund fund, Instant fromInclusive, Instant toExclusive) {
    return jdbcClient
        .sql(
            """
            SELECT transaction_id, transaction_date, amount
            FROM (
              SELECT t.id AS transaction_id, t.transaction_date,
                     CASE
                       WHEN t.external_reference IS NULL THEN e.amount
                       ELSE (
                         SELECT SUM(same_reference_entry.amount)
                         FROM ledger.transaction same_reference
                         JOIN ledger.entry same_reference_entry
                           ON same_reference_entry.transaction_id = same_reference.id
                         WHERE same_reference.external_reference = t.external_reference
                           AND same_reference_entry.account_id = a.id)
                     END AS amount
              FROM ledger.entry e
              JOIN ledger.account a ON e.account_id = a.id
              JOIN ledger.transaction t ON e.transaction_id = t.id
              WHERE a.name = :accountName
                AND a.purpose = 'SYSTEM_ACCOUNT'
                AND t.transaction_type = CAST(:payment AS ledger.transaction_type)
                AND t.transaction_date >= :fromInclusive
                AND t.transaction_date < :toExclusive
                AND NOT EXISTS (
                  SELECT 1
                  FROM ledger.transaction earlier
                  JOIN ledger.entry earlier_entry ON earlier_entry.transaction_id = earlier.id
                  WHERE earlier.external_reference = t.external_reference
                    AND earlier.transaction_type = t.transaction_type
                    AND earlier_entry.account_id = a.id
                    AND (earlier.transaction_date < t.transaction_date
                      OR (earlier.transaction_date = t.transaction_date AND earlier.id < t.id)))
            ) bank_payment_left_on_the_management_fee
            WHERE amount <> 0
            ORDER BY transaction_date, transaction_id
            """)
        .param("accountName", MANAGEMENT_FEE.getAccountName(fund))
        .param("payment", MANAGEMENT_FEE_PAYMENT.name())
        .param("fromInclusive", Timestamp.from(fromInclusive))
        .param("toExclusive", Timestamp.from(toExclusive))
        .query(NavLedgerRepository::entryAmount)
        .list();
  }

  private static LedgerEntryAmount entryAmount(ResultSet rs, int rowNum) throws SQLException {
    return new LedgerEntryAmount(
        rs.getObject("transaction_id", UUID.class),
        rs.getTimestamp("transaction_date").toInstant(),
        rs.getBigDecimal("amount"));
  }

  public boolean existsTransactionRecordedAfter(
      String accountName,
      LedgerTransaction.TransactionType transactionType,
      UUID earlierTransactionId,
      Instant datedFrom) {
    return jdbcClient
            .sql(
                """
                SELECT COUNT(*)
                FROM ledger.entry e
                JOIN ledger.account a ON e.account_id = a.id
                JOIN ledger.transaction t ON e.transaction_id = t.id
                JOIN ledger.transaction earlier ON earlier.id = :earlierTransactionId
                WHERE a.name = :accountName
                  AND a.purpose = 'SYSTEM_ACCOUNT'
                  AND t.transaction_type = CAST(:transactionType AS ledger.transaction_type)
                  AND t.transaction_date >= :datedFrom
                  AND t.created_at > earlier.created_at
                """)
            .param("accountName", accountName)
            .param("transactionType", transactionType.name())
            .param("earlierTransactionId", earlierTransactionId)
            .param("datedFrom", Timestamp.from(datedFrom))
            .query(Long.class)
            .single()
        > 0;
  }

  public Map<String, BigDecimal> getSecuritiesUnitBalances(TulevaFund fund) {
    String prefix = SECURITIES_UNITS.getAccountName(fund) + ":";
    Map<String, BigDecimal> balances = new HashMap<>();
    jdbcClient
        .sql(
            """
            SELECT a.name, COALESCE(SUM(e.amount), 0) AS total_balance
            FROM ledger.entry e
            JOIN ledger.account a ON e.account_id = a.id
            WHERE a.name LIKE :prefix
              AND a.purpose = 'SYSTEM_ACCOUNT'
            GROUP BY a.name
            """)
        .param("prefix", prefix + "%")
        .query(
            (rs, rowNum) -> {
              String accountName = rs.getString("name");
              BigDecimal balance = rs.getBigDecimal("total_balance");
              String isin = parseIsin(accountName);
              balances.put(isin, balance);
              return null;
            })
        .list();
    return balances;
  }

  public Map<String, BigDecimal> getSecuritiesUnitBalancesAt(Instant cutoff, TulevaFund fund) {
    String prefix = SECURITIES_UNITS.getAccountName(fund) + ":";
    Map<String, BigDecimal> balances = new HashMap<>();
    jdbcClient
        .sql(
            """
            SELECT a.name, COALESCE(SUM(e.amount), 0) AS total_balance
            FROM ledger.entry e
            JOIN ledger.account a ON e.account_id = a.id
            JOIN ledger.transaction t ON e.transaction_id = t.id
            WHERE a.name LIKE :prefix
              AND a.purpose = 'SYSTEM_ACCOUNT'
              AND t.transaction_date <= :cutoff
            GROUP BY a.name
            HAVING SUM(e.amount) <> 0
            """)
        .param("prefix", prefix + "%")
        .param("cutoff", Timestamp.from(cutoff))
        .query(
            (rs, rowNum) -> {
              String accountName = rs.getString("name");
              BigDecimal balance = rs.getBigDecimal("total_balance");
              String isin = parseIsin(accountName);
              balances.put(isin, balance);
              return null;
            })
        .list();
    return balances;
  }

  private String parseIsin(String accountName) {
    String[] parts = accountName.split(":");
    return parts[parts.length - 1];
  }
}
