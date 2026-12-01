package ee.tuleva.onboarding.testsupport;

import java.io.File;
import java.io.IOException;
import java.io.UncheckedIOException;
import javax.sql.DataSource;
import org.flywaydb.core.Flyway;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;

public final class H2MigrationSnapshot {

  private static final String[] FLYWAY_LOCATIONS = {
    "classpath:/db/migration", "classpath:/db/dev", "classpath:/db/h2"
  };

  private final String url;
  private final File script;

  private H2MigrationSnapshot(String url, File script) {
    this.url = url;
    this.script = script;
  }

  public static H2MigrationSnapshot migratedTo(String databaseName, String version) {
    var snapshot = new H2MigrationSnapshot(urlOf(databaseName), emptyScriptFile(databaseName));
    var dataSource = snapshot.emptyDatabase();
    migrate(dataSource, version);
    new JdbcTemplate(dataSource).execute("SCRIPT TO " + sqlLiteral(snapshot.script));
    drop(dataSource);
    return snapshot;
  }

  public SingleConnectionDataSource restore() {
    var dataSource = emptyDatabase();
    new JdbcTemplate(dataSource).execute("RUNSCRIPT FROM " + sqlLiteral(script));
    return dataSource;
  }

  public static void migrate(DataSource dataSource, String version) {
    Flyway.configure()
        .dataSource(dataSource)
        .locations(FLYWAY_LOCATIONS)
        .baselineOnMigrate(true)
        .target(version)
        .load()
        .migrate();
  }

  public static void drop(SingleConnectionDataSource dataSource) {
    new JdbcTemplate(dataSource).execute("DROP ALL OBJECTS");
    dataSource.destroy();
  }

  private SingleConnectionDataSource emptyDatabase() {
    return new SingleConnectionDataSource(url, "sa", "", true);
  }

  private static String urlOf(String databaseName) {
    return "jdbc:h2:mem:"
        + databaseName
        + ";MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE;DEFAULT_NULL_ORDERING=HIGH"
        + ";NON_KEYWORDS=KEY,VALUE;DB_CLOSE_DELAY=-1";
  }

  private static File emptyScriptFile(String databaseName) {
    try {
      var file = File.createTempFile(databaseName, ".sql");
      file.deleteOnExit();
      return file;
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
  }

  private static String sqlLiteral(File file) {
    return "'" + file.getAbsolutePath().replace("'", "''") + "'";
  }
}
