package db.migration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import ee.tuleva.onboarding.OnboardingServiceApplication;
import java.sql.Connection;
import java.sql.SQLException;
import javax.sql.DataSource;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DataSourceUtils;
import org.springframework.test.context.ContextConfiguration;

@DataJpaTest
@ContextConfiguration(classes = OnboardingServiceApplication.class)
class V1_399BackfillTrackingDifferenceNavResidualBreachTest {

  @Autowired JdbcClient jdbcClient;
  @Autowired DataSource dataSource;

  @BeforeEach
  void onlyOnPostgres() throws SQLException {
    assumeTrue(isPostgres(), "The backfill only runs on PostgreSQL");
  }

  @Test
  void aModelPortfolioRowWhoseNavResidualBreachedGetsTrue() {
    var id =
        givenRowWithoutTheVerdictColumn(
            "MODEL_PORTFOLIO", "{\"navResidualBreach\": true, \"navResidualEvaluated\": true}");

    backfill();

    assertThat(navResidualBreach(id)).isTrue();
  }

  @Test
  void aModelPortfolioRowWhoseNavResidualStayedWithinTheThresholdGetsFalse() {
    var id =
        givenRowWithoutTheVerdictColumn(
            "MODEL_PORTFOLIO", "{\"navResidualBreach\": false, \"navResidualEvaluated\": true}");

    backfill();

    assertThat(navResidualBreach(id)).isFalse();
  }

  @Test
  void aRowWhoseNavResidualWasNeverEvaluatedKeepsNoVerdict() {
    var id =
        givenRowWithoutTheVerdictColumn(
            "BENCHMARK", "{\"navResidualBreach\": false, \"navResidualEvaluated\": false}");

    backfill();

    assertThat(navResidualBreach(id)).isNull();
  }

  @Test
  void aRowWrittenBeforeTheNavResidualWasRecordedKeepsNoVerdict() {
    var id = givenRowWithoutTheVerdictColumn("MODEL_PORTFOLIO", "{\"cashDrag\": 0}");

    backfill();

    assertThat(navResidualBreach(id)).isNull();
  }

  private long givenRowWithoutTheVerdictColumn(String checkType, String result) {
    return jdbcClient
        .sql(
            """
            INSERT INTO investment_tracking_difference_event
              (fund_code, check_date, check_type, tracking_difference, fund_return,
               benchmark_return, result)
            VALUES ('TUK75', DATE '2026-09-15', :checkType, 0.0002, 0.0102, 0.0100,
                    CAST(:result AS jsonb))
            RETURNING id
            """)
        .param("checkType", checkType)
        .param("result", result)
        .query(Long.class)
        .single();
  }

  private @Nullable Boolean navResidualBreach(long id) {
    return jdbcClient
        .sql("SELECT nav_residual_breach FROM investment_tracking_difference_event WHERE id = :id")
        .param("id", id)
        .query((rs, rowNum) -> rs.getObject("nav_residual_breach", Boolean.class))
        .list()
        .getFirst();
  }

  private void backfill() {
    Connection connection = DataSourceUtils.getConnection(dataSource);
    try {
      V1_399__backfill_tracking_difference_nav_residual_breach.backfill(connection);
    } catch (SQLException e) {
      throw new IllegalStateException(e);
    } finally {
      DataSourceUtils.releaseConnection(connection, dataSource);
    }
  }

  private boolean isPostgres() throws SQLException {
    try (var connection = dataSource.getConnection()) {
      return connection.getMetaData().getDatabaseProductName().toLowerCase().contains("postgresql");
    }
  }
}
