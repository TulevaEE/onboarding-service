package ee.tuleva.onboarding.testsupport;

import static java.util.Collections.nCopies;
import static java.util.Comparator.comparing;

import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.TreeSet;

final class DatabaseSnapshot {

  private static final int QUERY_TIMEOUT_SECONDS = 10;

  private static final Map<String, String> TABLES_BY_PRODUCT =
      Map.of(
          "PostgreSQL",
          """
          SELECT n.nspname AS table_schema, c.relname AS table_name,
                 string_agg(a.attname || ' ' || format_type(a.atttypid, a.atttypmod), ', '
                            ORDER BY a.attnum) AS table_columns,
                 pg_relation_size(c.oid) = 0 AS has_never_held_a_row
          FROM pg_class c
          JOIN pg_namespace n ON n.oid = c.relnamespace
          JOIN pg_attribute a ON a.attrelid = c.oid AND a.attnum > 0 AND NOT a.attisdropped
          WHERE c.relkind IN ('r', 'm')
            AND n.nspname <> 'information_schema' AND n.nspname NOT LIKE 'pg\\_%'
          GROUP BY n.nspname, c.relname, c.oid
          """,
          "H2",
          """
          SELECT c.table_schema, c.table_name,
                 listagg(c.column_name || ' ' || c.data_type, ', ')
                   WITHIN GROUP (ORDER BY c.ordinal_position) AS table_columns,
                 false AS has_never_held_a_row
          FROM information_schema.columns c
          JOIN information_schema.tables t
            ON t.table_schema = c.table_schema AND t.table_name = c.table_name
          WHERE t.table_type = 'BASE TABLE'
            AND lower(c.table_schema) NOT IN ('information_schema', 'pg_catalog')
          GROUP BY c.table_schema, c.table_name
          """);

  private final Map<String, Map<List<String>, Integer>> contentsByTable;

  private DatabaseSnapshot(Map<String, Map<List<String>, Integer>> contentsByTable) {
    this.contentsByTable = contentsByTable;
  }

  static DatabaseSnapshot of(Connection connection) throws SQLException {
    var contentsByTable = new TreeMap<String, Map<List<String>, Integer>>();
    try (var statement = connection.createStatement()) {
      statement.setQueryTimeout(QUERY_TIMEOUT_SECONDS);
      for (Table table : tables(statement)) {
        contentsByTable.put(table.fullName(), contents(statement, table));
      }
    }
    return new DatabaseSnapshot(contentsByTable);
  }

  List<TableChange> changesSince(DatabaseSnapshot earlier) {
    var tables = new TreeSet<>(contentsByTable.keySet());
    tables.addAll(earlier.contentsByTable.keySet());
    return tables.stream()
        .map(
            table ->
                new TableChange(
                    table,
                    surplus(contentsOf(table), earlier.contentsOf(table)),
                    surplus(earlier.contentsOf(table), contentsOf(table))))
        .filter(TableChange::isLeftover)
        .toList();
  }

  private Map<List<String>, Integer> contentsOf(String table) {
    return contentsByTable.getOrDefault(table, Map.of());
  }

  private static List<List<String>> surplus(
      Map<List<String>, Integer> rows, Map<List<String>, Integer> others) {
    return rows.entrySet().stream()
        .flatMap(row -> nCopies(surplusCopies(row, others), row.getKey()).stream())
        .sorted(comparing(List::toString))
        .toList();
  }

  private static int surplusCopies(
      Map.Entry<List<String>, Integer> row, Map<List<String>, Integer> others) {
    return Math.max(0, row.getValue() - others.getOrDefault(row.getKey(), 0));
  }

  private static List<Table> tables(Statement statement) throws SQLException {
    var tables = new ArrayList<Table>();
    var product = statement.getConnection().getMetaData().getDatabaseProductName();
    try (var found = statement.executeQuery(TABLES_BY_PRODUCT.get(product))) {
      while (found.next()) {
        tables.add(
            new Table(
                found.getString("table_schema"),
                found.getString("table_name"),
                found.getString("table_columns"),
                found.getBoolean("has_never_held_a_row")));
      }
    }
    return tables;
  }

  private static Map<List<String>, Integer> contents(Statement statement, Table table)
      throws SQLException {
    var contents = new HashMap<List<String>, Integer>();
    contents.put(List.of("columns", table.columns()), 1);
    if (table.hasNeverHeldARow()) {
      return contents;
    }
    try (var rows = statement.executeQuery("SELECT * FROM " + table.quotedName())) {
      while (rows.next()) {
        contents.merge(row(rows), 1, Integer::sum);
      }
    }
    return contents;
  }

  private static List<String> row(ResultSet rows) throws SQLException {
    var values = new ArrayList<String>();
    for (int i = 1; i <= rows.getMetaData().getColumnCount(); i++) {
      values.add(rows.getString(i));
    }
    return values;
  }

  private record Table(String schema, String name, String columns, boolean hasNeverHeldARow) {

    String fullName() {
      return schema + "." + name;
    }

    String quotedName() {
      return "\"%s\".\"%s\"".formatted(schema, name);
    }
  }
}
