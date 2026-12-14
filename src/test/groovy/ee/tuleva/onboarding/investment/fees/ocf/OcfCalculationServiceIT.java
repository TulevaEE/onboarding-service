package ee.tuleva.onboarding.investment.fees.ocf;

import static ee.tuleva.onboarding.investment.fees.FeeRateSource.FIXED;
import static ee.tuleva.onboarding.investment.fees.FeeType.MANAGEMENT;
import static ee.tuleva.onboarding.investment.fees.ocf.OcfPublicationBasis.MONTHLY_ESTIMATE;
import static ee.tuleva.onboarding.investment.fees.ocf.UnderlyingWeightBasis.MONTH_AVERAGE;
import static ee.tuleva.onboarding.investment.fees.rate.RateBasis.AGREEMENT;
import static ee.tuleva.onboarding.ledger.SystemAccount.BANK_FEE;
import static ee.tuleva.onboarding.ledger.SystemAccount.FUND_INVESTMENT_CASH_CLEARING;
import static ee.tuleva.onboarding.ledger.SystemAccount.OVERDRAFT_INTEREST;
import static ee.tuleva.onboarding.ledger.SystemAccount.UNPAIRED_BANK_REVERSAL;
import static ee.tuleva.onboarding.tulevafund.TulevaFund.TUK75;
import static java.time.ZoneOffset.UTC;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.then;

import ee.tuleva.onboarding.deadline.PublicHolidays;
import ee.tuleva.onboarding.investment.fees.DepotRateResolver;
import ee.tuleva.onboarding.investment.fees.FeeChargedToFundPolicy;
import ee.tuleva.onboarding.investment.fees.FeeRate;
import ee.tuleva.onboarding.investment.fees.FeeRateRepository;
import ee.tuleva.onboarding.investment.fees.ocf.OcfRunOutcome.Computed;
import ee.tuleva.onboarding.investment.fees.rate.AgreementPeriod;
import ee.tuleva.onboarding.investment.fees.rate.DailyRates;
import ee.tuleva.onboarding.investment.fees.rate.InstrumentOcfService;
import ee.tuleva.onboarding.investment.fees.rate.InstrumentRate;
import ee.tuleva.onboarding.investment.fees.rate.RebateKind;
import ee.tuleva.onboarding.ledger.BankChargesRepository;
import ee.tuleva.onboarding.ledger.BankStatementLedgerLines;
import ee.tuleva.onboarding.savings.FundNavQueryService;
import ee.tuleva.onboarding.savings.fund.nav.NavReportRepository;
import ee.tuleva.onboarding.savings.fund.nav.NavReportRow;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.YearMonth;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import tools.jackson.databind.json.JsonMapper;

@DataJpaTest
@Import({
  OcfCalculationServiceIT.Json.class,
  OcfCalculationService.class,
  OcfPublicationService.class,
  OcfCalculationDecisionService.class,
  OcfCalculationVersions.class,
  KidComparisons.class,
  OcfSnapshotRepository.class,
  OcfPublicationRepository.class,
  OcfExceptionRepository.class,
  OcfKidReviewRepository.class,
  HistoricalTransactionFeeRepository.class,
  BankChargesRepository.class,
  BankChargesCalculator.class,
  OcfJson.class,
  MonthEndNavCheck.class,
  UnderlyingWeights.class,
  FundNavQueryService.class,
  PublicHolidays.class
})
class OcfCalculationServiceIT {

  private static final YearMonth SEPTEMBER = YearMonth.of(2026, 9);
  private static final LocalDate TUESDAY_SEPTEMBER_29 = LocalDate.of(2026, 9, 29);
  private static final LocalDate WEDNESDAY_SEPTEMBER_30 = LocalDate.of(2026, 9, 30);
  private static final YearMonth MAY = YearMonth.of(2026, 5);
  private static final LocalDate FRIDAY_MAY_29 = LocalDate.of(2026, 5, 29);
  private static final String PUBLISHED_IN = "KID 2026";
  private static final LocalDate OCTOBER_1 = LocalDate.of(2026, 10, 1);
  private static final YearMonth JUNE = YearMonth.of(2026, 6);
  private static final String SYNTHETIC_ISIN = "ZZ0000000001";

  @TestConfiguration
  static class Json {
    @Bean
    JsonMapper jsonMapper() {
      return JsonMapper.builder().build();
    }

