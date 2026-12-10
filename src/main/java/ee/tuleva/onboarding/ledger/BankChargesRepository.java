package ee.tuleva.onboarding.ledger;

import static ee.tuleva.onboarding.ledger.SavingsFundLedger.MetadataKey.REVERSAL_OF;
import static ee.tuleva.onboarding.ledger.SystemAccount.BANK_FEE;
import static ee.tuleva.onboarding.ledger.SystemAccount.OVERDRAFT_INTEREST;
import static ee.tuleva.onboarding.ledger.SystemAccount.UNPAIRED_BANK_REVERSAL;

import ee.tuleva.onboarding.tulevafund.TulevaFund;
import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
@RequiredArgsConstructor
public class BankChargesRepository {

  private static final ZoneId ESTONIAN_ZONE = ZoneId.of("Europe/Tallinn");

  private final JdbcClient jdbcClient;

  public BankCharges chargedBetween(
      TulevaFund fund, LocalDate fromInclusive, LocalDate toInclusive) {
    var from = startOf(fromInclusive);
    var toExclusive = startOf(toInclusive.plusDays(1));
    return new BankCharges(
        netChargedOn(BANK_FEE, fund, from, toExclusive),
        netChargedOn(OVERDRAFT_INTEREST, fund, from, toExclusive));
  }

  private BigDecimal netChargedOn(
      SystemAccount chargeAccount, TulevaFund fund, Timestamp from, Timestamp toExclusive) {
    return jdbcClient
        .sql(
            """
            SELECT COALESCE(SUM(e.amount), 0)
            FROM ledger.entry e
            JOIN ledger.account a ON e.account_id = a.id
            JOIN ledger.transaction t ON e.transaction_id = t.id
            WHERE a.name = :chargeAccount
              AND a.purpose = 'SYSTEM_ACCOUNT'
              AND t.transaction_date >= :fromInclusive
              AND t.transaction_date < :toExclusive
              AND NOT EXISTS (
                SELECT 1 FROM ledger.transaction original
                WHERE CAST(original.id AS VARCHAR) = jsonb_extract_path_text(t.metadata, :reversalOf)
                  AND original.transaction_date < :fromInclusive)
            """)
        .param("chargeAccount", chargeAccount.getAccountName(fund))
        .param("reversalOf", REVERSAL_OF.getKey())
        .param("fromInclusive", from)
        .param("toExclusive", toExclusive)
        .query(BigDecimal.class)
        .single();
  }

  public boolean hasUnpairedReversalBetween(
      TulevaFund fund, LocalDate fromInclusive, LocalDate toInclusive) {
    return jdbcClient
            .sql(
                """
                SELECT COUNT(*)
                FROM ledger.entry e
                JOIN ledger.account a ON e.account_id = a.id
                JOIN ledger.transaction t ON e.transaction_id = t.id
                WHERE a.name = :unpairedReversalAccount
                  AND a.purpose = 'SYSTEM_ACCOUNT'
                  AND t.transaction_date >= :fromInclusive
                  AND t.transaction_date < :toExclusive
                  AND (SELECT SUM(balance.amount) FROM ledger.entry balance
                       WHERE balance.account_id = a.id) <> 0
                """)
            .param("unpairedReversalAccount", UNPAIRED_BANK_REVERSAL.getAccountName(fund))
            .param("fromInclusive", startOf(fromInclusive))
            .param("toExclusive", startOf(toInclusive.plusDays(1)))
            .query(Long.class)
            .single()
        > 0;
  }

  public Optional<LocalDate> statementsInLedgerFrom(
      TulevaFund fund, List<SystemAccount> accountsBankStatementsBookTo) {
    return jdbcClient
        .sql(
            """
            SELECT t.transaction_date
            FROM ledger.entry e
            JOIN ledger.account a ON e.account_id = a.id
            JOIN ledger.transaction t ON e.transaction_id = t.id
            WHERE a.name IN (:sebAccounts)
              AND a.purpose = 'SYSTEM_ACCOUNT'
            ORDER BY t.transaction_date
            LIMIT 1
            """)
        .param(
            "sebAccounts",
            accountsBankStatementsBookTo.stream()
                .map(account -> account.getAccountName(fund))
                .toList())
        .query((rs, rowNum) -> rs.getTimestamp("transaction_date"))
        .optional()
        .map(firstLine -> firstLine.toInstant().atZone(ESTONIAN_ZONE).toLocalDate())
        .map(firstLineDay -> firstLineDay.withDayOfMonth(1));
  }

  private static Timestamp startOf(LocalDate day) {
    return Timestamp.from(day.atStartOfDay(ESTONIAN_ZONE).toInstant());
  }
}
