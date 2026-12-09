package ee.tuleva.onboarding.investment.transaction;

import static ee.tuleva.onboarding.investment.transaction.InstrumentType.FUND;
import static ee.tuleva.onboarding.investment.transaction.LimitStatus.OK;
import static ee.tuleva.onboarding.investment.transaction.OrderVenue.SEB;
import static ee.tuleva.onboarding.investment.transaction.TradePrepPricingFixture.noResolvedPrices;
import static ee.tuleva.onboarding.investment.transaction.TransactionType.BUY;
import static ee.tuleva.onboarding.tulevafund.TulevaFund.TUK00;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.Mockito.mock;

import ee.tuleva.onboarding.comparisons.fundvalue.PositionPriceResolver;
import ee.tuleva.onboarding.instrument.InstrumentReferenceService;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Set;
import javax.sql.DataSource;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.context.annotation.Import;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DataSourceUtils;
import org.springframework.jdbc.datasource.init.ScriptUtils;

@DataJpaTest
@Import(TransactionParameterLoader.class)
class Tuk00ModelInstrumentTypeIT {

  private static final String MIGRATION_SCRIPT =
      "db/migration/V1_447__type_tuk00_model_instruments_as_seb_index_funds.sql";

  private static final String EURO_CREDIT_BOND_INDEX_FUND = "IE0005032192";
  private static final String EURO_GOVERNMENT_BOND_INDEX_FUND = "IE0031080751";
  private static final String EURO_AGGREGATE_BOND_INDEX_FUND = "LU0826455353";
  private static final String GLOBAL_GOVERNMENT_BOND_INDEX_FUND = "LU0839970364";
  private static final List<String> TUK00_MODEL_ISINS =
      List.of(
          EURO_CREDIT_BOND_INDEX_FUND,
          EURO_GOVERNMENT_BOND_INDEX_FUND,
          EURO_AGGREGATE_BOND_INDEX_FUND,
          GLOBAL_GOVERNMENT_BOND_INDEX_FUND);
  private static final String AN_ISIN_THE_MIGRATION_DOES_NOT_NAME = "ZZ0000000001";

  private static final LocalDate FIRST_MODEL_VERSION = LocalDate.of(2025, 6, 30);
  private static final LocalDate ADOPTED_MODEL_VERSION = LocalDate.of(2026, 3, 27);
  private static final LocalDate TRADE_DAY = LocalDate.of(2026, 12, 9);
  private static final Instant CREATED_AT = Instant.parse("2026-12-09T10:00:00Z");

  @Autowired DataSource dataSource;
  @Autowired TransactionParameterLoader parameterLoader;

  private JdbcClient jdbcClient;

  @BeforeEach
  void setUp() {
    jdbcClient = JdbcClient.create(dataSource);
  }

  @Test
  void tuk00BuysAreSebIndexFundOrdersOnceTheModelRowsNameTheirTypeAndVenue() {
    givenTheTuk00ModelAsProductionStoresIt();
    givenAFundLimit();

    runTheMigration();

    var orders = buyEveryModelInstrument(parameterLoader.load(TUK00, TRADE_DAY));
    assertThat(orders)
        .extracting(
            TransactionOrder::getInstrumentIsin,
            TransactionOrder::getInstrumentType,
            TransactionOrder::getOrderVenue)
        .containsExactlyInAnyOrder(
            tuple(EURO_CREDIT_BOND_INDEX_FUND, FUND, SEB),
            tuple(EURO_GOVERNMENT_BOND_INDEX_FUND, FUND, SEB),
            tuple(EURO_AGGREGATE_BOND_INDEX_FUND, FUND, SEB),
            tuple(GLOBAL_GOVERNMENT_BOND_INDEX_FUND, FUND, SEB));
  }

  @Test
  void everyTuk00ModelVersionIsTypedSoAnEarlierTradeDayReadsTheSameInstrumentsAsFunds() {
    givenTheTuk00ModelAsProductionStoresIt();

    runTheMigration();

    assertThat(typeAndVenueOf("TUK00", FIRST_MODEL_VERSION))
        .containsOnly(new TypeAndVenue("FUND", "SEB"))
        .hasSize(TUK00_MODEL_ISINS.size());
    assertThat(typeAndVenueOf("TUK00", ADOPTED_MODEL_VERSION))
        .containsOnly(new TypeAndVenue("FUND", "SEB"))
        .hasSize(TUK00_MODEL_ISINS.size());
  }

  @Test
  void rowsOfOtherFundsAndTuk00RowsTheMigrationDoesNotNameKeepTheirTypeAndVenue() {
    givenModelRow("TUK75", FIRST_MODEL_VERSION, EURO_CREDIT_BOND_INDEX_FUND, "1.00000000");
    givenModelRow("TUK00", ADOPTED_MODEL_VERSION, AN_ISIN_THE_MIGRATION_DOES_NOT_NAME, "1.0");

    runTheMigration();

    assertThat(typeAndVenueOf("TUK75", FIRST_MODEL_VERSION))
        .containsExactly(new TypeAndVenue(null, null));
    assertThat(typeAndVenueOf("TUK00", ADOPTED_MODEL_VERSION))
        .containsExactly(new TypeAndVenue(null, null));
  }

