package ee.tuleva.onboarding.investment.check.limit;

import static ee.tuleva.onboarding.investment.check.limit.BreachSeverity.*;
import static ee.tuleva.onboarding.investment.check.limit.PositionBreach.LimitBasis.LEGAL_CAP_WITHOUT_A_LIMIT_ROW;
import static ee.tuleva.onboarding.investment.check.limit.PositionBreach.LimitBasis.LIMIT_ROW;
import static ee.tuleva.onboarding.investment.transaction.InstrumentType.ETF;
import static ee.tuleva.onboarding.investment.transaction.OrderStatus.EXECUTED;
import static ee.tuleva.onboarding.investment.transaction.OrderStatus.SENT;
import static ee.tuleva.onboarding.investment.transaction.OrderVenue.SEB;
import static ee.tuleva.onboarding.investment.transaction.TransactionType.BUY;
import static ee.tuleva.onboarding.investment.transaction.TransactionType.SELL;
import static ee.tuleva.onboarding.investment.transaction.portfolio.CostBasisRefresh.refreshed;
import static ee.tuleva.onboarding.notification.OperationsNotificationService.Channel.INVESTMENT;
import static ee.tuleva.onboarding.tulevafund.TulevaFund.TKF100;
import static ee.tuleva.onboarding.tulevafund.TulevaFund.TUK75;
import static java.math.RoundingMode.HALF_UP;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.BDDMockito.then;

import ee.tuleva.onboarding.config.SharedIntegrationContext;
import ee.tuleva.onboarding.investment.check.limit.LimitCheckRun.UnfilledGap;
import ee.tuleva.onboarding.investment.transaction.OrderStatus;
import ee.tuleva.onboarding.investment.transaction.TransactionBatch;
import ee.tuleva.onboarding.investment.transaction.TransactionBatchRepository;
import ee.tuleva.onboarding.investment.transaction.TransactionCommand;
import ee.tuleva.onboarding.investment.transaction.TransactionCommandRepository;
import ee.tuleva.onboarding.investment.transaction.TransactionMode;
import ee.tuleva.onboarding.investment.transaction.TransactionOrder;
import ee.tuleva.onboarding.investment.transaction.TransactionOrderRepository;
import ee.tuleva.onboarding.investment.transaction.TransactionPreparationService;
import ee.tuleva.onboarding.investment.transaction.TransactionType;
import ee.tuleva.onboarding.notification.OperationsNotificationService;
import ee.tuleva.onboarding.time.ClockHolder;
import ee.tuleva.onboarding.tulevafund.TulevaFund;
import jakarta.persistence.EntityManager;
import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.jdbc.Sql;
import org.springframework.transaction.annotation.Transactional;

@SpringBootTest
@SharedIntegrationContext
@Transactional
class LimitCheckIntegrationTest {

  private static final LocalDate NAV_DATE = LocalDate.of(2026, 3, 2);
  private static final Instant PUBLISHED_AT = Instant.parse("2026-03-02T14:00:00Z");
  private static final String INDEX_FUND = "IE00BFG1TM61";
  private static final String OTHER_FUND = "IE00BKPTWY98";
  private static final String HELD_WITHOUT_A_LIMIT_ROW = "IE000QWCYQT0";
  private static final LocalDate SWITCH_DAY = LocalDate.of(2026, 2, 10);
  private static final Clock SWITCH_DAY_MORNING =
      Clock.fixed(Instant.parse("2026-02-09T23:00:00Z"), ZoneId.of("Europe/Tallinn"));
  private static final BigDecimal DEVELOPED_WORLD_HELD = new BigDecimal("900000");
  private static final BigDecimal DEVELOPED_WORLD_HARD_LIMIT = new BigDecimal("0.16");
  private static final long CASH_WITH_THE_SWITCHED_IN_MONEY = 2_950_000;
  private static final long UNPAID_SWITCH_DAY_PURCHASES = -1_800_000;
  private static final Clock FIXED_CLOCK =
      Clock.fixed(Instant.parse("2026-03-03T10:00:00Z"), ZoneId.of("Europe/Tallinn"));

  @Autowired private TransactionBatchRepository transactionBatchRepository;
  @Autowired private TransactionOrderRepository transactionOrderRepository;
  @Autowired private LimitCheckService limitCheckService;
  @Autowired private LimitCheckEventRepository limitCheckEventRepository;
  @Autowired private JdbcClient jdbcClient;
  @Autowired private EntityManager entityManager;
  @Autowired private TransactionPreparationService transactionPreparationService;
  @Autowired private TransactionCommandRepository transactionCommandRepository;
  @Autowired private LimitCheckNotifier limitCheckNotifier;
  @Autowired private OperationsNotificationService notificationService;

  @BeforeEach
  void setUp() {
    ClockHolder.setClock(FIXED_CLOCK);
  }

  @AfterEach
  void tearDown() {
    ClockHolder.setDefaultClock();
  }

