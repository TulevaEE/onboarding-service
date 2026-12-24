package ee.tuleva.onboarding.investment.kid;

import static ee.tuleva.onboarding.investment.position.AccountType.UNITS;
import static ee.tuleva.onboarding.investment.transaction.InstrumentType.ETF;
import static ee.tuleva.onboarding.investment.transaction.InstrumentType.FUND;
import static ee.tuleva.onboarding.investment.transaction.OrderStatus.EXECUTED;
import static ee.tuleva.onboarding.investment.transaction.OrderStatus.SENT;
import static ee.tuleva.onboarding.investment.transaction.OrderType.MOC;
import static ee.tuleva.onboarding.investment.transaction.OrderType.RISK;
import static ee.tuleva.onboarding.investment.transaction.OrderVenue.FT;
import static ee.tuleva.onboarding.investment.transaction.OrderVenue.SEB;
import static ee.tuleva.onboarding.investment.transaction.TransactionType.BUY;
import static ee.tuleva.onboarding.investment.transaction.TransactionType.SELL;
import static ee.tuleva.onboarding.tulevafund.TulevaFund.TKF100;
import static ee.tuleva.onboarding.tulevafund.TulevaFund.TUK75;
import static java.math.MathContext.DECIMAL64;
import static java.math.RoundingMode.HALF_UP;
import static java.time.ZoneOffset.UTC;
import static java.util.Objects.requireNonNull;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ee.tuleva.onboarding.deadline.PublicHolidays;
import ee.tuleva.onboarding.investment.MarketDataStackConfiguration;
import ee.tuleva.onboarding.investment.SettableClock;
import ee.tuleva.onboarding.investment.calendar.EstonianCalendar;
import ee.tuleva.onboarding.investment.position.FundPosition;
import ee.tuleva.onboarding.investment.position.FundPositionRepository;
import ee.tuleva.onboarding.investment.transaction.InstrumentType;
import ee.tuleva.onboarding.investment.transaction.OrderStatus;
import ee.tuleva.onboarding.investment.transaction.OrderType;
import ee.tuleva.onboarding.investment.transaction.OrderVenue;
import ee.tuleva.onboarding.investment.transaction.TransactionBatch;
import ee.tuleva.onboarding.investment.transaction.TransactionBatchRepository;
import ee.tuleva.onboarding.investment.transaction.TransactionExecution;
import ee.tuleva.onboarding.investment.transaction.TransactionExecutionRepository;
import ee.tuleva.onboarding.investment.transaction.TransactionOrder;
import ee.tuleva.onboarding.investment.transaction.TransactionOrderRepository;
import ee.tuleva.onboarding.investment.transaction.TransactionType;
import ee.tuleva.onboarding.investment.transaction.ingest.OrderFillsSlice;
import ee.tuleva.onboarding.savings.FundNavQueryService;
import ee.tuleva.onboarding.savings.fund.nav.NavReportRepository;
import ee.tuleva.onboarding.savings.fund.nav.NavReportRow;
import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;

@DataJpaTest
@Import({
  MarketDataStackConfiguration.class,
  OrderFillsSlice.class,
  PublicHolidays.class,
  EstonianCalendar.class,
  FundNavQueryService.class,
  AverageNetAssets.class,
  ArrivalPrices.class,
  RegistryCompleteness.class,
  TradeCostReader.class,
  TransactionCostRepository.class,
  TransactionCostService.class
})
class TransactionCostServiceIT {

  private static final ZoneId TALLINN = ZoneId.of("Europe/Tallinn");
  private static final Instant NOW = Instant.parse("2026-12-03T07:00:00Z");
  private static final LocalDate TODAY = LocalDate.of(2026, 12, 3);
  private static final LocalDate LAUNCH = LocalDate.of(2026, 2, 2);
  private static final LocalDate FIRST_HALF_YEAR_ENDS = LocalDate.of(2026, 8, 1);
  private static final LocalDate END_OF_NOVEMBER = LocalDate.of(2026, 11, 30);
  private static final String ETF_ISIN = "IE000F60HVH9";
  private static final String ETF_CLOSE_KEY = "IE000F60HVH9.XPAR";
  private static final String FUND_ISIN = "IE00BFG1TM61";
  private static final String FUND_NAV_KEY = "IE00BFG1TM61.BLACKROCK";
  private static final LocalDate FIRST_PUBLISHED_NAV = LocalDate.of(2026, 3, 17);
  private static final LocalDate END_OF_MARCH = LocalDate.of(2026, 3, 31);
  private static final LocalDate LAST_DATA_DATE_OF_THE_TESTS = LocalDate.of(2027, 3, 31);

