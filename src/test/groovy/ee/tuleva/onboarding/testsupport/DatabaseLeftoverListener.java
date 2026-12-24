package ee.tuleva.onboarding.testsupport;

import static java.nio.file.StandardOpenOption.APPEND;
import static java.nio.file.StandardOpenOption.CREATE;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import javax.sql.DataSource;
import org.springframework.boot.flyway.autoconfigure.FlywayMigrationInitializer;
import org.springframework.context.ApplicationContext;
import org.springframework.core.Ordered;
import org.springframework.test.context.TestContext;
import org.springframework.test.context.TestExecutionListener;
import tools.jackson.databind.json.JsonMapper;

public class DatabaseLeftoverListener implements TestExecutionListener, Ordered {

  private static final String GRADLE_WORKER = System.getProperty("org.gradle.test.worker");
  private static final Path REPORT =
      Path.of("build/metrics/db-leftovers", "worker-" + GRADLE_WORKER + ".jsonl");
  private static final JsonMapper JSON = JsonMapper.builder().build();
  private static final Map<Database, DatabaseSnapshot> LAST_SEEN = new ConcurrentHashMap<>();
  private static final String BASELINE = DatabaseLeftoverListener.class.getName() + ".baseline";

  @Override
  public int getOrder() {
    return Ordered.HIGHEST_PRECEDENCE;
  }

  @Override
  public void beforeTestClass(TestContext testContext) throws Exception {
    if (GRADLE_WORKER == null) {
      return;
    }
    var context = testContext.getApplicationContext();
    if (context.getBeanNamesForType(DataSource.class, false, false).length == 0
        || !context.getEnvironment().containsProperty("spring.flyway.locations")) {
      return;
    }
    context.getBeansOfType(FlywayMigrationInitializer.class);
    var database = Database.of(context);
    var now = database.snapshot();
    testContext.setAttribute(BASELINE, new Baseline(database, now));
    var lastSeen = LAST_SEEN.put(database, now);
    if (lastSeen != null) {
      reportChangesBetweenClasses(testContext, now.changesSince(lastSeen));
    }
  }

  @Override
  public void afterTestClass(TestContext testContext) throws Exception {
    if (testContext.removeAttribute(BASELINE) instanceof Baseline(var database, var before)) {
      var now = database.snapshot();
      LAST_SEEN.put(database, now);
      var finding = new Finding(testContext.getTestClass().getName(), now.changesSince(before));
      write(finding);
      finding.failOnLeftovers();
    }
  }

  private static void reportChangesBetweenClasses(
      TestContext testContext, List<TableChange> changes) throws IOException {
    if (!changes.isEmpty()) {
      write(
          new Finding("between classes, before " + testContext.getTestClass().getName(), changes));
    }
  }

  private static void write(Finding finding) throws IOException {
    Files.createDirectories(REPORT.getParent());
    Files.writeString(REPORT, JSON.writeValueAsString(finding) + "\n", CREATE, APPEND);
  }

  record Finding(String testClass, List<TableChange> changes) {

    void failOnLeftovers() {
      if (!changes.isEmpty()) {
        throw new AssertionError(
            "Test class changed the database for the classes after it: testClass=%s, changes=%s"
                .formatted(testClass, changes));
      }
    }
  }

  private record Baseline(Database database, DatabaseSnapshot snapshot) {}

  record Database(String url, String username, String password) {

    static Database of(ApplicationContext context) {
      var environment = context.getEnvironment();
      return new Database(
          environment.getRequiredProperty("spring.datasource.url"),
          environment.getRequiredProperty("spring.datasource.username"),
          environment.getRequiredProperty("spring.datasource.password"));
    }

    DatabaseSnapshot snapshot() throws SQLException {
      try (var connection = DriverManager.getConnection(url, username, password)) {
        return DatabaseSnapshot.of(connection);
      }
    }
  }
}