  @Test
  void tuk75PositionSharesAreOfTheGrossAssetValueAndCashChecksUseTheRawBalance() {
    insertTuk75Data();

    var results = limitCheckService.runChecks().results();

    var tuk75 = results.stream().filter(r -> r.fund() == TUK75).findFirst().orElseThrow();

    var dwBreach =
        tuk75.positionBreaches().stream()
            .filter(b -> b.isin().equals("IE00BFG1TM61"))
            .findFirst()
            .orElseThrow();
    assertThat(dwBreach.severity()).isEqualTo(OK);
    assertThat(dwBreach.actualPercent()).isEqualByComparingTo(new BigDecimal("28.9813"));

    var ccfBreach =
        tuk75.positionBreaches().stream()
            .filter(b -> b.isin().equals("IE0009FT4LX4"))
            .findFirst()
            .orElseThrow();
    assertThat(ccfBreach.severity()).isEqualTo(OK);
    assertThat(ccfBreach.actualPercent()).isEqualByComparingTo(new BigDecimal("29.1313"));

    var usaBreach =
        tuk75.positionBreaches().stream()
            .filter(b -> b.isin().equals("IE00BFNM3G45"))
            .findFirst()
            .orElseThrow();
    assertThat(usaBreach.severity()).isEqualTo(OK);
    assertThat(usaBreach.actualPercent()).isEqualByComparingTo(new BigDecimal("22.0234"));

    var europeBreach =
        tuk75.positionBreaches().stream()
            .filter(b -> b.isin().equals("IE00BFNM3D14"))
            .findFirst()
            .orElseThrow();
    assertThat(europeBreach.severity()).isEqualTo(OK);
    assertThat(europeBreach.actualPercent()).isEqualByComparingTo(new BigDecimal("7.7977"));

    var japanBreach =
        tuk75.positionBreaches().stream()
            .filter(b -> b.isin().equals("IE00BFNM3L97"))
            .findFirst()
            .orElseThrow();
    assertThat(japanBreach.severity()).isEqualTo(SOFT);
    assertThat(japanBreach.actualPercent()).isEqualByComparingTo(new BigDecimal("0.8697"));

    var emBreach =
        tuk75.positionBreaches().stream()
            .filter(b -> b.isin().equals("IE00BKPTWY98"))
            .findFirst()
            .orElseThrow();
    assertThat(emBreach.severity()).isEqualTo(SOFT);
    assertThat(emBreach.actualPercent()).isEqualByComparingTo(new BigDecimal("10.9467"));

    assertThat(tuk75.reserveBreach()).isNotNull();
    assertThat(tuk75.reserveBreach().severity()).isEqualTo(OK);
    assertThat(tuk75.reserveBreach().cashBalance()).isEqualByComparingTo(new BigDecimal("25000"));

    assertThat(tuk75.freeCashBreach())
        .usingRecursiveComparison()
        .withComparatorForType(BigDecimal::compareTo, BigDecimal.class)
        .isEqualTo(
            new FreeCashBreach(
                TUK75,
                new BigDecimal("17000"),
                new BigDecimal("10000"),
                HARD,
                new BigDecimal("25000"),
                new BigDecimal("-3000"),
                BigDecimal.ZERO,
                new BigDecimal("5000")));
  }

  @Test
  void storesEveryFreeCashComponentInTheEventResult() {
    insertTuk75Data();

    limitCheckService.runChecks();
    entityManager.flush();
    entityManager.clear();

    var breach = storedFreeCashBreach(TUK75);
    assertThat(breach)
        .containsOnlyKeys(
            "fund",
            "freeCash",
            "maxFreeCash",
            "severity",
            "cash",
            "liabilities",
            "pendingNetBuys",
            "reserveSoft")
        .containsEntry("fund", "TUK75")
        .containsEntry("severity", "HARD");
    assertThat(amounts(breach))
        .usingRecursiveComparison()
        .withComparatorForType(BigDecimal::compareTo, BigDecimal.class)
        .isEqualTo(
            Map.of(
                "freeCash", new BigDecimal("17000"),
                "maxFreeCash", new BigDecimal("10000"),
                "cash", new BigDecimal("25000"),
                "liabilities", new BigDecimal("-3000"),
                "pendingNetBuys", BigDecimal.ZERO,
                "reserveSoft", new BigDecimal("5000")));
  }

  @Test
  void freeCashFoldsAccruedFeesIntoLiabilitiesAndSubtractsPendingBuysNetOfSells() {
    insertTuk75Data();
    insertFundPosition("TUK75", NAV_DATE, "FEE", "FEE_ACCOUNT", -1_000);
    var batch =
        transactionBatchRepository.save(
            TransactionBatch.builder().fund(TUK75).createdBy("test-user").build());
    persistPendingOrder(batch, BUY, SENT, NAV_DATE.plusDays(2), 8_000);
    persistPendingOrder(batch, SELL, EXECUTED, NAV_DATE, 2_000);

    var tuk75 =
        limitCheckService.runChecks().results().stream()
            .filter(result -> result.fund() == TUK75)
            .findFirst()
            .orElseThrow();

    assertThat(tuk75.freeCashBreach())
        .usingRecursiveComparison()
        .withComparatorForType(BigDecimal::compareTo, BigDecimal.class)
        .isEqualTo(
            new FreeCashBreach(
                TUK75,
                new BigDecimal("10000"),
                new BigDecimal("10000"),
                OK,
                new BigDecimal("25000"),
                new BigDecimal("-4000"),
                new BigDecimal("6000"),
                new BigDecimal("5000")));
  }