  @Autowired private TransactionCostService service;
  @Autowired private TransactionBatchRepository batchRepository;
  @Autowired private TransactionOrderRepository orderRepository;
  @Autowired private TransactionExecutionRepository executionRepository;
  @Autowired private NavReportRepository navReportRepository;
  @Autowired private FundPositionRepository fundPositionRepository;
  @Autowired private JdbcClient jdbcClient;
  @Autowired private SettableClock clock;
  @Autowired private PublicHolidays publicHolidays;

  @BeforeEach
  void theThirdOfDecember() {
    clock.fixAt(NOW, TALLINN);
  }

  @AfterEach
  void resetTheClock() {
    clock.reset();
  }

  @Test
  void theActualCostsOfAPeriodAddEachTradesGapToItsCloseOrNavAndTheRegistryFees() {
    tradesOfTheYear();

    var stored = service.calculateAndStoreActual(TKF100, LAUNCH, END_OF_NOVEMBER);

    assertThat(stored.kind()).isEqualTo(StoredTransactionCost.Kind.ACTUAL_PERIOD);
    assertThat(stored.kidFigure()).isNull();
    assertThat(stored.period())
        .isEqualTo(
            new PeriodTransactionCost(
                LAUNCH,
                END_OF_NOVEMBER,
                new BigDecimal("30"),
                new BigDecimal("1.50"),
                new BigDecimal("24022"),
                new BigDecimal("3000000")));
    assertThat(stored.trades())
        .extracting(TradeCost::isin)
        .containsExactly(ETF_ISIN, FUND_ISIN, FUND_ISIN, ETF_ISIN);
    assertThat(stored.trades())
        .extracting(TradeCost::implicitCost)
        .usingElementComparator(BigDecimal::compareTo)
        .containsExactly(
            new BigDecimal("20"), new BigDecimal("6"), new BigDecimal("2"), new BigDecimal("2"));
    assertThat(stored.trades())
        .extracting(TradeCost::directFees)
        .usingElementComparator(BigDecimal::compareTo)
        .containsExactly(BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, new BigDecimal("1.50"));
  }

  @Test
  void theKidFigureAveragesTheFirstHalfYearActualWithThirtyMonthsEstimated() {
    tradesOfTheYear();

    var stored = service.calculateAndStoreKidFigure(TKF100, END_OF_NOVEMBER);

    var sinceLaunch =
        new PeriodTransactionCost(
            LAUNCH,
            END_OF_NOVEMBER,
            new BigDecimal("30"),
            new BigDecimal("1.50"),
            new BigDecimal("24022"),
            new BigDecimal("3000000"));
    var largestFundGapOfTheYear = new BigDecimal("2").divide(new BigDecimal("1998"), DECIMAL64);
    var estimate =
        new BigDecimal("20")
            .add(new BigDecimal("10006").multiply(largestFundGapOfTheYear))
            .divide(new BigDecimal("20026"), DECIMAL64);
    assertThat(stored.kind()).isEqualTo(StoredTransactionCost.Kind.KID_FIGURE);
    assertThat(stored.period()).isEqualTo(sinceLaunch);
    assertThat(stored.kidFigure())
        .isEqualTo(
            new KidTransactionCostFigure(
                new PeriodTransactionCost(
                    LAUNCH,
                    FIRST_HALF_YEAR_ENDS,
                    new BigDecimal("26"),
                    BigDecimal.ZERO,
                    new BigDecimal("20026"),
                    new BigDecimal("3000000")),
                sinceLaunch.annualisedTurnover(),
                estimate));
    assertThat(stored.trades()).hasSize(4);
  }

