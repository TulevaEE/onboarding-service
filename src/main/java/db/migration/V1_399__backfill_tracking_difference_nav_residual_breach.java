package db.migration;

import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;
import org.flywaydb.core.api.migration.BaseJavaMigration;
import org.flywaydb.core.api.migration.Context;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public class V1_399__backfill_tracking_difference_nav_residual_breach extends BaseJavaMigration {

  private static final Logger log =
      LoggerFactory.getLogger(V1_399__backfill_tracking_difference_nav_residual_breach.class);

  private static final String POSTGRESQL = "PostgreSQL";

  private static final String COPY_THE_EVALUATED_VERDICT_FROM_THE_RESULT =
      """
      UPDATE investment_tracking_difference_event
         SET nav_residual_breach = (result ->> 'navResidualBreach')::boolean
       WHERE result ->> 'navResidualEvaluated' = 'true'
         AND nav_residual_breach IS NULL
      """;

  @Override
  public void migrate(Context context) throws Exception {
    Connection connection = context.getConnection();
    if (!POSTGRESQL.equals(connection.getMetaData().getDatabaseProductName())) {
      return;
    }
    backfill(connection);
  }

  public static void backfill(Connection connection) throws SQLException {
    try (Statement statement = connection.createStatement()) {
      int backfilled = statement.executeUpdate(COPY_THE_EVALUATED_VERDICT_FROM_THE_RESULT);
      log.info("Backfilled the NAV residual verdict of TD events: backfilled={}", backfilled);
    }
  }
}