  @Test
  void rerunReplacesExistingEventsInsteadOfCreatingDuplicates() {
    insertTuk75Data();

    limitCheckService.runChecks().results();
    limitCheckService.runChecks().results();

    var events = limitCheckEventRepository.findByFundAndCheckDate(TUK75, NAV_DATE);
    assertThat(events).hasSize(3);
    assertThat(events)
        .extracting(LimitCheckEvent::getCheckType)
        .containsExactlyInAnyOrder(CheckType.POSITION, CheckType.RESERVE, CheckType.FREE_CASH);
  }

  @Test
  void aStoredProviderResultIsKeptUnchangedByTheDailyRunTheBackfillAndTheGapFill() {
    insertTuk75Data();
    var stored = limitCheckEventRepository.save(storedProviderResult(TUK75, NAV_DATE));
    entityManager.flush();
    entityManager.clear();

    limitCheckService.runChecks();
    limitCheckService.backfillChecks(0);
    limitCheckService.fillGaps(Map.of(TUK75, List.of(NAV_DATE)), LimitCheckJob.GAP_LOOKBACK_DAYS);
    entityManager.flush();
    entityManager.clear();

    var events = limitCheckEventRepository.findByFundAndCheckDate(TUK75, NAV_DATE);
    assertThat(events)
        .extracting(LimitCheckEvent::getCheckType)
        .containsExactlyInAnyOrder(
            CheckType.POSITION, CheckType.PROVIDER, CheckType.RESERVE, CheckType.FREE_CASH);
    assertThat(events)
        .filteredOn(event -> event.getCheckType() == CheckType.PROVIDER)
        .singleElement()
        .usingRecursiveComparison()
        .isEqualTo(stored);
  }

  @Test
  void theCheckMeasuresTheNavValueAndLeavesTheStoredCustodianValueAsItWas() {
    insertTuk75Data();
    var custodianValue = new BigDecimal("2850000.00");
    storeCustodianValue(INDEX_FUND, custodianValue);

    var breach = positionBreach(INDEX_FUND);
    entityManager.flush();

    assertThat(breach.actualPercent()).isEqualByComparingTo(new BigDecimal("28.9813"));
    assertThat(storedCustodianValue(INDEX_FUND)).isEqualByComparingTo(custodianValue);
  }

  @Test
  void aPositionOverItsHardLimitOfTheGrossAssetValueIsAHardBreach() {
    insertFundWithLiabilities(3_040_000);

    assertThat(positionBreach(INDEX_FUND))
        .usingRecursiveComparison()
        .withComparatorForType(BigDecimal::compareTo, BigDecimal.class)
        .isEqualTo(
            new PositionBreach(
                TUK75,
                INDEX_FUND,
                "Index fund",
                new BigDecimal("30.40"),
                new BigDecimal("29.65"),
                new BigDecimal("30"),
                HARD,
                LIMIT_ROW));
  }

  @Test
  void aPositionOverItsHardLimitOfTheNavButUnderItsSoftLimitOfTheGrossAssetValueIsNoBreach() {
    insertFundWithLiabilities(2_950_000);

    assertThat(positionBreach(INDEX_FUND))
        .usingRecursiveComparison()
        .withComparatorForType(BigDecimal::compareTo, BigDecimal.class)
        .isEqualTo(
            new PositionBreach(
                TUK75,
                INDEX_FUND,
                "Index fund",
                new BigDecimal("29.50"),
                new BigDecimal("29.65"),
                new BigDecimal("30"),
                OK,
                LIMIT_ROW));
  }

  @Test
  void
      theReceivablesCountInTheGrossAssetValueSoAPositionOverTheHardLimitOfSecuritiesAndCashIsOnlySoft() {
    insertFundWithLiabilities(2_990_000);

    assertThat(positionBreach(INDEX_FUND))
        .usingRecursiveComparison()
        .withComparatorForType(BigDecimal::compareTo, BigDecimal.class)
        .isEqualTo(
            new PositionBreach(
                TUK75,
                INDEX_FUND,
                "Index fund",
                new BigDecimal("29.90"),
                new BigDecimal("29.65"),
                new BigDecimal("30"),
                SOFT,
                LIMIT_ROW));
  }

  @Test
  void
      aHeldFundWithNoLimitRowAboveThePensionFundLegalCapOfThirtyPercentIsAWarningUntilTheCheckHasRunInProduction() {
    givenAHoldingWithoutALimitRow(TUK75, 3_040_000);

    assertThat(positionBreach(TUK75, HELD_WITHOUT_A_LIMIT_ROW))
        .usingRecursiveComparison()
        .withComparatorForType(BigDecimal::compareTo, BigDecimal.class)
        .isEqualTo(
            new PositionBreach(
                TUK75,
                HELD_WITHOUT_A_LIMIT_ROW,
                "Emerging markets fund",
                new BigDecimal("30.40"),
                new BigDecimal("30"),
                new BigDecimal("30"),
                SOFT,
                LEGAL_CAP_WITHOUT_A_LIMIT_ROW));
  }

  @Test
  void aHeldFundWithNoLimitRowAtOrBelowThePensionFundLegalCapOfThirtyPercentIsNoBreach() {
    givenAHoldingWithoutALimitRow(TUK75, 3_000_000);

    assertThat(positionBreach(TUK75, HELD_WITHOUT_A_LIMIT_ROW).severity()).isEqualTo(OK);
  }