  @Test
  void aNamedTuk00RowThatAlreadyHasATypeOrAVenueKeepsWhatItHas() {
    givenModelRow("TUK00", FIRST_MODEL_VERSION, EURO_CREDIT_BOND_INDEX_FUND, "0.5");
    givenModelRow("TUK00", FIRST_MODEL_VERSION, EURO_GOVERNMENT_BOND_INDEX_FUND, "0.5");
    jdbcClient
        .sql(
            "UPDATE investment_model_portfolio_allocation SET instrument_type = 'ETF'"
                + " WHERE isin = :isin")
        .param("isin", EURO_CREDIT_BOND_INDEX_FUND)
        .update();
    jdbcClient
        .sql(
            "UPDATE investment_model_portfolio_allocation SET order_venue = 'FT'"
                + " WHERE isin = :isin")
        .param("isin", EURO_GOVERNMENT_BOND_INDEX_FUND)
        .update();

    runTheMigration();

    assertThat(typeAndVenueOf("TUK00", FIRST_MODEL_VERSION))
        .containsExactlyInAnyOrder(new TypeAndVenue("ETF", null), new TypeAndVenue(null, "FT"));
  }

  private List<TransactionOrder> buyEveryModelInstrument(TransactionParameters parameters) {
    var input =
        FundTransactionInput.builder()
            .fund(TUK00)
            .positions(List.of())
            .sellableUnits(Map.of())
            .modelWeights(parameters.modelWeights())
            .grossPortfolioValue(new BigDecimal("1000000"))
            .cashBuffer(parameters.cashBuffer())
            .liabilities(BigDecimal.ZERO)
            .freeCash(new BigDecimal("100000"))
            .minTransactionThreshold(parameters.minTransaction())
            .positionLimits(Map.of())
            .fastSellIsins(Set.of())
            .instrumentTypes(parameters.instrumentTypes())
            .orderVenues(parameters.orderVenues())
            .build();
    var trades =
        TUK00_MODEL_ISINS.stream()
            .map(
                isin ->
                    new TradeCalculation(isin, new BigDecimal("25000"), new BigDecimal("0.25"), OK))
            .toList();
    var result =
        new FundCalculationResult(
            TUK00, TransactionMode.BUY, input, trades, BigDecimal.ZERO, null, List.of());
    var batch = TransactionBatch.builder().fund(TUK00).createdBy("system").build();
    var orders =
        new TransactionOrderFactory(
                mock(PositionPriceResolver.class),
                new OrderRouter(mock(InstrumentReferenceService.class)))
            .createOrders(batch, result, TRADE_DAY, CREATED_AT, noResolvedPrices())
            .orders();
    assertThat(orders).extracting(TransactionOrder::getTransactionType).containsOnly(BUY);
    return orders;
  }

  private void givenTheTuk00ModelAsProductionStoresIt() {
    for (var version : List.of(FIRST_MODEL_VERSION, ADOPTED_MODEL_VERSION)) {
      TUK00_MODEL_ISINS.forEach(isin -> givenModelRow("TUK00", version, isin, "0.25000000"));
    }
  }

  private void givenModelRow(String fundCode, LocalDate version, String isin, String weight) {
    jdbcClient
        .sql(
            """
            INSERT INTO investment_model_portfolio_allocation
              (effective_date, fund_code, isin, weight, provider)
            VALUES (:version, :fundCode, :isin, :weight, 'ISHARES')
            """)
        .param("version", version)
        .param("fundCode", fundCode)
        .param("isin", isin)
        .param("weight", new BigDecimal(weight))
        .update();
  }

  private void givenAFundLimit() {
    jdbcClient
        .sql(
            """
            INSERT INTO investment_fund_limit
              (effective_date, fund_code, reserve_soft, reserve_hard, min_transaction)
            VALUES (:version, 'TUK00', 50000, 20000, 5000)
            """)
        .param("version", ADOPTED_MODEL_VERSION)
        .update();
  }

  private void runTheMigration() {
    ScriptUtils.executeSqlScript(
        DataSourceUtils.getConnection(dataSource), new ClassPathResource(MIGRATION_SCRIPT));
  }

  private List<TypeAndVenue> typeAndVenueOf(String fundCode, LocalDate version) {
    return jdbcClient
        .sql(
            """
            SELECT instrument_type, order_venue FROM investment_model_portfolio_allocation
            WHERE fund_code = :fundCode AND effective_date = :version
            """)
        .param("fundCode", fundCode)
        .param("version", version)
        .query(TypeAndVenue.class)
        .list();
  }

  private record TypeAndVenue(@Nullable String instrumentType, @Nullable String orderVenue) {}
}