  @Test
  void theDaysBeforeTheFirstPublishedNavAverageInTheUnitsOutstandingTimesTheNavPerUnit() {
    unitsOutstandingEveryWorkingDay(LAUNCH, FIRST_PUBLISHED_NAV.minusDays(1), "6000000", "1.00");
    publishedNavEveryWorkingDay(FIRST_PUBLISHED_NAV, END_OF_MARCH, "10000000");
    trade(ETF, BUY, MOC, FT, LocalDate.of(2026, 3, 2), "1000", "10.02", null, "0");
    closeOf(LocalDate.of(2026, 3, 2), "10.00");

    var stored = service.calculateAndStoreActual(TKF100, LAUNCH, END_OF_MARCH);

    var thirtyWorkingDaysAtSixMillionAndElevenAtTen =
        new BigDecimal("290000000").divide(new BigDecimal("41"), 8, HALF_UP);
    assertThat(stored.period().averageNetAssets())
        .isEqualByComparingTo(thirtyWorkingDaysAtSixMillionAndElevenAtTen);
  }

  @Test
  void refusesAWorkingDayWithNeitherAPublishedNavNorUnitsTimesTheNavPerUnit() {
    unitsOutstandingEveryWorkingDay(LAUNCH, FIRST_PUBLISHED_NAV.minusDays(1), "6000000", "1.00");
    publishedNavEveryWorkingDay(FIRST_PUBLISHED_NAV, END_OF_MARCH, "10000000");
    trade(ETF, BUY, MOC, FT, LocalDate.of(2026, 3, 2), "1000", "10.02", null, "0");
    closeOf(LocalDate.of(2026, 3, 2), "10.00");
    jdbcClient
        .sql("DELETE FROM index_values WHERE key = :key AND date = :date")
        .param("key", TKF100.getIsin())
        .param("date", LocalDate.of(2026, 2, 16))
        .update();

    assertThatThrownBy(() -> service.calculateAndStoreActual(TKF100, LAUNCH, END_OF_MARCH))
        .isInstanceOf(KidCalculationRefusedException.class);
    assertThat(storedCalculations()).isZero();
  }

  @Test
  void refusesAPeriodWithAnEtfTradeWhoseCloseIsMissingAndStoresNothing() {
    tradesOfTheYear();
    trade(ETF, BUY, MOC, FT, LocalDate.of(2026, 11, 2), "100", "10.00", null, "0");

    assertThatThrownBy(() -> service.calculateAndStoreActual(TKF100, LAUNCH, END_OF_NOVEMBER))
        .isInstanceOf(KidCalculationRefusedException.class);
    assertThat(storedCalculations()).isZero();
  }

  @Test
  void refusesAnEtfTradeNotAtTheCloseBecauseItsArrivalPriceIsNotRecorded() {
    tradesOfTheYear();
    trade(ETF, BUY, RISK, SEB, LocalDate.of(2026, 11, 3), "100", "10.00", null, "0");
    closeOf(LocalDate.of(2026, 11, 3), "10.00");

    assertThatThrownBy(() -> service.calculateAndStoreActual(TKF100, LAUNCH, END_OF_NOVEMBER))
        .isInstanceOf(KidCalculationRefusedException.class);
  }

  @Test
  void refusesAKidFigureBeforeTheFirstFullHalfYear() {
    tradesOfTheYear();

    assertThatThrownBy(
            () -> service.calculateAndStoreKidFigure(TKF100, FIRST_HALF_YEAR_ENDS.minusDays(1)))
        .isInstanceOf(KidCalculationRefusedException.class);
  }

  @Test
  void refusesATradeWithoutItsFill() {
    tradesOfTheYear();
    trade(ETF, BUY, MOC, FT, LocalDate.of(2026, 11, 4), "100", null, null, "0");
    closeOf(LocalDate.of(2026, 11, 4), "10.00");

    assertThatThrownBy(() -> service.calculateAndStoreActual(TKF100, LAUNCH, END_OF_NOVEMBER))
        .isInstanceOf(KidCalculationRefusedException.class);
  }

  @Test
  void refusesAPeriodWithoutNetAssetsOnItsWorkingDays() {
    trade(ETF, BUY, MOC, FT, LocalDate.of(2026, 3, 2), "1000", "10.02", null, "0");
    closeOf(LocalDate.of(2026, 3, 2), "10.00");

    assertThatThrownBy(() -> service.calculateAndStoreActual(TKF100, LAUNCH, END_OF_NOVEMBER))
        .isInstanceOf(KidCalculationRefusedException.class);
  }

  @Test
  void refusesAPeriodWithoutTradesAndStoresNothing() {
    publishedNavEveryWorkingDay(LAUNCH, END_OF_NOVEMBER, "1000000");

    assertThatThrownBy(() -> service.calculateAndStoreActual(TKF100, LAUNCH, END_OF_NOVEMBER))
        .isInstanceOf(KidCalculationRefusedException.class);
    assertThat(storedCalculations()).isZero();
  }

