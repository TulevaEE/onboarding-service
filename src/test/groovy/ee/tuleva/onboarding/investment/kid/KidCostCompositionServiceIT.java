package ee.tuleva.onboarding.investment.kid;

import static ee.tuleva.onboarding.investment.kid.PeriodTransactionCostTest.period;
import static ee.tuleva.onboarding.tulevafund.TulevaFund.TKF100;
import static ee.tuleva.onboarding.tulevafund.TulevaFund.TUK75;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ee.tuleva.onboarding.comparisons.fundvalue.persistence.JdbcFundValueRepository;
import ee.tuleva.onboarding.investment.MarketDataStackConfiguration;
import ee.tuleva.onboarding.investment.SettableClock;
import ee.tuleva.onboarding.investment.fees.ocf.OcfAudit;
import ee.tuleva.onboarding.investment.fees.ocf.OcfForANewKid;
import ee.tuleva.onboarding.investment.fees.ocf.OcfSnapshot;
import ee.tuleva.onboarding.investment.fees.ocf.OcfSnapshotRepository;
import ee.tuleva.onboarding.investment.fees.ocf.RebateBasis;
import ee.tuleva.onboarding.tulevafund.TulevaFund;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.ZoneId;
import java.util.List;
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
  TransactionCostRepository.class,
  KidCostCompositionService.class
})
class KidCostCompositionServiceIT {

  private static final YearMonth SEPTEMBER = YearMonth.of(2026, 9);
  private static final LocalDate VALID_FROM = LocalDate.of(2026, 10, 12);
  private static final LocalDate LAUNCH = LocalDate.of(2026, 2, 2);
  private static final LocalDate FIRST_HALF_YEAR_ENDS = LocalDate.of(2026, 8, 1);
  private static final LocalDate DATA_DATE = LocalDate.of(2026, 9, 30);
  private static final String COMPLETE_CHECKS = "{\"gaps\":[]}";
  private static final String INCOMPLETE_CHECKS = "{\"gaps\":[\"MONTH_END_NAV_NOT_PUBLISHED\"]}";

  @Autowired private KidCostCompositionService service;
  @Autowired private KidFiguresService kidFiguresService;
  @Autowired private TransactionCostRepository transactionCosts;
  @Autowired private OcfSnapshotRepository ocfSnapshots;
  @Autowired private JdbcFundValueRepository fundValues;
  @Autowired private JdbcClient jdbcClient;
  @Autowired private SettableClock clock;

  @BeforeEach
  void dayAfterTheSeptemberPeriodEnds() {
    clock.fixAt(Instant.parse("2026-10-22T09:00:00Z"), ZoneId.of("Europe/Tallinn"));
  }

  @AfterEach
  void resetTheClock() {
    clock.reset();
  }

  @Test
  void theFiguresOfANewKidTakeTheOcfWithoutItsTransactionFeesPlusTheTransactionCostFigure() {
    fundValues.saveAll(SyntheticIndexSeries.weekdayCloses("MSCI_ACWI"));
    theManagementFeeOnTheKidDate();
    ocfCalculatedFor(TKF100, COMPLETE_CHECKS);
    var figure = transactionCostFigureOf(TKF100);

    var composed = service.figures(TKF100, SEPTEMBER, VALID_FROM, figure.id());

    var composition = composed.composition();
    assertThat(composition.ongoingCharges()).isEqualByComparingTo("0.00444907676348547717");
    assertThat(composed.figures())
        .isEqualTo(kidFiguresService.figures(TKF100, composition.ongoingCharges()));
    assertThat(composition.ocf())
        .isEqualTo(
            new OcfForANewKid(
                calculationIdOf(TKF100),
                SEPTEMBER,
                1,
                VALID_FROM,
                new BigDecimal("0.00450000"),
                new BigDecimal("0.00010000")));
    assertThat(composition.transactionCostId()).isEqualTo(figure.id());
    assertThat(composition.transactionCostDataDate()).isEqualTo(DATA_DATE);
    assertThat(composition.managementAndOtherCosts())
        .isEqualTo(
            new CostComposition.Row(
                new BigDecimal("0.00440000"),
                new BigDecimal("0.0044"),
                new BigDecimal("45"),
                new BigDecimal("44.19663421")));
    assertThat(composition.transactionCosts().rate())
        .isEqualByComparingTo("0.00004907676348547717");
    assertThat(composition.transactionCosts().printedRate()).isEqualTo(new BigDecimal("0.0000"));
    assertThat(composition.transactionCosts().costEur()).isEqualTo(new BigDecimal("0"));
    assertThat(composition.transactionCosts().unroundedCostEur())
        .isEqualTo(new BigDecimal("0.49296086"));
  }