    @Bean
    Clock clock() {
      return Clock.fixed(Instant.parse("2026-11-03T10:00:00Z"), UTC);
    }
  }

  @MockitoBean private FeeRateRepository feeRateRepository;
  @MockitoBean private FeeChargedToFundPolicy feeChargedToFundPolicy;
  @MockitoBean private DepotRateResolver depotRateResolver;
  @MockitoBean private InstrumentOcfService instrumentOcfService;
  @MockitoBean private OcfNotifier ocfNotifier;
  @MockitoBean private UnderlyingFeeCapCheck underlyingFeeCapCheck;

  @Autowired private OcfCalculationService service;
  @Autowired private OcfPublicationService publicationService;
  @Autowired private OcfCalculationDecisionService decisionService;
  @Autowired private OcfPublicationRepository publicationRepository;
  @Autowired private OcfSnapshotRepository snapshotRepository;
  @Autowired private NavReportRepository navReportRepository;
  @Autowired private JdbcClient jdbcClient;

  @BeforeEach
  void aManagementFeeRateSoTheNavIsTheOnlyInputThatCanLeaveAGap() {
    given(feeRateRepository.findValidRate(any(), any(), any()))
        .willReturn(
            Optional.of(
                new FeeRate(
                    1L,
                    TUK75,
                    MANAGEMENT,
                    new BigDecimal("0.0020"),
                    FIXED,
                    LocalDate.of(2026, 1, 1),
                    null)));
  }

  @BeforeEach
  void theFundsBankStatementsAreInTheLedgerFromJanuary2026() {
    sebAccountLine(LocalDateTime.of(2026, 1, 15, 8, 0));
  }

  @Test
  void bankChargesFirstBookedInSeptemberAreAnnualisedOverTheLedgerSinceJanuaryIntoTheOcf() {
    publishedNav(TUESDAY_SEPTEMBER_29);
    publishedNav(WEDNESDAY_SEPTEMBER_30);
    var ledger = new BankStatementLedgerLines(jdbcClient);
    ledger.book(TUK75, "BANK_FEE", LocalDateTime.of(2026, 9, 15, 8, 0), BANK_FEE, "0.18");
    ledger.book(
        TUK75,
        "INTEREST_RECEIVED",
        LocalDateTime.of(2026, 9, 30, 8, 0),
        OVERDRAFT_INTEREST,
        "4.20");

    service.calculateOcf(TUK75, SEPTEMBER);

    var stored = storedSnapshot(SEPTEMBER);
    assertThat(stored.bankChargesRate()).isEqualByComparingTo("0.00000586");
    assertThat(stored.totalOcf())
        .isEqualByComparingTo(
            stored
                .managementFeeRate()
                .add(stored.depotFeeRate())
                .add(stored.underlyingFundCost())
                .add(stored.transactionCostRate())
                .add(stored.bankChargesRate()));
    assertThat(stored.complete()).isTrue();
    assertThat(stored.audit().bankChargesWindowStart()).isEqualTo(LocalDate.of(2026, 1, 1));
    assertThat(stored.audit().bankFees()).isEqualByComparingTo("0.18");
    assertThat(stored.audit().overdraftInterest()).isEqualByComparingTo("4.20");
  }

  @Test
  void statementsWithoutAnyBankChargeGiveAZeroRateAndKeepTheSnapshotComplete() {
    publishedNav(TUESDAY_SEPTEMBER_29);
    publishedNav(WEDNESDAY_SEPTEMBER_30);

    service.calculateOcf(TUK75, SEPTEMBER);

    var stored = storedSnapshot(SEPTEMBER);
    assertThat(stored.bankChargesRate()).isEqualByComparingTo("0");
    assertThat(stored.complete()).isTrue();
    assertThat(stored.checks()).doesNotContain("BANK_CHARGES_NOT_IN_LEDGER");
    assertThat(stored.audit().bankChargesWindowStart()).isEqualTo(LocalDate.of(2026, 1, 1));
    assertThat(stored.audit().bankFees()).isEqualByComparingTo("0");
    assertThat(stored.audit().overdraftInterest()).isEqualByComparingTo("0");
  }