  @Test
  void refusesAPublishedNavWithoutNetAssetsRatherThanAveragingItIn() {
    tradesOfTheYear();
    publishedNav(LocalDate.of(2026, 7, 1), "0");

    assertThatThrownBy(() -> service.calculateAndStoreActual(TKF100, LAUNCH, END_OF_NOVEMBER))
        .isInstanceOf(KidCalculationRefusedException.class);
  }

  @Test
  void refusesAFundTradeWithoutThePricingDateOfItsTradeConfirmation() {
    tradesOfTheYear();
    trade(FUND, BUY, MOC, SEB, LocalDate.of(2026, 11, 4), "100", "20.01", null, "0");
    navOf(LocalDate.of(2026, 11, 4), "20.00");

    assertThatThrownBy(() -> service.calculateAndStoreActual(TKF100, LAUNCH, END_OF_NOVEMBER))
        .isInstanceOf(KidCalculationRefusedException.class);
  }

  @Test
  void refusesAnOrderSentInThePeriodWhoseFillIsNotInTheRegistryYet() {
    tradesOfTheYear();
    order(ETF, BUY, MOC, FT, SENT, END_OF_NOVEMBER, "100");

    assertThatThrownBy(() -> service.calculateAndStoreActual(TKF100, LAUNCH, END_OF_NOVEMBER))
        .isInstanceOf(KidCalculationRefusedException.class);
  }

  @Test
  void refusesAnOrderWhoseFillIsOnlyPartlyInTheRegistry() {
    tradesOfTheYear();
    var tradeDate = LocalDate.of(2026, 11, 9);
    var order = order(ETF, BUY, MOC, FT, EXECUTED, tradeDate, "1000");
    fill(order, tradeDate.atTime(17, 35).atZone(TALLINN).toInstant(), "100", "10.05", null, "0");
    closeOf(tradeDate, "10.00");

    assertThatThrownBy(() -> service.calculateAndStoreActual(TKF100, LAUNCH, END_OF_NOVEMBER))
        .isInstanceOf(KidCalculationRefusedException.class);
    assertThat(storedCalculations()).isZero();
  }

  @Test
  void anOrderFilledInTwoPiecesCostsBothPieces() {
    tradesOfTheYear();
    var tradeDate = LocalDate.of(2026, 11, 9);
    var order = order(ETF, BUY, MOC, FT, EXECUTED, tradeDate, "1000");
    fill(order, tradeDate.atTime(17, 35).atZone(TALLINN).toInstant(), "100", "10.05", null, "0");
    fill(order, tradeDate.atTime(17, 36).atZone(TALLINN).toInstant(), "900", "10.05", null, "0");
    closeOf(tradeDate, "10.00");

    var stored = service.calculateAndStoreActual(TKF100, LAUNCH, END_OF_NOVEMBER);

    assertThat(stored.trades()).hasSize(6);
    assertThat(stored.period().implicitCosts()).isEqualByComparingTo("80");
  }

  @Test
  void anOrderSentAfterThePeriodDoesNotHoldItUp() {
    tradesOfTheYear();
    order(ETF, BUY, MOC, FT, SENT, END_OF_NOVEMBER.plusDays(1), "100");

    var stored = service.calculateAndStoreActual(TKF100, LAUNCH, END_OF_NOVEMBER);

    assertThat(stored.trades()).hasSize(4);
  }

  @Test
  void refusesAFillWithoutItsExecutionTimeWhenItsOrderWasSentBeforeThePeriodEnded() {
    tradesOfTheYear();
    var order = order(ETF, BUY, MOC, FT, EXECUTED, LocalDate.of(2026, 11, 5), "100");
    fill(order, null, "100", "10.00", LocalDate.of(2026, 11, 5), "0");

    assertThatThrownBy(() -> service.calculateAndStoreActual(TKF100, LAUNCH, END_OF_NOVEMBER))
        .isInstanceOf(KidCalculationRefusedException.class);
  }