  @Test
  void
      aTkf100HoldingWithNoLimitRowAboveItsLegalCapOfTwentyPercentIsAWarningUntilTheCheckHasRunInProduction() {
    givenAHoldingWithoutALimitRow(TKF100, 2_040_000);

    assertThat(positionBreach(TKF100, HELD_WITHOUT_A_LIMIT_ROW))
        .usingRecursiveComparison()
        .withComparatorForType(BigDecimal::compareTo, BigDecimal.class)
        .isEqualTo(
            new PositionBreach(
                TKF100,
                HELD_WITHOUT_A_LIMIT_ROW,
                "Emerging markets fund",
                new BigDecimal("20.40"),
                new BigDecimal("20"),
                new BigDecimal("20"),
                SOFT,
                LEGAL_CAP_WITHOUT_A_LIMIT_ROW));
  }

  @Test
  void aTkf100HoldingWithNoLimitRowAtOrBelowItsLegalCapOfTwentyPercentIsNoBreach() {
    givenAHoldingWithoutALimitRow(TKF100, 2_000_000);

    assertThat(positionBreach(TKF100, HELD_WITHOUT_A_LIMIT_ROW).severity()).isEqualTo(OK);
  }

  @Test
  void aHeldFundWithNoLimitRowWithinTheLegalCapIsNamedInTheSummaryInsteadOfWithinLimits() {
    givenAHoldingWithoutALimitRow(TUK75, 2_950_000);

    limitCheckNotifier.notify(limitCheckService.runChecksForFunds(List.of(TUK75)));

    then(notificationService)
        .should()
        .sendMessage(
            """
            ⚠️ Held without a limit row, checked against the legal cap instead:
              TUK75 2026-03-02: Emerging markets fund (IE000QWCYQT0)=29.5000%, legal cap=30%""",
            INVESTMENT);
  }

  @Test
  void aHeldFundIsNoLongerNamedOnceItsLimitRowIsAdded() {
    givenAHoldingWithoutALimitRow(TUK75, 2_950_000);
    insertPositionLimit("TUK75", HELD_WITHOUT_A_LIMIT_ROW, "Emerging markets fund", 29.65, 30.0);

    limitCheckNotifier.notify(limitCheckService.runChecksForFunds(List.of(TUK75)));

    then(notificationService)
        .should()
        .sendMessage("✅ Limit check completed: TUK75 within limits on 2026-03-02", INVESTMENT);
  }

  @Test
  void
      aHeldFundWithNoLimitRowAboveTheLegalCapIsPostedAsAWarningNamingItsWeightAndTheCapNotAsAHardBreach() {
    givenAHoldingWithoutALimitRow(TUK75, 3_040_000);

    limitCheckNotifier.notify(limitCheckService.runChecksForFunds(List.of(TUK75)));

    then(notificationService)
        .should()
        .sendMessage(
            """
            ⚠️ LIMIT BREACH DETECTED

            ⚠️ [SOFT] POSITION TUK75 2026-03-02: Emerging markets fund (IE000QWCYQT0)=30.4000%, \
            no limit row, legal cap=30%""",
            INVESTMENT);
  }

  @Test
  void anOverdraftIsALiabilitySoANegativeBankBalanceDoesNotLowerTheGrossAssetValue() {
    insertPositionLimit("TUK75", INDEX_FUND, "Index fund", 29.65, 30.0);
    insertFundPosition("TUK75", NAV_DATE, "SECURITY", INDEX_FUND, 3_240_000);
    insertFundPosition("TUK75", NAV_DATE, "SECURITY", OTHER_FUND, 6_760_000);
    insertFundPosition("TUK75", NAV_DATE, "CASH", "CASH_ACCOUNT", -500_000);
    var published = UUID.randomUUID();
    insertNavReportRow(published, PUBLISHED_AT, "SECURITY", INDEX_FUND, 3_240_000);
    insertNavReportRow(published, PUBLISHED_AT, "SECURITY", OTHER_FUND, 6_760_000);
    insertNavReportRow(published, PUBLISHED_AT, "CASH", null, -500_000);
    insertNavReportRow(published, PUBLISHED_AT, "RECEIVABLES", null, 800_000);
    insertNavReportRow(published, PUBLISHED_AT, "LIABILITY", null, -200_000);
    insertNavReportRow(published, PUBLISHED_AT, "UNITS", null, 10_100_000);

    assertThat(positionBreach(INDEX_FUND))
        .usingRecursiveComparison()
        .withComparatorForType(BigDecimal::compareTo, BigDecimal.class)
        .isEqualTo(
            new PositionBreach(
                TUK75,
                INDEX_FUND,
                "Index fund",
                new BigDecimal("30.00"),
                new BigDecimal("29.65"),
                new BigDecimal("30"),
                SOFT,
                LIMIT_ROW));
  }

  @Test
  void thePositionEventRecordsTheGrossAssetValueTheSharesWereMeasuredAgainst() {
    insertFundWithLiabilities(3_040_000);

    limitCheckService.runChecks();
    entityManager.flush();
    entityManager.clear();

    var positionEvent =
        limitCheckEventRepository.findByFundAndCheckDate(TUK75, NAV_DATE).stream()
            .filter(event -> event.getCheckType() == CheckType.POSITION)
            .findFirst()
            .orElseThrow();
    assertThat(new BigDecimal(positionEvent.getResult().get("grossAssetValue").toString()))
        .isEqualByComparingTo("10000000");
  }