  @Test
  void tableTwoInEurosAddsUpToTheFirstYearTotalCostsOfTableOne() {
    fundValues.saveAll(SyntheticIndexSeries.weekdayCloses("MSCI_ACWI"));
    theManagementFeeOnTheKidDate();
    ocfCalculatedFor(TKF100, COMPLETE_CHECKS);

    var composed =
        service.figures(TKF100, SEPTEMBER, VALID_FROM, transactionCostFigureOf(TKF100).id());

    var composition = composed.composition();
    assertThat(
            composition
                .managementAndOtherCosts()
                .costEur()
                .add(composition.transactionCosts().costEur()))
        .isEqualTo(composed.figures().firstYearCosts().totalCostsEur());
  }

  @Test
  void anotherFundsTransactionCostFigureIsRefused() {
    theManagementFeeOnTheKidDate();
    ocfCalculatedFor(TKF100, COMPLETE_CHECKS);
    var anotherFunds = transactionCostFigureOf(TUK75);

    assertThatThrownBy(() -> service.figures(TKF100, SEPTEMBER, VALID_FROM, anotherFunds.id()))
        .isInstanceOf(InvalidKidRequestException.class);
  }

  @Test
  void anActualPeriodInsteadOfAKidFigureIsRefused() {
    theManagementFeeOnTheKidDate();
    ocfCalculatedFor(TKF100, COMPLETE_CHECKS);
    var actual =
        transactionCosts.save(
            TKF100,
            period(LAUNCH, DATA_DATE, "1500", "0", "6000000", "20000000"),
            null,
            List.of(),
            Instant.parse("2026-10-21T09:00:00Z"));

    assertThatThrownBy(() -> service.figures(TKF100, SEPTEMBER, VALID_FROM, actual.id()))
        .isInstanceOf(InvalidKidRequestException.class);
  }

  @Test
  void anActualPeriodIsABadRequestEvenWhenTheOcfWouldAlsoBeRefused() {
    var actual =
        transactionCosts.save(
            TKF100,
            period(LAUNCH, DATA_DATE, "1500", "0", "6000000", "20000000"),
            null,
            List.of(),
            Instant.parse("2026-10-21T09:00:00Z"));

    assertThatThrownBy(() -> service.figures(TKF100, SEPTEMBER, VALID_FROM, actual.id()))
        .isInstanceOf(InvalidKidRequestException.class);
  }

  @Test
  void aFigureFromDataReachingTheKidDateIsABadRequest() {
    theManagementFeeOnTheKidDate();
    ocfCalculatedFor(TKF100, COMPLETE_CHECKS);
    var fromLaterData =
        transactionCosts.save(
            TKF100,
            period(LAUNCH, VALID_FROM, "1500", "0", "6000000", "20000000"),
            new KidTransactionCostFigure(
                period(LAUNCH, FIRST_HALF_YEAR_ENDS, "900", "0", "0", "20000000"),
                new BigDecimal("0.6"),
                new BigDecimal("0.00009")),
            List.of(),
            Instant.parse("2026-10-21T09:00:00Z"));

    assertThatThrownBy(() -> service.figures(TKF100, SEPTEMBER, VALID_FROM, fromLaterData.id()))
        .isInstanceOf(InvalidKidRequestException.class);
  }