  @Test
  void aReversalWithoutItsOriginalLeavesTheMonthIncompleteUntilAJournalEntryBooksItAway() {
    publishedNav(TUESDAY_SEPTEMBER_29);
    publishedNav(WEDNESDAY_SEPTEMBER_30);
    var ledger = new BankStatementLedgerLines(jdbcClient);
    ledger.book(
        TUK75,
        "BANK_ADJUSTMENT",
        LocalDateTime.of(2026, 9, 15, 8, 0),
        UNPAIRED_BANK_REVERSAL,
        "-0.06");

    service.calculateOcf(TUK75, SEPTEMBER);
    assertThat(storedSnapshot(SEPTEMBER).complete()).isFalse();
    assertThat(storedSnapshot(SEPTEMBER).checks()).contains("BANK_CHARGES_UNPAIRED_REVERSAL");

    ledger.book(
        TUK75,
        "JOURNAL_ENTRY",
        LocalDateTime.of(2026, 10, 2, 8, 0),
        UNPAIRED_BANK_REVERSAL,
        "0.06");
    service.calculateOcf(TUK75, SEPTEMBER);

    assertThat(storedSnapshot(SEPTEMBER).complete()).isTrue();
    assertThat(storedSnapshot(SEPTEMBER).checks()).doesNotContain("BANK_CHARGES_UNPAIRED_REVERSAL");
  }

  @Test
  void aMonthBeforeTheFundsBankStatementsReachTheLedgerIsIncompleteUntilAnEarlierOneIsBooked() {
    var november2025 = YearMonth.of(2025, 11);
    service.calculateOcf(TUK75, november2025);
    assertThat(storedSnapshot(november2025).checks()).contains("BANK_CHARGES_NOT_IN_LEDGER");

    sebAccountLine(LocalDateTime.of(2025, 6, 10, 8, 0));
    service.calculateOcf(TUK75, november2025);

    assertThat(storedSnapshot(november2025).checks()).doesNotContain("BANK_CHARGES_NOT_IN_LEDGER");
  }

  private void sebAccountLine(LocalDateTime bookedAtUtc) {
    new BankStatementLedgerLines(jdbcClient)
        .book(
            TUK75, "REGISTRAR_CONTRIBUTION", bookedAtUtc, FUND_INVESTMENT_CASH_CLEARING, "100.00");
  }

  @Test
  void aMonthEndNavNotYetPublishedStoresTheSnapshotIncompleteAndPublishingRefusesIt() {
    publishedNav(TUESDAY_SEPTEMBER_29);
    unpublishedNav(WEDNESDAY_SEPTEMBER_30);

    service.calculateOcf(TUK75, SEPTEMBER);

    var stored = storedSnapshot(SEPTEMBER);
    assertThat(stored.complete()).isFalse();
    assertThat(stored.checks()).contains("\"gaps\":[\"MONTH_END_NAV_NOT_PUBLISHED\"]");
    assertThat(stored.audit().navDate()).isEqualTo(TUESDAY_SEPTEMBER_29);
    assertThatThrownBy(() -> publish(stored, "portfolio-manager"))
        .isInstanceOf(OcfPublicationRefusedException.class);
  }

  @Test
  void anIncompleteMonthTheFundManagerExceptedIsPublishedBySomeoneElseButNotByThemselves() {
    publishedNav(TUESDAY_SEPTEMBER_29);
    unpublishedNav(WEDNESDAY_SEPTEMBER_30);
    service.calculateOcf(TUK75, SEPTEMBER);
    var calculation = decisionService.preview(TUK75, SEPTEMBER);

    var excepted =
        decisionService.recordException(
            new OcfExceptionRequest(
                TUK75,
                SEPTEMBER,
                calculation.version(),
                calculation.calculationFingerprint(),
                "the month-end NAV is late and the KID cannot wait",
                "fund-manager"));

    assertThat(excepted.exception())
        .isEqualTo(
            new ExceptionDecision(
                "fund-manager",
                "the month-end NAV is late and the KID cannot wait",
                Instant.parse("2026-11-03T10:00:00Z")));
    var stored = storedSnapshot(SEPTEMBER);
    assertThatThrownBy(() -> publish(stored, " Fund-Manager "))
        .isInstanceOf(OcfPublicationRefusedException.class);
    publish(stored, "portfolio-manager");
    assertThat(publicationRepository.findInForceOn(TUK75.getCode(), OCTOBER_1))
        .get()
        .extracting(KidFigure::publishedIn)
        .isEqualTo(PUBLISHED_IN);
  }