  @Test
  void theGrossAssetValueIgnoresANavHeldForReviewThatSebDoesNotHave() {
    insertFundWithLiabilities(3_040_000);
    var heldForReview = UUID.randomUUID();
    insertNavReportRow(heldForReview, null, "SECURITY", INDEX_FUND, 3_040_000);
    insertNavReportRow(heldForReview, null, "CASH", null, 90_000_000);

    assertThat(positionBreach(INDEX_FUND))
        .usingRecursiveComparison()
        .withComparatorForType(BigDecimal::compareTo, BigDecimal.class)
        .isEqualTo(
            new PositionBreach(
                TUK75,
                INDEX_FUND,
                "Index fund",
                new BigDecimal("30.40"),
                new BigDecimal("29.65"),
                new BigDecimal("30"),
                HARD,
                LIMIT_ROW));
  }

  @Test
  void withoutAPublishedNavThereIsNoGrossAssetValueSoTheFundIsReportedNotChecked() {
    insertPositionLimit("TUK75", INDEX_FUND, "Index fund", 29.65, 30.0);
    insertFundPosition("TUK75", NAV_DATE, "SECURITY", INDEX_FUND, 2_990_000);
    insertFundPosition("TUK75", NAV_DATE, "CASH", "CASH_ACCOUNT", 60_000);
    insertNavReportRow(UUID.randomUUID(), null, "SECURITY", INDEX_FUND, 2_990_000);

    assertThatThrownBy(() -> limitCheckService.runChecksForFunds(List.of(TUK75)))
        .isInstanceOfSatisfying(
            LimitCheckPartialFailureException.class,
            failure -> {
              assertThat(failure.getPartialRun().results()).isEmpty();
              assertThat(failure.getPartialRun().fundsNotChecked()).containsExactly(TUK75);
            });
    assertThat(limitCheckEventRepository.findByFundAndCheckDate(TUK75, NAV_DATE)).isEmpty();
  }

  @Test
  void aGrossAssetValueThatIsNotPositiveMeasuresNoShareSoTheFundIsReportedNotChecked() {
    insertPositionLimit("TUK75", INDEX_FUND, "Index fund", 29.65, 30.0);
    insertFundPosition("TUK75", NAV_DATE, "SECURITY", INDEX_FUND, 3_040_000);
    var published = UUID.randomUUID();
    insertNavReportRow(published, PUBLISHED_AT, "SECURITY", INDEX_FUND, 3_040_000);
    insertNavReportRow(published, PUBLISHED_AT, "RECEIVABLES", null, -3_100_000);

    assertThatThrownBy(() -> limitCheckService.runChecksForFunds(List.of(TUK75)))
        .isInstanceOfSatisfying(
            LimitCheckPartialFailureException.class,
            failure -> {
              assertThat(failure.getPartialRun().results()).isEmpty();
              assertThat(failure.getPartialRun().fundsNotChecked()).containsExactly(TUK75);
            });
    assertThat(limitCheckEventRepository.findByFundAndCheckDate(TUK75, NAV_DATE)).isEmpty();
  }

  @Test
  void aDayLeftUncheckedForWantOfAPublishedNavStaysAGapUntilTheGapFillChecksItOncePublished() {
    insertPositionLimit("TUK75", INDEX_FUND, "Index fund", 29.65, 30.0);
    insertFundPosition("TUK75", NAV_DATE, "SECURITY", INDEX_FUND, 2_990_000);
    insertFundPosition("TUK75", NAV_DATE, "CASH", "CASH_ACCOUNT", 60_000);
    var heldForReview = UUID.randomUUID();
    insertNavReportRow(heldForReview, null, "SECURITY", INDEX_FUND, 2_990_000);
    insertNavReportRow(heldForReview, null, "CASH", null, 7_010_000);
    var lookback = LimitCheckJob.GAP_LOOKBACK_DAYS;

    var whileHeld = limitCheckService.fillGaps(limitCheckService.gapDates(lookback), lookback);

    assertThat(whileHeld.unfilledGaps())
        .extracting(UnfilledGap::fund, UnfilledGap::checkDate)
        .containsExactly(tuple(TUK75, NAV_DATE));
    assertThat(limitCheckService.gapDates(lookback)).containsEntry(TUK75, List.of(NAV_DATE));

    publish(heldForReview);
    var oncePublished = limitCheckService.fillGaps(limitCheckService.gapDates(lookback), lookback);
    entityManager.flush();

    assertThat(oncePublished.unfilledGaps()).isEmpty();
    assertThat(oncePublished.results())
        .singleElement()
        .extracting(LimitCheckResult::fund, LimitCheckResult::checkDate)
        .containsExactly(TUK75, NAV_DATE);
    assertThat(limitCheckService.gapDates(lookback)).doesNotContainKey(TUK75);
  }