  @Test
  void refusesAFillWithoutAQuantity() {
    tradesOfTheYear();
    var tradeDate = LocalDate.of(2026, 11, 6);
    var order = order(ETF, BUY, MOC, FT, EXECUTED, tradeDate, "100");
    fill(order, tradeDate.atTime(12, 0).atZone(TALLINN).toInstant(), "0", "10.00", tradeDate, "0");
    closeOf(tradeDate, "10.00");

    assertThatThrownBy(() -> service.calculateAndStoreActual(TKF100, LAUNCH, END_OF_NOVEMBER))
        .isInstanceOf(KidCalculationRefusedException.class);
  }

  @Test
  void rejectsAFundWithoutAKid() {
    assertThatThrownBy(() -> service.calculateAndStoreActual(TUK75, LAUNCH, END_OF_NOVEMBER))
        .isInstanceOf(InvalidKidRequestException.class);
  }

  @Test
  void rejectsAPeriodStartingBeforeTheLaunch() {
    assertThatThrownBy(
            () -> service.calculateAndStoreActual(TKF100, LAUNCH.minusDays(1), END_OF_NOVEMBER))
        .isInstanceOf(InvalidKidRequestException.class);
  }

  @Test
  void rejectsAPeriodEndingBeforeItStarts() {
    assertThatThrownBy(
            () -> service.calculateAndStoreActual(TKF100, END_OF_NOVEMBER, FIRST_HALF_YEAR_ENDS))
        .isInstanceOf(InvalidKidRequestException.class);
  }

  @Test
  void aYearAfterTheLaunchTheKidFigureTakesTwoHalfYearsActual() {
    clock.fixAt(Instant.parse("2027-04-02T07:00:00Z"), TALLINN);
    tradesOfTheYear();

    var stored = service.calculateAndStoreKidFigure(TKF100, LocalDate.of(2027, 3, 31));

    var figure = requireNonNull(stored.kidFigure());
    assertThat(figure.actualHalfYears()).isEqualTo(2);
    assertThat(figure.actualPeriod().to()).isEqualTo(LocalDate.of(2027, 2, 1));
    assertThat(figure.estimatedYears()).isEqualByComparingTo("2");
  }

  @Test
  void refusesAKidFigureOnceThreeYearsOfActualCostsExist() {
    clock.fixAt(Instant.parse("2029-03-01T07:00:00Z"), TALLINN);

    assertThatThrownBy(() -> service.calculateAndStoreKidFigure(TKF100, LocalDate.of(2029, 2, 1)))
        .isInstanceOf(KidCalculationRefusedException.class);
  }

  @Test
  void rejectsAPeriodThatHasNotEnded() {
    assertThatThrownBy(() -> service.calculateAndStoreActual(TKF100, LAUNCH, TODAY))
        .isInstanceOf(InvalidKidRequestException.class);
  }

  private void tradesOfTheYear() {
    publishedNavEveryWorkingDay(LAUNCH, LAST_DATA_DATE_OF_THE_TESTS, "3000000");

    trade(ETF, BUY, MOC, FT, LocalDate.of(2026, 3, 2), "1000", "10.02", null, "0");
    closeOf(LocalDate.of(2026, 3, 2), "10.00");

    trade(
        FUND,
        BUY,
        MOC,
        SEB,
        LocalDate.of(2026, 3, 3),
        "500",
        "20.012",
        LocalDate.of(2026, 3, 4),
        "0");
    navOf(LocalDate.of(2026, 3, 4), "20.000");

    trade(
        FUND,
        SELL,
        MOC,
        SEB,
        LocalDate.of(2026, 9, 15),
        "100",
        "19.98",
        LocalDate.of(2026, 9, 16),
        "0");
    navOf(LocalDate.of(2026, 9, 15), "19.00");
    navOf(LocalDate.of(2026, 9, 16), "20.00");

    trade(ETF, SELL, MOC, FT, LocalDate.of(2026, 10, 1), "200", "9.99", null, "1.50");
    closeOf(LocalDate.of(2026, 10, 1), "10.00");
  }

  private void trade(
      InstrumentType instrumentType,
      TransactionType side,
      OrderType orderType,
      OrderVenue venue,
      LocalDate tradeDate,
      String quantity,
      @Nullable String fillPrice,
      @Nullable LocalDate navDate,
      String commission) {
    var order = order(instrumentType, side, orderType, venue, EXECUTED, tradeDate, quantity);
    fill(
        order,
        tradeDate.atTime(12, 0).atZone(TALLINN).toInstant(),
        quantity,
        fillPrice,
        instrumentType == ETF ? tradeDate : navDate,
        commission);
  }