  @Test
  void aMonthDifferingFromTheKidAsksForAReviewUntilTheKidIsKeptOnReviewForThatFigure() {
    given(instrumentOcfService.dailyRatesFor(MAY))
        .willReturn(new DailyRates(MAY, List.of(), Map.of()));
    publishedNav(FRIDAY_MAY_29);
    publicationService.publishGiven(givenKid(LocalDate.of(2026, 3, 1), "KID 01.03.2026"));
    service.calculateForAllFunds(MAY);
    var calculation = decisionService.preview(TUK75, MAY);

    var reviewed =
        decisionService.recordReview(
            new OcfKidReviewRequest(
                TUK75,
                MAY,
                calculation.version(),
                calculation.calculationFingerprint(),
                calculation.kidInForceAtMonthEnd().publicationId(),
                "the difference is a one-off, the KID stays",
                "portfolio-manager"));
    service.calculateForAllFunds(MAY);

    assertThat(calculation.differsFromTheKid()).isTrue();
    assertThat(calculation.keptOnReview()).isNull();
    assertThat(reviewed.keptOnReview())
        .isEqualTo(
            new KidReview(
                "portfolio-manager",
                "the difference is a one-off, the KID stays",
                Instant.parse("2026-11-03T10:00:00Z")));
    then(ocfNotifier)
        .should()
        .notifyRun(eq(MAY), argThat(outcomes -> tuk75(outcomes).awaitsAKidReview()), any());
    then(ocfNotifier)
        .should()
        .notifyRun(
            eq(MAY),
            argThat(
                outcomes ->
                    tuk75(outcomes).differsFromTheKid() && !tuk75(outcomes).awaitsAKidReview()),
            any());
  }

  @Test
  void aReviewOfTheKidSlackShowedIsRefusedOnceANewerKidTookEffectBeforeTheMonthEnd() {
    given(instrumentOcfService.dailyRatesFor(MAY))
        .willReturn(new DailyRates(MAY, List.of(), Map.of()));
    publishedNav(FRIDAY_MAY_29);
    publicationService.publishGiven(givenKid(LocalDate.of(2026, 3, 1), "KID 01.03.2026"));
    service.calculateOcf(TUK75, MAY);
    var calculation = decisionService.preview(TUK75, MAY);
    publicationService.publishGiven(givenKid(LocalDate.of(2026, 5, 15), "KID 15.05.2026"));

    assertThatThrownBy(
            () ->
                decisionService.recordReview(
                    new OcfKidReviewRequest(
                        TUK75,
                        MAY,
                        calculation.version(),
                        calculation.calculationFingerprint(),
                        calculation.kidInForceAtMonthEnd().publicationId(),
                        "the difference is a one-off, the KID stays",
                        "portfolio-manager")))
        .isInstanceOf(OcfPublicationRefusedException.class);
    assertThat(decisionService.preview(TUK75, MAY).keptOnReview()).isNull();
  }

  private static OcfGivenPublicationRequest givenKid(LocalDate validFrom, String publishedIn) {
    return new OcfGivenPublicationRequest(
        TUK75,
        validFrom,
        new BigDecimal("0.0046"),
        2,
        MONTHLY_ESTIMATE,
        null,
        null,
        publishedIn,
        "portfolio-manager",
        "the KID in force before the monthly calculation",
        null);
  }

  private static Computed tuk75(List<OcfRunOutcome> outcomes) {
    return outcomes.stream()
        .filter(Computed.class::isInstance)
        .map(Computed.class::cast)
        .filter(computed -> computed.fund() == TUK75)
        .findFirst()
        .orElseThrow();
  }

  @Test
  void publishingTheMonthEndNavAndRerunningClearsTheGapSoTheSnapshotPublishes() {
    publishedNav(TUESDAY_SEPTEMBER_29);
    var monthEndCalculation = unpublishedNav(WEDNESDAY_SEPTEMBER_30);
    service.calculateOcf(TUK75, SEPTEMBER);
    navReportRepository.markAsPublished(monthEndCalculation);

    service.calculateOcf(TUK75, SEPTEMBER);

    var stored = storedSnapshot(SEPTEMBER);
    assertThat(stored.complete()).isTrue();
    assertThat(stored.checks()).contains("\"gaps\":[]");
    assertThat(stored.audit().navDate()).isEqualTo(WEDNESDAY_SEPTEMBER_30);
    publish(stored, "portfolio-manager");
    assertThat(publicationRepository.findInForceOn(TUK75.getCode(), OCTOBER_1))
        .get()
        .extracting(KidFigure::publishedIn)
        .isEqualTo(PUBLISHED_IN);
  }