  @Test
  @Sql({
    "classpath:db/snapshots/transaction-pipeline/TKF100_2026-02-10.sql",
    "classpath:db/snapshots/transaction-pipeline/TKF100_2026-02-10_registry.sql"
  })
  void
      onASwitchDayABuyIsCappedAtTheHardLimitOfTheNav_whileTheDailyCheckOnTheGrossAssetValueFindsNoBreach() {
    ClockHolder.setClock(SWITCH_DAY_MORNING);
    var navOnceTheTradesSettle = givenASwitchDayWhosePurchasesAreStillUnpaid();
    var command =
        transactionCommandRepository.save(
            TransactionCommand.builder()
                .fund(TKF100)
                .mode(TransactionMode.BUY)
                .asOfDate(SWITCH_DAY)
                .build());

    transactionPreparationService.processCommand(command, refreshed());

    var developedWorldBuy =
        transactionOrderRepository.findByBatchId(command.getBatchId()).stream()
            .filter(order -> order.getInstrumentIsin().equals(INDEX_FUND))
            .map(TransactionOrder::getOrderAmount)
            .findFirst()
            .orElseThrow();
    assertThat(
            DEVELOPED_WORLD_HELD.add(developedWorldBuy).divide(navOnceTheTradesSettle, 6, HALF_UP))
        .isLessThanOrEqualTo(DEVELOPED_WORLD_HARD_LIMIT)
        .isGreaterThan(new BigDecimal("0.1598"));
    var dailyCheck = limitCheckService.checkFund(TKF100, SWITCH_DAY).positionBreaches();
    assertThat(dailyCheck).extracting(PositionBreach::severity).containsOnly(OK);
    assertThat(dailyCheck)
        .filteredOn(breach -> breach.isin().equals(INDEX_FUND))
        .singleElement()
        .extracting(PositionBreach::actualPercent)
        .satisfies(percent -> assertThat(percent).isEqualByComparingTo("11.3208"));
  }

  private BigDecimal givenASwitchDayWhosePurchasesAreStillUnpaid() {
    jdbcClient
        .sql(
            """
            UPDATE investment_fund_position SET market_value = :cash
            WHERE fund_code = 'TKF100' AND nav_date = :navDate AND account_type = 'CASH'
            """)
        .param("cash", BigDecimal.valueOf(CASH_WITH_THE_SWITCHED_IN_MONEY))
        .param("navDate", SWITCH_DAY)
        .update();
    jdbcClient
        .sql(
            """
            INSERT INTO investment_fund_position
            (nav_date, fund_code, account_type, account_name, market_value, currency, created_at)
            VALUES (:navDate, 'TKF100', 'LIABILITY', 'Total payables of unsettled transactions',
             :payable, 'EUR', CURRENT_TIMESTAMP)
            """)
        .param("navDate", SWITCH_DAY)
        .param("payable", BigDecimal.valueOf(UNPAID_SWITCH_DAY_PURCHASES))
        .update();
    jdbcClient
        .sql("UPDATE investment_position_limit SET label = isin WHERE fund_code = 'TKF100'")
        .update();
    copyTheTkf100LimitVersionInForceTo(SWITCH_DAY, INDEX_FUND);
    insertPositionLimit(
        "TKF100",
        INDEX_FUND,
        "Developed World lowered under its model weight",
        14.0,
        16.0,
        SWITCH_DAY);
    var published = UUID.randomUUID();
    var securities =
        jdbcClient
            .sql(
                """
                SELECT account_id, market_value FROM investment_fund_position
                WHERE fund_code = 'TKF100' AND nav_date = :navDate AND account_type = 'SECURITY'
                """)
            .param("navDate", SWITCH_DAY)
            .query((rs, rowNum) -> Map.entry(rs.getString(1), rs.getBigDecimal(2)))
            .list();
    securities.forEach(
        security ->
            insertNavReportRow(
                TKF100,
                SWITCH_DAY,
                published,
                PUBLISHED_AT,
                "SECURITY",
                security.getKey(),
                security.getValue().longValueExact()));
    insertNavReportRow(
        TKF100, SWITCH_DAY, published, PUBLISHED_AT, "CASH", null, CASH_WITH_THE_SWITCHED_IN_MONEY);
    insertNavReportRow(
        TKF100,
        SWITCH_DAY,
        published,
        PUBLISHED_AT,
        "LIABILITY",
        null,
        UNPAID_SWITCH_DAY_PURCHASES);
    return securities.stream()
        .map(Map.Entry::getValue)
        .reduce(BigDecimal.valueOf(CASH_WITH_THE_SWITCHED_IN_MONEY), BigDecimal::add)
        .add(BigDecimal.valueOf(UNPAID_SWITCH_DAY_PURCHASES));
  }

  private void publish(UUID calculationId) {
    jdbcClient
        .sql("UPDATE nav_report SET published_at = :publishedAt WHERE calculation_id = :id")
        .param("publishedAt", Timestamp.from(PUBLISHED_AT))
        .param("id", calculationId)
        .update();
  }

  private PositionBreach positionBreach(String isin) {
    return positionBreach(TUK75, isin);
  }

  private PositionBreach positionBreach(TulevaFund fund, String isin) {
    return limitCheckService.runChecks().results().stream()
        .filter(result -> result.fund() == fund)
        .findFirst()
        .orElseThrow()
        .positionBreaches()
        .stream()
        .filter(breach -> breach.isin().equals(isin))
        .findFirst()
        .orElseThrow();
  }

  private void givenAHoldingWithoutALimitRow(TulevaFund fund, long heldValue) {
    var cash = 10_000_000 - heldValue;
    jdbcClient
        .sql(
            """
            INSERT INTO investment_fund_position
            (nav_date, fund_code, account_type, account_name, account_id, market_value)
            VALUES (:navDate, :fund, 'SECURITY', 'Emerging markets fund', :isin, :marketValue)
            """)
        .param("navDate", NAV_DATE)
        .param("fund", fund.getCode())
        .param("isin", HELD_WITHOUT_A_LIMIT_ROW)
        .param("marketValue", BigDecimal.valueOf(heldValue))
        .update();
    insertFundPosition(fund.getCode(), NAV_DATE, "CASH", "CASH_ACCOUNT", cash);
    var published = UUID.randomUUID();
    insertNavReportRow(
        fund, NAV_DATE, published, PUBLISHED_AT, "SECURITY", HELD_WITHOUT_A_LIMIT_ROW, heldValue);
    insertNavReportRow(fund, NAV_DATE, published, PUBLISHED_AT, "CASH", null, cash);
  }