  private TransactionOrder order(
      InstrumentType instrumentType,
      TransactionType side,
      OrderType orderType,
      OrderVenue venue,
      OrderStatus status,
      LocalDate sentOn,
      String quantity) {
    var batch =
        batchRepository.save(TransactionBatch.builder().fund(TKF100).createdBy("test").build());
    return orderRepository.save(
        TransactionOrder.builder()
            .batch(batch)
            .fund(TKF100)
            .instrumentIsin(instrumentType == ETF ? ETF_ISIN : FUND_ISIN)
            .transactionType(side)
            .instrumentType(instrumentType)
            .orderQuantity(new BigDecimal(quantity))
            .orderVenue(venue)
            .orderType(orderType)
            .orderStatus(status)
            .orderTimestamp(sentOn.atTime(10, 0).atZone(TALLINN).toInstant())
            .orderUuid(UUID.randomUUID())
            .build());
  }

  private void fill(
      TransactionOrder order,
      @Nullable Instant executedAt,
      String quantity,
      @Nullable String fillPrice,
      @Nullable LocalDate navDate,
      String commission) {
    executionRepository.save(
        TransactionExecution.builder()
            .orderId(order.getId())
            .brokerTransactionId(UUID.randomUUID().toString())
            .executionTimestamp(executedAt)
            .executedQuantity(new BigDecimal(quantity))
            .unitPrice(fillPrice == null ? null : new BigDecimal(fillPrice))
            .commissionAmount(new BigDecimal(commission))
            .navDate(navDate)
            .source("SEB_OOTEL")
            .reportedDate(requireNonNull(order.getOrderTimestamp()).atZone(TALLINN).toLocalDate())
            .build());
  }

  private void closeOf(LocalDate date, String close) {
    price(ETF_CLOSE_KEY, "EURONEXT", date, close);
  }

  private void navOf(LocalDate date, String nav) {
    price(FUND_NAV_KEY, "BLACKROCK", date, nav);
  }

  private void price(String key, String provider, LocalDate date, String value) {
    jdbcClient
        .sql(
            """
            INSERT INTO index_values (key, date, value, provider, updated_at)
            VALUES (:key, :date, :value, :provider, :updatedAt)
            """)
        .param("key", key)
        .param("date", date)
        .param("value", new BigDecimal(value))
        .param("provider", provider)
        .param("updatedAt", Timestamp.from(NOW))
        .update();
  }

  private void publishedNavEveryWorkingDay(LocalDate from, LocalDate to, String netAssets) {
    navReportRepository.saveAllAndFlush(
        workingDays(from, to).stream().map(day -> publishedNavRow(day, netAssets)).toList());
  }

  private void unitsOutstandingEveryWorkingDay(
      LocalDate from, LocalDate to, String units, String navPerUnit) {
    workingDays(from, to)
        .forEach(
            day -> {
              fundPositionRepository.save(
                  FundPosition.builder()
                      .navDate(day)
                      .fund(TKF100)
                      .accountType(UNITS)
                      .accountName("Total outstanding units:")
                      .accountId(TKF100.getIsin())
                      .quantity(new BigDecimal(units))
                      .build());
              price(TKF100.getIsin(), "MANUAL", day, navPerUnit);
            });
  }

  private List<LocalDate> workingDays(LocalDate from, LocalDate to) {
    return from.datesUntil(to.plusDays(1)).filter(publicHolidays::isWorkingDay).toList();
  }

  private void publishedNav(LocalDate navDate, String netAssets) {
    navReportRepository.saveAllAndFlush(List.of(publishedNavRow(navDate, netAssets)));
  }

  private static NavReportRow publishedNavRow(LocalDate navDate, String netAssets) {
    return NavReportRow.builder()
        .navDate(navDate)
        .fundCode(TKF100.getCode())
        .accountType("UNITS")
        .accountName("Synthetic units")
        .marketValue(new BigDecimal(netAssets))
        .calculationId(UUID.randomUUID())
        .publishedAt(navDate.atTime(16, 0).toInstant(UTC))
        .build();
  }

  private long storedCalculations() {
    return jdbcClient
        .sql("SELECT COUNT(*) FROM investment_kid_transaction_cost")
        .query(Long.class)
        .single();
  }
}
