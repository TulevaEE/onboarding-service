package ee.tuleva.onboarding.instrument;

import static ee.tuleva.onboarding.instrument.OfficialNavSource.AMUNDI;
import static ee.tuleva.onboarding.instrument.OfficialNavSource.BNP_PARIBAS;
import static ee.tuleva.onboarding.instrument.OfficialNavSource.DWS;
import static ee.tuleva.onboarding.instrument.OfficialNavSource.INVESCO;
import static ee.tuleva.onboarding.instrument.OfficialNavSource.VANGUARD;
import static java.util.Arrays.stream;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;

import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.jdbc.test.autoconfigure.JdbcTest;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.annotation.Transactional;

@JdbcTest
@Transactional
class InstrumentReferenceRulesTest {

  private static final List<String> INSTRUMENT_TYPES = List.of("ETF", "FUND");
  private static final List<String> ASSET_CLASSES = List.of("equity", "bond");

  @Autowired private JdbcClient jdbcClient;

  @Test
  void everyInstrumentTypeIsOneWeKnow() {
    var types =
        jdbcClient
            .sql("SELECT DISTINCT instrument_type FROM instrument_reference")
            .query(String.class)
            .list();

    assertThat(types).allSatisfy(type -> assertThat(type).isIn(INSTRUMENT_TYPES));
  }

  @Test
  void everyAssetClassIsOneWeKnow() {
    var assetClasses =
        jdbcClient
            .sql("SELECT DISTINCT asset_class FROM instrument_reference")
            .query(String.class)
            .list();

    assertThat(assetClasses).allSatisfy(assetClass -> assertThat(assetClass).isIn(ASSET_CLASSES));
  }

  @Test
  void everyBenchmarkProxyNamesExactlyOneIndexTarget() {
    var contradictions =
        jdbcClient
            .sql(
                """
                SELECT benchmark_category FROM benchmark_category_proxy
                WHERE (index_proxy_isin IS NULL AND index_series_key IS NULL)
                   OR (index_proxy_isin IS NOT NULL AND index_series_key IS NOT NULL)
                """)
            .query(String.class)
            .list();

    assertThat(contradictions).isEmpty();
  }

  @Test
  void everyBenchmarkCategoryOnAnInstrumentHasAProxy() {
    var orphans =
        jdbcClient
            .sql(
                """
                SELECT ir.isin FROM instrument_reference ir
                WHERE ir.benchmark_category IS NOT NULL
                  AND NOT EXISTS (SELECT 1 FROM benchmark_category_proxy p
                                  WHERE p.benchmark_category = ir.benchmark_category)
                """)
            .query(String.class)
            .list();

    assertThat(orphans).isEmpty();
  }

  @Test
  void everyOfficialNavSourceIsOneWeFetch() {
    var sources =
        jdbcClient
            .sql(
                "SELECT DISTINCT official_nav_source FROM instrument_reference"
                    + " WHERE official_nav_source IS NOT NULL")
            .query(String.class)
            .list();

    assertThat(sources)
        .isNotEmpty()
        .allSatisfy(
            source ->
                assertThat(source)
                    .isIn(stream(OfficialNavSource.values()).map(Enum::name).toList()));
  }

  @Test
  void everyInstrumentWithAnOfficialNavSourceNamesTheCurrencyOfItsNav() {
    var halfConfigured =
        jdbcClient
            .sql(
                """
                SELECT isin FROM instrument_reference
                WHERE (official_nav_source IS NULL AND official_nav_currency IS NOT NULL)
                   OR (official_nav_source IS NOT NULL AND official_nav_currency IS NULL)
                """)
            .query(String.class)
            .list();

    assertThat(halfConfigured).isEmpty();
  }

  @Test
  void everyOfficialNavIsInEuroOrInDollarsBecauseOnlyTheDollarHasALondonFixingToConvertIt() {
    var otherCurrencies =
        jdbcClient
            .sql(
                "SELECT isin FROM instrument_reference"
                    + " WHERE official_nav_currency IS NOT NULL"
                    + " AND official_nav_currency NOT IN ('EUR', 'USD')")
            .query(String.class)
            .list();

    assertThat(otherCurrencies).isEmpty();
  }

  @Test
  void everyVanguardOfficialNavSourceNamesTheFundIdItsNavsAreListedUnder() {
    var withoutFundId =
        jdbcClient
            .sql(
                "SELECT isin FROM instrument_reference"
                    + " WHERE official_nav_source = 'VANGUARD' AND official_nav_source_id IS NULL")
            .query(String.class)
            .list();

    assertThat(withoutFundId).isEmpty();
  }

  @Test
  void theModelEtfsReadTheirOfficialNavFromTheirIssuerInTheCurrencyItPublishes() {
    var feeds =
        jdbcClient
            .sql(
                """
                SELECT isin, official_nav_source, official_nav_source_id, official_nav_currency
                FROM instrument_reference
                WHERE official_nav_source IS NOT NULL
                """)
            .query(
                (row, rowNum) ->
                    new OfficialNavFeed(
                        row.getString("isin"),
                        OfficialNavSource.valueOf(row.getString("official_nav_source")),
                        row.getString("official_nav_source_id"),
                        row.getString("official_nav_currency")))
            .list();

    assertThat(feeds)
        .containsExactlyInAnyOrder(
            new OfficialNavFeed("LU1291099718", BNP_PARIBAS, null, "EUR"),
            new OfficialNavFeed("LU1291102447", BNP_PARIBAS, null, "EUR"),
            new OfficialNavFeed("LU1291106356", BNP_PARIBAS, null, "EUR"),
            new OfficialNavFeed("IE00BJZ2DC62", DWS, null, "USD"),
            new OfficialNavFeed("LU0476289540", DWS, null, "USD"),
            new OfficialNavFeed("IE000I9HGDZ3", DWS, null, "USD"),
            new OfficialNavFeed("IE000QWCYQT0", AMUNDI, null, "USD"),
            new OfficialNavFeed("IE000F60HVH9", AMUNDI, null, "USD"),
            new OfficialNavFeed("IE00BMDBMY19", INVESCO, null, "USD"),
            new OfficialNavFeed("IE000O58J820", VANGUARD, "E040", "USD"));
  }

  @Test
  void anExistingInstrumentCanBeUpdated() {
    assertThatCode(
            () ->
                jdbcClient
                    .sql(
                        "UPDATE instrument_reference SET seb_position_name = :name WHERE isin = :isin")
                    .param("name", "Renamed in a console")
                    .param("isin", "IE00BFG1TM61")
                    .update())
        .doesNotThrowAnyException();
  }
}