  private void insertFundWithLiabilities(long indexFundValue) {
    insertPositionLimit("TUK75", INDEX_FUND, "Index fund", 29.65, 30.0);
    var otherFundValue = 9_900_000 - indexFundValue;
    insertFundPosition("TUK75", NAV_DATE, "SECURITY", INDEX_FUND, indexFundValue);
    insertFundPosition("TUK75", NAV_DATE, "SECURITY", OTHER_FUND, otherFundValue);
    insertFundPosition("TUK75", NAV_DATE, "CASH", "CASH_ACCOUNT", 60_000);
    var published = UUID.randomUUID();
    insertNavReportRow(published, PUBLISHED_AT, "SECURITY", INDEX_FUND, indexFundValue);
    insertNavReportRow(published, PUBLISHED_AT, "SECURITY", OTHER_FUND, otherFundValue);
    insertNavReportRow(published, PUBLISHED_AT, "CASH", null, 60_000);
    insertNavReportRow(published, PUBLISHED_AT, "RECEIVABLES", null, 40_000);
    insertNavReportRow(published, PUBLISHED_AT, "LIABILITY", null, -250_000);
    insertNavReportRow(published, PUBLISHED_AT, "LIABILITY_FEE", null, -50_000);
    insertNavReportRow(published, PUBLISHED_AT, "UNITS", null, 9_700_000);
  }

  private void insertTuk75Data() {
    record Security(String isin, String label, long marketValue, double soft, double hard) {}

    var securities =
        new Security[] {
          new Security("IE00BFG1TM61", "iShares Developed World Screened", 2_899_000, 29.65, 30.0),
          new Security("IE0009FT4LX4", "CCF Developed World Screened", 2_914_000, 29.65, 30.0),
          new Security("IE00BFNM3G45", "iShares MSCI USA Screened", 2_203_000, 24.18, 25.99),
          new Security("IE00BFNM3D14", "iShares MSCI Europe Screened", 780_000, 8.13, 8.74),
          new Security("IE00BFNM3L97", "iShares MSCI Japan Screened", 87_000, 0.86, 0.92),
          new Security("IE00BKPTWY98", "iShares EM Screened", 1_095_000, 10.70, 11.50),
        };

    var published = UUID.randomUUID();
    for (var s : securities) {
      insertFundPosition("TUK75", NAV_DATE, "SECURITY", s.isin, s.marketValue);
      insertPositionLimit("TUK75", s.isin, s.label, s.soft, s.hard);
      insertNavReportRow(published, PUBLISHED_AT, "SECURITY", s.isin, s.marketValue);
    }

    insertFundPosition("TUK75", NAV_DATE, "CASH", "CASH_ACCOUNT", 25_000);
    insertFundPosition("TUK75", NAV_DATE, "LIABILITY", "LIABILITY_ACCOUNT", -3_000);
    insertNavReportRow(published, PUBLISHED_AT, "CASH", null, 25_000);
    insertNavReportRow(published, PUBLISHED_AT, "LIABILITY", null, -3_000);
    insertNavReportRow(published, PUBLISHED_AT, "UNITS", null, 10_000_000);

    insertFundLimit("TUK75", 5_000, 3_000, 10_000);
  }

  private LimitCheckEvent storedProviderResult(TulevaFund fund, LocalDate checkDate) {
    return LimitCheckEvent.builder()
        .fund(fund)
        .checkDate(checkDate)
        .checkType(CheckType.PROVIDER)
        .breachesFound(true)
        .result(
            Map.of(
                "breaches",
                List.of(Map.of("fund", fund.name(), "provider", "ISHARES", "severity", "SOFT"))))
        .build();
  }

  @SuppressWarnings("unchecked")
  private Map<String, Object> storedFreeCashBreach(TulevaFund fund) {
    return (Map<String, Object>)
        limitCheckEventRepository.findByFundAndCheckDate(fund, NAV_DATE).stream()
            .filter(event -> event.getCheckType() == CheckType.FREE_CASH)
            .findFirst()
            .orElseThrow()
            .getResult()
            .get("breach");
  }

  private Map<String, BigDecimal> amounts(Map<String, Object> breach) {
    return breach.entrySet().stream()
        .filter(entry -> !entry.getKey().equals("fund") && !entry.getKey().equals("severity"))
        .collect(
            Collectors.toMap(
                Map.Entry::getKey, entry -> new BigDecimal(entry.getValue().toString())));
  }

  private void persistPendingOrder(
      TransactionBatch batch,
      TransactionType transactionType,
      OrderStatus orderStatus,
      LocalDate expectedSettlementDate,
      long orderAmount) {
    transactionOrderRepository.save(
        TransactionOrder.builder()
            .batch(batch)
            .fund(TUK75)
            .instrumentIsin("IE00BFG1TM61")
            .transactionType(transactionType)
            .instrumentType(ETF)
            .orderVenue(SEB)
            .orderStatus(orderStatus)
            .orderAmount(BigDecimal.valueOf(orderAmount))
            .expectedSettlementDate(expectedSettlementDate)
            .createdAt(NAV_DATE.atTime(12, 0).toInstant(ZoneOffset.UTC))
            .build());
  }

