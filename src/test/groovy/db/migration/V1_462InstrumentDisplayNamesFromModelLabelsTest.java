package db.migration;

import static java.util.Map.entry;
import static java.util.function.Function.identity;
import static java.util.stream.Collectors.toMap;
import static org.assertj.core.api.Assertions.assertThat;

import ee.tuleva.onboarding.testsupport.H2MigrationSnapshot;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;

class V1_462InstrumentDisplayNamesFromModelLabelsTest {

  private static final String JUST_BEFORE_THE_NAMES = "1.461?";
  private static final String THE_NAMES = "1.462";

  private static final Map<String, String> MODEL_LABELS_BY_ISIN =
      Map.ofEntries(
          entry("IE0005032192", "iShares Euro Credit Bond Index Fund (IE)"),
          entry("IE000F60HVH9", "Amundi MSCI USA Screened UCITS ETF Acc"),
          entry("IE0031080751", "iShares Euro Government Bond Index Fund (IE)"),
          entry("IE00BJZ2DC62", "Xtrackers MSCI USA Screened UCITS ETF 1C"),
          entry("LU0826455353", "iShares Euro Aggregate Bond Index Fund (LU)"),
          entry("LU0839970364", "iShares Global Government Bond Index Fund (LU)"));

  private static H2MigrationSnapshot justBeforeTheNames;

  private SingleConnectionDataSource dataSource;
  private JdbcClient jdbcClient;

  @BeforeAll
  static void migrateOnceUpToJustBeforeTheNames() {
    justBeforeTheNames =
        H2MigrationSnapshot.migratedTo("displaynamesfrommodellabels", JUST_BEFORE_THE_NAMES);
  }

  @BeforeEach
  void restoreTheDatabaseAsItWasJustBeforeTheNames() {
    dataSource = justBeforeTheNames.restore();
    jdbcClient = JdbcClient.create(dataSource);
  }

  @AfterEach
  void dropTheDatabase() {
    H2MigrationSnapshot.drop(dataSource);
  }

  @Test
  void theSixInstrumentsTakeTheNameTheModelPortfolioLabelsThemWith() {
    migrateTo(THE_NAMES);

    assertThat(displayNamesOf(MODEL_LABELS_BY_ISIN)).isEqualTo(MODEL_LABELS_BY_ISIN);
  }

  @Test
  void aDisplayNameChangedByHandSinceTheSeedIsLeftAsItIs() {
    setDisplayName("IE00BJZ2DC62", "Xtrackers MSCI USA Screened, renamed by hand");

    migrateTo(THE_NAMES);

    assertThat(displayNameOf("IE00BJZ2DC62"))
        .isEqualTo("Xtrackers MSCI USA Screened, renamed by hand");
  }

  @Test
  void everyOtherInstrumentKeepsItsDisplayName() {
    var othersBefore = displayNamesOfInstrumentsOtherThanTheSix();

    migrateTo(THE_NAMES);

    assertThat(displayNamesOfInstrumentsOtherThanTheSix()).isNotEmpty().isEqualTo(othersBefore);
  }

  private Map<String, String> displayNamesOf(Map<String, String> byIsin) {
    return byIsin.keySet().stream().collect(toMap(identity(), this::displayNameOf));
  }

  private Map<String, String> displayNamesOfInstrumentsOtherThanTheSix() {
    return jdbcClient
        .sql("SELECT isin, display_name FROM instrument_reference WHERE isin NOT IN (:isins)")
        .param("isins", MODEL_LABELS_BY_ISIN.keySet())
        .query((rs, rowNum) -> entry(rs.getString("isin"), rs.getString("display_name")))
        .list()
        .stream()
        .collect(toMap(Map.Entry::getKey, Map.Entry::getValue));
  }

  private String displayNameOf(String isin) {
    return jdbcClient
        .sql("SELECT display_name FROM instrument_reference WHERE isin = :isin")
        .param("isin", isin)
        .query(String.class)
        .single();
  }

  private void setDisplayName(String isin, String displayName) {
    jdbcClient
        .sql("UPDATE instrument_reference SET display_name = :displayName WHERE isin = :isin")
        .param("displayName", displayName)
        .param("isin", isin)
        .update();
  }

  private void migrateTo(String version) {
    H2MigrationSnapshot.migrate(dataSource, version);
  }
}
