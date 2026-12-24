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

class V1_461InstrumentReferenceFullBloombergTickersTest {

  private static final String JUST_BEFORE_THE_FULL_TICKERS = "1.460?";
  private static final String THE_FULL_TICKERS = "1.461";

  private static final Map<String, String> FULL_TICKERS_BY_ISIN =
      Map.ofEntries(
          entry("IE000F60HVH9", "USAS FP"),
          entry("IE000I9HGDZ3", "XWSC GY"),
          entry("IE000O58J820", "V3YA GY"),
          entry("IE000QWCYQT0", "WLSC FP"),
          entry("IE00BJZ2DC62", "XRSM GY"),
          entry("IE00BMDBMY19", "ESGM GY"),
          entry("LU0476289540", "D5BH GY"),
          entry("LU1291099718", "EEUX GY"),
          entry("LU1291102447", "EJAP GY"),
          entry("LU1291106356", "PAC GY"));

  private static H2MigrationSnapshot justBeforeTheFullTickers;

  private SingleConnectionDataSource dataSource;
  private JdbcClient jdbcClient;

  @BeforeAll
  static void migrateOnceUpToJustBeforeTheFullTickers() {
    justBeforeTheFullTickers =
        H2MigrationSnapshot.migratedTo("fullbloombergtickers", JUST_BEFORE_THE_FULL_TICKERS);
  }

  @BeforeEach
  void restoreTheDatabaseAsItWasJustBeforeTheFullTickers() {
    dataSource = justBeforeTheFullTickers.restore();
    jdbcClient = JdbcClient.create(dataSource);
  }

  @AfterEach
  void dropTheDatabase() {
    H2MigrationSnapshot.drop(dataSource);
  }

  @Test
  void theSeededShortTickersGetTheExchangeCodeTheModelPortfolioUses() {
    migrateTo(THE_FULL_TICKERS);

    assertThat(tickersOf(FULL_TICKERS_BY_ISIN)).isEqualTo(FULL_TICKERS_BY_ISIN);
  }

  @Test
  void aTickerChangedSinceTheSeedIsLeftAsItIs() {
    setTicker("LU1291102447", "EJAP XX");

    migrateTo(THE_FULL_TICKERS);

    assertThat(tickerOf("LU1291102447")).isEqualTo("EJAP XX");
  }

  @Test
  void everyOtherInstrumentKeepsItsTicker() {
    var othersBefore = tickersOfInstrumentsOtherThanTheTen();

    migrateTo(THE_FULL_TICKERS);

    assertThat(tickersOfInstrumentsOtherThanTheTen()).isNotEmpty().isEqualTo(othersBefore);
  }

  private Map<String, String> tickersOf(Map<String, String> byIsin) {
    return byIsin.keySet().stream().collect(toMap(identity(), this::tickerOf));
  }

  private Map<String, String> tickersOfInstrumentsOtherThanTheTen() {
    return jdbcClient
        .sql(
            "SELECT isin, bloomberg_ticker FROM instrument_reference"
                + " WHERE bloomberg_ticker IS NOT NULL AND isin NOT IN (:isins)")
        .param("isins", FULL_TICKERS_BY_ISIN.keySet())
        .query((rs, rowNum) -> entry(rs.getString("isin"), rs.getString("bloomberg_ticker")))
        .list()
        .stream()
        .collect(toMap(Map.Entry::getKey, Map.Entry::getValue));
  }

  private String tickerOf(String isin) {
    return jdbcClient
        .sql("SELECT bloomberg_ticker FROM instrument_reference WHERE isin = :isin")
        .param("isin", isin)
        .query(String.class)
        .single();
  }

  private void setTicker(String isin, String ticker) {
    jdbcClient
        .sql("UPDATE instrument_reference SET bloomberg_ticker = :ticker WHERE isin = :isin")
        .param("ticker", ticker)
        .param("isin", isin)
        .update();
  }

  private void migrateTo(String version) {
    H2MigrationSnapshot.migrate(dataSource, version);
  }
}