  @Test
  void anIncompleteOcfCalculationWithoutTheFundManagersExceptionIsRefused() {
    theManagementFeeOnTheKidDate();
    ocfCalculatedFor(TKF100, INCOMPLETE_CHECKS);
    var figure = transactionCostFigureOf(TKF100);

    assertThatThrownBy(() -> service.figures(TKF100, SEPTEMBER, VALID_FROM, figure.id()))
        .isInstanceOf(KidCalculationRefusedException.class);
  }

  @Test
  void aMonthWithoutAnOcfCalculationIsRefused() {
    theManagementFeeOnTheKidDate();
    var figure = transactionCostFigureOf(TKF100);

    assertThatThrownBy(() -> service.figures(TKF100, SEPTEMBER, VALID_FROM, figure.id()))
        .isInstanceOf(KidCalculationRefusedException.class);
  }

  @Test
  void aKidDateInsideTheOcfMonthIsABadRequest() {
    theManagementFeeOnTheKidDate();
    ocfCalculatedFor(TKF100, COMPLETE_CHECKS);
    var figure = transactionCostFigureOf(TKF100);

    assertThatThrownBy(
            () -> service.figures(TKF100, SEPTEMBER, SEPTEMBER.atEndOfMonth(), figure.id()))
        .isInstanceOf(InvalidKidRequestException.class);
  }

  @Test
  void ongoingChargesThatLookLikeAPercentStoredAsAFractionAreRefused() {
    fundValues.saveAll(SyntheticIndexSeries.weekdayCloses("MSCI_ACWI"));
    theManagementFeeOnTheKidDate();
    ocfCalculatedFor(TKF100, COMPLETE_CHECKS, new BigDecimal("0.45000000"));
    var figure = transactionCostFigureOf(TKF100);

    assertThatThrownBy(() -> service.figures(TKF100, SEPTEMBER, VALID_FROM, figure.id()))
        .isInstanceOf(KidCalculationRefusedException.class);
  }

  @Test
  void anUnknownTransactionCostIdIsRefused() {
    assertThatThrownBy(() -> service.figures(TKF100, SEPTEMBER, VALID_FROM, -1L))
        .isInstanceOf(InvalidKidRequestException.class);
  }

  private void theManagementFeeOnTheKidDate() {
    jdbcClient
        .sql(
            """
            INSERT INTO investment_fee_rate (fund_code, fee_type, annual_rate, rate_source, valid_from)
            VALUES ('TKF100', 'MANAGEMENT', 0.00200000, 'FIXED', :validFrom)
            """)
        .param("validFrom", LocalDate.of(2026, 10, 1))
        .update();
  }

  private void ocfCalculatedFor(TulevaFund fund, String checks) {
    ocfCalculatedFor(fund, checks, new BigDecimal("0.00450000"));
  }

  private void ocfCalculatedFor(TulevaFund fund, String checks, BigDecimal totalOcf) {
    ocfSnapshots.save(
        OcfSnapshot.computed(
            fund.getCode(),
            SEPTEMBER.atDay(1),
            new BigDecimal("0.00200000"),
            BigDecimal.ZERO,
            new BigDecimal("0.00240000"),
            new BigDecimal("0.00240000"),
            RebateBasis.NET,
            new BigDecimal("0.00010000"),
            BigDecimal.ZERO,
            totalOcf,
            COMPLETE_CHECKS.equals(checks),
            checks,
            new OcfAudit(
                null, null, null, null, null, null, null, null, null, null, null, null, null, null,
                null, null, null, null)),
        List.of());
  }

  private long calculationIdOf(TulevaFund fund) {
    return ocfSnapshots
        .findByFundAndMonth(fund.getCode(), SEPTEMBER.atDay(1))
        .map(OcfSnapshot::id)
        .orElseThrow();
  }

  private StoredTransactionCost transactionCostFigureOf(TulevaFund fund) {
    return transactionCosts.save(
        fund,
        period(LAUNCH, DATA_DATE, "1500", "0", "6000000", "20000000"),
        new KidTransactionCostFigure(
            period(LAUNCH, FIRST_HALF_YEAR_ENDS, "900", "0", "0", "20000000"),
            new BigDecimal("0.6"),
            new BigDecimal("0.00009")),
        List.of(),
        Instant.parse("2026-10-21T09:00:00Z"));
  }
}