  private void storeCustodianValue(String isin, BigDecimal marketValue) {
    jdbcClient
        .sql(
            """
            UPDATE investment_fund_position SET market_value = :marketValue
            WHERE fund_code = 'TUK75' AND nav_date = :navDate AND account_id = :isin
            """)
        .param("marketValue", marketValue)
        .param("navDate", NAV_DATE)
        .param("isin", isin)
        .update();
  }

  private BigDecimal storedCustodianValue(String isin) {
    return jdbcClient
        .sql(
            """
            SELECT market_value FROM investment_fund_position
            WHERE fund_code = 'TUK75' AND nav_date = :navDate AND account_id = :isin
            """)
        .param("navDate", NAV_DATE)
        .param("isin", isin)
        .query(BigDecimal.class)
        .single();
  }

  private void insertFundPosition(
      String fund, LocalDate navDate, String accountType, String accountId, long marketValue) {
    jdbcClient
        .sql(
            """
            INSERT INTO investment_fund_position
            (nav_date, fund_code, account_type, account_name, account_id, market_value)
            VALUES (:navDate, :fund, :accountType, :accountId, :accountId, :marketValue)
            """)
        .param("navDate", navDate)
        .param("fund", fund)
        .param("accountType", accountType)
        .param("accountId", accountId)
        .param("marketValue", BigDecimal.valueOf(marketValue))
        .update();
  }

  private void copyTheTkf100LimitVersionInForceTo(LocalDate effectiveDate, String exceptIsin) {
    jdbcClient
        .sql(
            """
            INSERT INTO investment_position_limit
            (effective_date, fund_code, isin, label, soft_limit_percent, hard_limit_percent)
            SELECT :effectiveDate, fund_code, isin, label, soft_limit_percent, hard_limit_percent
            FROM investment_position_limit
            WHERE fund_code = 'TKF100' AND isin <> :exceptIsin
            AND effective_date = (SELECT max(effective_date) FROM investment_position_limit
                                  WHERE fund_code = 'TKF100' AND effective_date < :effectiveDate)
            """)
        .param("effectiveDate", effectiveDate)
        .param("exceptIsin", exceptIsin)
        .update();
  }

  private void insertPositionLimit(
      String fund, String isin, String label, double softPercent, double hardPercent) {
    insertPositionLimit(fund, isin, label, softPercent, hardPercent, LocalDate.of(2025, 6, 30));
  }

  private void insertPositionLimit(
      String fund,
      String isin,
      String label,
      double softPercent,
      double hardPercent,
      LocalDate effectiveDate) {
    jdbcClient
        .sql(
            """
            INSERT INTO investment_position_limit
            (effective_date, fund_code, isin, label, soft_limit_percent, hard_limit_percent)
            VALUES (:effectiveDate, :fund, :isin, :label, :soft, :hard)
            """)
        .param("effectiveDate", effectiveDate)
        .param("fund", fund)
        .param("isin", isin)
        .param("label", label)
        .param("soft", BigDecimal.valueOf(softPercent))
        .param("hard", BigDecimal.valueOf(hardPercent))
        .update();
  }

  private void insertFundLimit(
      String fund, double reserveSoft, double reserveHard, double maxFreeCash) {
    jdbcClient
        .sql(
            """
            INSERT INTO investment_fund_limit
            (effective_date, fund_code, reserve_soft, reserve_hard, max_free_cash)
            VALUES (:effectiveDate, :fund, :reserveSoft, :reserveHard, :maxFreeCash)
            """)
        .param("effectiveDate", LocalDate.of(2025, 6, 30))
        .param("fund", fund)
        .param("reserveSoft", BigDecimal.valueOf(reserveSoft))
        .param("reserveHard", BigDecimal.valueOf(reserveHard))
        .param("maxFreeCash", BigDecimal.valueOf(maxFreeCash))
        .update();
  }

  private void insertNavReportRow(
      UUID calculationId,
      @Nullable Instant publishedAt,
      String accountType,
      @Nullable String accountId,
      long marketValue) {
    insertNavReportRow(
        TUK75, NAV_DATE, calculationId, publishedAt, accountType, accountId, marketValue);
  }

  private void insertNavReportRow(
      TulevaFund fund,
      LocalDate navDate,
      UUID calculationId,
      @Nullable Instant publishedAt,
      String accountType,
      @Nullable String accountId,
      long marketValue) {
    jdbcClient
        .sql(
            """
            INSERT INTO nav_report
            (nav_date, fund_code, account_type, account_name, account_id, market_value,
             calculation_id, published_at)
            VALUES (:navDate, :fundCode, :accountType, :accountName, :accountId, :marketValue,
             :calculationId, :publishedAt)
            """)
        .param("navDate", navDate)
        .param("fundCode", fund.getCode())
        .param("accountType", accountType)
        .param(
            "accountName", accountType.equals("UNITS") ? "Total outstanding units:" : accountType)
        .param("accountId", accountId)
        .param("marketValue", BigDecimal.valueOf(marketValue))
        .param("calculationId", calculationId)
        .param("publishedAt", publishedAt == null ? null : Timestamp.from(publishedAt))
        .update();
  }
}