  @Test
  void aMonthEndingOnAWeekendIsCompleteOnTheNavOfItsLastWorkingDay() {
    publishedNav(FRIDAY_MAY_29);

    service.calculateOcf(TUK75, MAY);

    var stored = storedSnapshot(MAY);
    assertThat(stored.complete()).isTrue();
    assertThat(stored.checks()).contains("\"gaps\":[]");
    assertThat(stored.audit().navDate()).isEqualTo(FRIDAY_MAY_29);
  }

  @Test
  void aMonthWhoseMonthEndCashSpikedWeighsTheUnderlyingFundsByTheMonthAverageAndRecordsWhy() {
    given(instrumentOcfService.dailyRatesFor(JUNE))
        .willReturn(givenAStoredJuneRate(new BigDecimal("0.0012"), new BigDecimal("0.0010"), null));
    publishedNavWithSecurities(LocalDate.of(2026, 6, 10), "990000.00");
    publishedNavWithSecurities(LocalDate.of(2026, 6, 19), "980000.00");
    publishedNavWithSecurities(LocalDate.of(2026, 6, 30), "940000.00");

    service.calculateOcf(TUK75, JUNE);

    var stored = storedSnapshot(JUNE);
    assertThat(stored.complete()).isTrue();
    assertThat(stored.audit().underlyingWeightBasis()).isEqualTo(MONTH_AVERAGE);
    assertThat(stored.audit().investedRatioMonthEnd()).isEqualByComparingTo("0.94");
    assertThat(stored.audit().investedRatioMonthAverage()).isEqualByComparingTo("0.97");
    assertThat(stored.underlyingFundCost()).isEqualByComparingTo("0.00097");
  }

  @Test
  void anUnderlyingFundKeptAfterItsAgreementEndedPaysThePublishedOcfForTheRestOfTheMonth() {
    given(instrumentOcfService.dailyRatesFor(JUNE))
        .willReturn(
            givenAStoredJuneRate(
                new BigDecimal("0.0012"), new BigDecimal("0.0010"), LocalDate.of(2026, 6, 15)));
    publishedNavWithSecurities(LocalDate.of(2026, 6, 10), "990000.00");
    publishedNavWithSecurities(LocalDate.of(2026, 6, 19), "980000.00");
    publishedNavWithSecurities(LocalDate.of(2026, 6, 30), "940000.00");

    service.calculateOcf(TUK75, JUNE);

    var stored = storedSnapshot(JUNE);
    assertThat(stored.complete()).isTrue();
    assertThat(stored.underlyingFundCost()).isEqualByComparingTo("0.001098");
    assertThat(storedRatePeriods())
        .containsExactly(
            "AGREEMENT 0.330000000000 rated", "STANDARD_AFTER_AGREEMENT 0.640000000000 unrated");
  }

  private List<String> storedRatePeriods() {
    return jdbcClient
        .sql(
            """
            SELECT rate_basis, weight, instrument_fee_rate_id
            FROM investment_ocf_snapshot_detail
            WHERE instrument_fee_id IS NOT NULL
            ORDER BY rate_basis
            """)
        .query(
            (rs, rowNum) ->
                "%s %s %s"
                    .formatted(
                        rs.getString("rate_basis"),
                        rs.getBigDecimal("weight").toPlainString(),
                        rs.getObject("instrument_fee_rate_id") == null ? "unrated" : "rated"))
        .list();
  }

