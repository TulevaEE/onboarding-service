package ee.tuleva.onboarding.investment.officialnav;

import ee.tuleva.onboarding.instrument.OfficialNavSource;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
@RequiredArgsConstructor
class OfficialNavRepository {

  private final JdbcClient jdbcClient;

  Optional<LocalDate> findLatestNavDate(String isin) {
    return jdbcClient
        .sql(
            """
            SELECT nav_date FROM investment_official_nav
            WHERE isin = :isin
            ORDER BY nav_date DESC
            LIMIT 1
            """)
        .param("isin", isin)
        .query(LocalDate.class)
        .optional();
  }

  Optional<OfficialNav> findLatestOnOrBefore(String isin, LocalDate date) {
    return jdbcClient
        .sql(
            """
            SELECT isin, nav_date, nav, currency, source, fetched_at
            FROM investment_official_nav
            WHERE isin = :isin AND nav_date <= :date
            ORDER BY nav_date DESC
            LIMIT 1
            """)
        .param("isin", isin)
        .param("date", date)
        .query((row, rowNum) -> officialNav(row))
        .optional();
  }

  boolean insertIfAbsent(OfficialNav nav) {
    return jdbcClient
            .sql(
                """
                INSERT INTO investment_official_nav
                    (isin, nav_date, nav, currency, source, fetched_at)
                VALUES (:isin, :navDate, :nav, :currency, :source, :fetchedAt)
                ON CONFLICT DO NOTHING
                """)
            .param("isin", nav.isin())
            .param("navDate", nav.navDate())
            .param("nav", nav.nav())
            .param("currency", nav.currency())
            .param("source", nav.source().name())
            .param("fetchedAt", Timestamp.from(nav.fetchedAt()))
            .update()
        > 0;
  }

  private static OfficialNav officialNav(ResultSet row) throws SQLException {
    return new OfficialNav(
        row.getString("isin"),
        row.getObject("nav_date", LocalDate.class),
        row.getBigDecimal("nav"),
        row.getString("currency"),
        OfficialNavSource.valueOf(row.getString("source")),
        row.getObject("fetched_at", OffsetDateTime.class).toInstant());
  }
}
