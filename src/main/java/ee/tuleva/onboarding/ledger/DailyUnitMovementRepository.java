package ee.tuleva.onboarding.ledger;

import static ee.tuleva.onboarding.ledger.SystemAccount.FUND_UNITS_OUTSTANDING;
import static ee.tuleva.onboarding.ledger.UserAccount.REDEMPTIONS;
import static ee.tuleva.onboarding.ledger.UserAccount.SUBSCRIPTIONS;
import static ee.tuleva.onboarding.tulevafund.TulevaFund.TKF100;

import java.util.List;
import java.util.Objects;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
@RequiredArgsConstructor
public class DailyUnitMovementRepository {

  private static final String SAVINGS_FUND_MOVEMENTS_LATEST_FIRST =
      """
      WITH daily_units AS (
        SELECT
          CAST(t.transaction_date AS DATE) AS movement_date,
          ROUND(COALESCE(SUM(CASE WHEN e.amount > 0 THEN e.amount ELSE 0 END), 0), 3) AS issued_units,
          ROUND(COALESCE(SUM(CASE WHEN e.amount < 0 THEN -e.amount ELSE 0 END), 0), 3) AS redeemed_units
        FROM ledger.entry e
        JOIN ledger.transaction t ON e.transaction_id = t.id
        JOIN ledger.account a ON e.account_id = a.id
        WHERE a.name = :fundUnitsAccount
          AND a.purpose = 'SYSTEM_ACCOUNT'
        GROUP BY CAST(t.transaction_date AS DATE)
      ),
      daily_eur AS (
        SELECT
          CAST(t.transaction_date AS DATE) AS movement_date,
          ROUND(COALESCE(SUM(CASE WHEN a.name = :subscriptionsAccount THEN -e.amount ELSE 0 END), 0), 2) AS issued_amount,
          ROUND(COALESCE(SUM(CASE WHEN a.name = :redemptionsAccount THEN e.amount ELSE 0 END), 0), 2) AS redeemed_amount
        FROM ledger.entry e
        JOIN ledger.transaction t ON e.transaction_id = t.id
        JOIN ledger.account a ON e.account_id = a.id
        WHERE a.name IN (:subscriptionsAccount, :redemptionsAccount)
          AND a.purpose = 'USER_ACCOUNT'
        GROUP BY CAST(t.transaction_date AS DATE)
      )
      SELECT
        u.movement_date AS "date",
        u.issued_units AS "issuedUnits",
        COALESCE(eur.issued_amount, 0) AS "issuedAmount",
        u.redeemed_units AS "redeemedUnits",
        COALESCE(eur.redeemed_amount, 0) AS "redeemedAmount",
        SUM(u.issued_units - u.redeemed_units) OVER (ORDER BY u.movement_date) AS "unitsOutstanding"
      FROM daily_units u
      LEFT JOIN daily_eur eur ON eur.movement_date = u.movement_date
      ORDER BY u.movement_date DESC
      """;

  private final JdbcClient jdbcClient;

  public List<DailyUnitMovement> findSavingsFundMovementsLatestFirst() {
    return jdbcClient
        .sql(SAVINGS_FUND_MOVEMENTS_LATEST_FIRST)
        .param("fundUnitsAccount", FUND_UNITS_OUTSTANDING.getAccountName(TKF100))
        .param("subscriptionsAccount", SUBSCRIPTIONS.name())
        .param("redemptionsAccount", REDEMPTIONS.name())
        .query(DailyUnitMovement.class)
        .list()
        .stream()
        .map(Objects::requireNonNull)
        .toList();
  }
}