  private DailyRates givenAStoredJuneRate(
      BigDecimal publishedOcf, BigDecimal netOcf, @Nullable LocalDate agreementEnds) {
    jdbcClient
        .sql(
            """
            INSERT INTO instrument_reference (isin, display_name, instrument_type, asset_class)
            VALUES (:isin, :isin, 'FUND', 'equity')
            """)
        .param("isin", SYNTHETIC_ISIN)
        .update();
    jdbcClient
        .sql(
            """
            INSERT INTO investment_instrument_fee
              (isin, published_ocf, rebate_kind, rebate_terms, valid_from, valid_to)
            VALUES (:isin, :publishedOcf, 'FIXED', '{}', DATE '2026-01-01', :validTo)
            """)
        .param("isin", SYNTHETIC_ISIN)
        .param("publishedOcf", publishedOcf)
        .param("validTo", agreementEnds)
        .update();
    var agreementId =
        jdbcClient
            .sql("SELECT id FROM investment_instrument_fee WHERE isin = :isin")
            .param("isin", SYNTHETIC_ISIN)
            .query(Long.class)
            .single();
    jdbcClient
        .sql(
            """
            INSERT INTO investment_instrument_fee_rate
              (isin, period_start, period_end, published_ocf, rebate_rate, invoiced_fee_rate,
               net_ocf, rate_basis, rebate_kind, instrument_fee_id)
            VALUES (:isin, DATE '2026-06-01', DATE '2026-06-30', :published, :rebate, 0, :net,
                    'AGREEMENT', 'FIXED', :agreementId)
            """)
        .param("isin", SYNTHETIC_ISIN)
        .param("published", publishedOcf)
        .param("rebate", publishedOcf.subtract(netOcf))
        .param("net", netOcf)
        .param("agreementId", agreementId)
        .update();
    var rateId =
        jdbcClient
            .sql("SELECT id FROM investment_instrument_fee_rate WHERE isin = :isin")
            .param("isin", SYNTHETIC_ISIN)
            .query(Long.class)
            .single();
    return new DailyRates(
        JUNE,
        List.of(
            new AgreementPeriod(
                agreementId,
                SYNTHETIC_ISIN,
                publishedOcf,
                LocalDate.of(2026, 1, 1),
                agreementEnds)),
        Map.of(
            agreementId,
            new InstrumentRate(
                rateId,
                SYNTHETIC_ISIN,
                JUNE,
                publishedOcf,
                netOcf,
                AGREEMENT,
                null,
                RebateKind.FIXED)));
  }

  private void publishedNavWithSecurities(LocalDate navDate, String securities) {
    var calculationId = UUID.randomUUID();
    var publishedAt = navDate.atTime(16, 0).toInstant(UTC);
    navReportRepository.saveAllAndFlush(
        List.of(
            NavReportRow.builder()
                .navDate(navDate)
                .fundCode(TUK75.getCode())
                .accountType("SECURITY")
                .accountName(SYNTHETIC_ISIN)
                .accountId(SYNTHETIC_ISIN)
                .marketValue(new BigDecimal(securities))
                .calculationId(calculationId)
                .publishedAt(publishedAt)
                .build(),
            NavReportRow.builder()
                .navDate(navDate)
                .fundCode(TUK75.getCode())
                .accountType("UNITS")
                .accountName("Synthetic units")
                .marketValue(new BigDecimal("1000000.00"))
                .calculationId(calculationId)
                .publishedAt(publishedAt)
                .build()));
  }

  private void publishedNav(LocalDate navDate) {
    nav(navDate, navDate.atTime(16, 0).toInstant(UTC));
  }

  private UUID unpublishedNav(LocalDate navDate) {
    return nav(navDate, null);
  }

  private UUID nav(LocalDate navDate, @Nullable Instant publishedAt) {
    var calculationId = UUID.randomUUID();
    navReportRepository.saveAllAndFlush(
        List.of(
            NavReportRow.builder()
                .navDate(navDate)
                .fundCode(TUK75.getCode())
                .accountType("UNITS")
                .accountName("Synthetic units")
                .marketValue(new BigDecimal("1000000.00"))
                .calculationId(calculationId)
                .publishedAt(publishedAt)
                .build()));
    return calculationId;
  }

  private void publish(OcfSnapshot snapshot, String publishedBy) {
    var month = YearMonth.from(snapshot.snapshotMonth());
    var preview = publicationService.preview(TUK75, month, OCTOBER_1);
    publicationService.publish(
        new OcfPublicationRequest(
            TUK75,
            month,
            preview.version(),
            preview.calculationFingerprint(),
            OCTOBER_1,
            preview.publishedOcf(),
            PUBLISHED_IN,
            publishedBy,
            "the monthly estimate",
            null));
  }

  private OcfSnapshot storedSnapshot(YearMonth month) {
    return snapshotRepository.findByFundAndMonth(TUK75.getCode(), month.atDay(1)).orElseThrow();
  }
}
