package ee.tuleva.onboarding.ledger;

import static ee.tuleva.onboarding.ledger.SystemAccount.BANK_FEE;
import static ee.tuleva.onboarding.ledger.SystemAccount.INTEREST_INCOME;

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
        bankFeesNetOfRefunds(fund, from, toExclusive),
        overdraftInterestNotUndone(fund, from, toExclusive));
  }

  private BigDecimal bankFeesNetOfRefunds(TulevaFund fund, Timestamp from, Timestamp toExclusive) {
    return jdbcClient
        .sql(
            """
            SELECT COALESCE(SUM(e.amount), 0)
            FROM ledger.entry e
            JOIN ledger.account a ON e.account_id = a.id
            JOIN ledger.transaction t ON e.transaction_id = t.id
            WHERE a.name = :bankFeeAccount
              AND a.purpose = 'SYSTEM_ACCOUNT'
              AND t.transaction_date >= :fromInclusive
              AND t.transaction_date < :toExclusive
            """)
        .param("bankFeeAccount", BANK_FEE.getAccountName(fund))
        .param("fromInclusive", from)
        .param("toExclusive", toExclusive)
        .query(BigDecimal.class)
        .single();
  }

  private BigDecimal overdraftInterestNotUndone(
      TulevaFund fund, Timestamp from, Timestamp toExclusive) {
    return jdbcClient
        .sql(
            """
            WITH interest_line AS (
              SELECT t.transaction_date, e.amount,
                     ROW_NUMBER() OVER (
                       PARTITION BY e.amount ORDER BY t.transaction_date, t.id) AS nth_of_its_amount
              FROM ledger.entry e
              JOIN ledger.account a ON e.account_id = a.id
              JOIN ledger.transaction t ON e.transaction_id = t.id
              WHERE a.name = :interestAccount
                AND a.purpose = 'SYSTEM_ACCOUNT'
                AND t.transaction_type = 'INTEREST_RECEIVED'
                AND t.transaction_date < :toExclusive
            )
            SELECT COALESCE(SUM(paid.amount), 0)
            FROM interest_line paid
            WHERE paid.amount > 0
              AND paid.transaction_date >= :fromInclusive
              AND paid.nth_of_its_amount > (
                SELECT COUNT(*) FROM interest_line opposite WHERE opposite.amount = -paid.amount)
            """)
        .param("interestAccount", INTEREST_INCOME.getAccountName(fund))
        .param("fromInclusive", from)
        .param("toExclusive", toExclusive)
        .query(BigDecimal.class)
        .single();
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
