package ee.tuleva.onboarding.testsupport;

import static java.util.Arrays.asList;
import static org.assertj.core.api.Assertions.assertThat;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class DatabaseSnapshotTest {

  private static final String URL =
      "jdbc:h2:mem:databasesnapshot;MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE";

  private Connection tests;
  private Connection observer;

  @BeforeEach
  void aTableWithOneRow() throws SQLException {
    tests = DriverManager.getConnection(URL, "sa", "");
    observer = DriverManager.getConnection(URL, "sa", "");
    execute("CREATE TABLE payment (id int, status text)");
    execute("INSERT INTO payment VALUES (1, 'SENT')");
  }

  @AfterEach
  void closeTheDatabase() throws SQLException {
    observer.close();
    tests.close();
  }

  @Test
  void aCommittedRowIsLeftBehind() throws SQLException {
    assertThat(changesAfter("INSERT INTO payment VALUES (2, 'SENT')"))
        .containsExactly(
            new TableChange("public.payment", List.of(List.of("2", "SENT")), List.of()));
  }

  @Test
  void aSecondIdenticalRowIsLeftBehind() throws SQLException {
    assertThat(changesAfter("INSERT INTO payment VALUES (1, 'SENT')"))
        .containsExactly(
            new TableChange("public.payment", List.of(List.of("1", "SENT")), List.of()));
  }

  @Test
  void aDeletedRowIsMissed() throws SQLException {
    assertThat(changesAfter("DELETE FROM payment"))
        .containsExactly(
            new TableChange("public.payment", List.of(), List.of(List.of("1", "SENT"))));
  }

  @Test
  void anEditedRowIsOneRemovedAndOneAdded() throws SQLException {
    assertThat(changesAfter("UPDATE payment SET status = 'FAILED'"))
        .containsExactly(
            new TableChange(
                "public.payment", List.of(List.of("1", "FAILED")), List.of(List.of("1", "SENT"))));
  }

  @Test
  void aNewEmptyTableIsLeftBehind() throws SQLException {
    assertThat(changesAfter("CREATE TABLE refund (id int)"))
        .containsExactly(
            new TableChange("public.refund", List.of(List.of("columns", "id integer")), List.of()));
  }

  @Test
  void aNewColumnChangesTheTableAndItsRows() throws SQLException {
    assertThat(changesAfter("ALTER TABLE payment ADD COLUMN amount int"))
        .containsExactly(
            new TableChange(
                "public.payment",
                List.of(
                    asList("1", "SENT", null),
                    List.of("columns", "id integer, status character varying, amount integer")),
                List.of(
                    List.of("1", "SENT"),
                    List.of("columns", "id integer, status character varying"))));
  }

  @Test
  void aMissingValueIsNotTheWordNull() throws SQLException {
    execute("UPDATE payment SET status = NULL");

    assertThat(changesAfter("UPDATE payment SET status = 'null'"))
        .containsExactly(
            new TableChange(
                "public.payment", List.of(List.of("1", "null")), List.of(asList("1", null))));
  }

  @Test
  void aCommaMovedToTheNextColumnIsAChange() throws SQLException {
    execute("CREATE TABLE name (first_name text, last_name text)");
    execute("INSERT INTO name VALUES ('a, b', 'c')");

    assertThat(changesAfter("UPDATE name SET first_name = 'a', last_name = 'b, c'"))
        .containsExactly(
            new TableChange(
                "public.name", List.of(List.of("a", "b, c")), List.of(List.of("a, b", "c"))));
  }

  @Test
  void aRolledBackRowLeavesNothingBehind() throws SQLException {
    var before = DatabaseSnapshot.of(observer);
    tests.setAutoCommit(false);
    execute("INSERT INTO payment VALUES (2, 'SENT')");
    tests.rollback();

    assertThat(DatabaseSnapshot.of(observer).changesSince(before)).isEmpty();
  }

  @Test
  void aRowPutBackLeavesNothingBehind() throws SQLException {
    var before = DatabaseSnapshot.of(observer);
    execute("DELETE FROM payment");
    execute("INSERT INTO payment VALUES (1, 'SENT')");

    assertThat(DatabaseSnapshot.of(observer).changesSince(before)).isEmpty();
  }

  private List<TableChange> changesAfter(String sql) throws SQLException {
    var before = DatabaseSnapshot.of(observer);
    execute(sql);
    return DatabaseSnapshot.of(observer).changesSince(before);
  }

  private void execute(String sql) throws SQLException {
    try (var statement = tests.createStatement()) {
      statement.execute(sql);
    }
  }
}
