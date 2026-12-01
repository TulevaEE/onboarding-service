package ee.tuleva.onboarding.investment.check.fee;

import static ee.tuleva.onboarding.tulevafund.TulevaFund.TKF100;
import static ee.tuleva.onboarding.tulevafund.TulevaFund.TUK00;
import static ee.tuleva.onboarding.tulevafund.TulevaFund.TUK75;
import static ee.tuleva.onboarding.tulevafund.TulevaFund.TUV100;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

import ee.tuleva.onboarding.config.SharedIntegrationContext;
import ee.tuleva.onboarding.investment.fees.FeeCalculationService;
import ee.tuleva.onboarding.ledger.FundBankLedger;
import ee.tuleva.onboarding.ledger.NavFeeAccrualLedger;
import ee.tuleva.onboarding.ledger.SavingsFundLedger;
import ee.tuleva.onboarding.ledger.UnderlyingFundFeeMoves;
import ee.tuleva.onboarding.notification.OperationsNotificationService;
import ee.tuleva.onboarding.tulevafund.TulevaFund;
import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.annotation.Transactional;

@SpringBootTest
@SharedIntegrationContext
@Transactional
class FeeSettlementCheckIntegrationTest {

  private static final ZoneId ESTONIAN_ZONE = ZoneId.of("Europe/Tallinn");
  private static final LocalDate MAY = LocalDate.of(2026, 5, 1);
  private static final LocalDate LAST_DAY_OF_MAY = LocalDate.of(2026, 5, 31);
  private static final LocalDate FIRST_DAY_OF_JUNE = LocalDate.of(2026, 6, 1);
  private static final LocalDate THIRD_BUSINESS_DAY_OF_JUNE = LocalDate.of(2026, 6, 3);
  private static final LocalDate NOVEMBER = LocalDate.of(2026, 11, 1);
  private static final LocalDate NOVEMBER_30 = LocalDate.of(2026, 11, 30);
  private static final LocalDate DECEMBER_1 = LocalDate.of(2026, 12, 1);
  private static final LocalDate DECEMBER_2 = LocalDate.of(2026, 12, 2);
  private static final BigDecimal NOVEMBER_FEE = new BigDecimal("6849.32");
  private static final BigDecimal TWO_DECEMBER_DAYS_FEE = new BigDecimal("13698.63");
  private static final LocalDate OCTOBER_30 = LocalDate.of(2026, 10, 30);
  private static final LocalDate OCTOBER_31 = LocalDate.of(2026, 10, 31);
  private static final LocalDate NOVEMBER_2 = LocalDate.of(2026, 11, 2);
  private static final LocalDate NOVEMBER_3 = LocalDate.of(2026, 11, 3);
  private static final BigDecimal BASE_VALUE = new BigDecimal("1000000000");
  private static final BigDecimal CORRECTION = new BigDecimal("13.32");
  private static final List<TulevaFund> PENSION_FUNDS = List.of(TUK75, TUK00, TUV100);

  @Autowired private FeeCheckService feeCheckService;
  @Autowired private FeeCalculationService feeCalculationService;
  @Autowired private NavFeeAccrualLedger navFeeAccrualLedger;
  @Autowired private JdbcClient jdbcClient;
  @Autowired private FundBankLedger fundBankLedger;
  @Autowired private UnderlyingFundFeeMoves underlyingFundFeeMoves;
  @Autowired private SavingsFundLedger savingsFundLedger;

  @Autowired private OperationsNotificationService notificationService;

  @BeforeEach
  void setUp() {
    insertFeeRates();
    insertDepotFeeTiers();
  }

  @Test
  void aCleanlySettledMonthPasses() {
    accrueFor(LAST_DAY_OF_MAY);
    accrueFor(FIRST_DAY_OF_JUNE);

    runMonthlyChecks();

    var event = findEvent("SETTLEMENT_COMPLETENESS", "MANAGEMENT");
    assertThat(event.get("severity")).isEqualTo("PASS");
    assertThat(event.get("deviation_found")).isEqualTo(false);
    assertThat(event.get("fee_month")).isNotNull();
  }

  // The real 2026-05 incident: the correction was posted after the month had already been settled,
  // so the duplicate-reference guard dropped the re-settlement with nothing but an INFO log.
  @Test
  void aCorrectionPostedAfterSettlementLeavesAResidualInTheClosedMonth() {
    accrueFor(LAST_DAY_OF_MAY);
    accrueFor(FIRST_DAY_OF_JUNE);

    insertManagementFeeCorrection(LocalDate.of(2026, 5, 19), CORRECTION);

    runMonthlyChecks();

    var event = findEvent("SETTLEMENT_COMPLETENESS", "MANAGEMENT");
    assertThat(event.get("severity")).isEqualTo("FAIL");
    assertThat((BigDecimal) event.get("deviation_amount")).isEqualByComparingTo(CORRECTION);
  }

  @Test
  void anOrphanSettlementLeftAfterAccrualsWereDeletedIsDetected() {
    accrueFor(LAST_DAY_OF_MAY);
    accrueFor(FIRST_DAY_OF_JUNE);

    deleteFeeAccrualLedgerTransactionsFrom(TUK75, MAY);

    runMonthlyChecks();

    assertThat(findEvent("SETTLEMENT_COMPLETENESS", "MANAGEMENT").get("severity"))
        .isEqualTo("FAIL");
  }

  private void deleteFeeAccrualLedgerTransactionsFrom(TulevaFund fund, LocalDate fromDate) {
    Instant cutoff = fromDate.atTime(9, 0).atZone(ESTONIAN_ZONE).toInstant();
    jdbcClient
        .sql(
            """
            DELETE FROM ledger.entry
            WHERE transaction_id IN (
              SELECT id FROM ledger.transaction
              WHERE transaction_type = 'FEE_ACCRUAL'
                AND CAST(metadata AS VARCHAR) LIKE :fundPattern
                AND transaction_date >= :cutoff)
            """)
        .param("fundPattern", "%\"fund\":%\"" + fund.name() + "\"%")
        .param("cutoff", Timestamp.from(cutoff))
        .update();
    jdbcClient
        .sql(
            """
            DELETE FROM ledger.transaction
            WHERE transaction_type = 'FEE_ACCRUAL'
              AND CAST(metadata AS VARCHAR) LIKE :fundPattern
              AND transaction_date >= :cutoff
            """)
        .param("fundPattern", "%\"fund\":%\"" + fund.name() + "\"%")
        .param("cutoff", Timestamp.from(cutoff))
        .update();
  }

  @Test
  void aMonthNotYetCrossedIsNotRunRatherThanAFailure() {
    accrueFor(LAST_DAY_OF_MAY);

    runMonthlyChecks();

    var event = findEvent("SETTLEMENT_COMPLETENESS", "MANAGEMENT");
    assertThat(event.get("severity")).isEqualTo("NOT_RUN");
    assertThat(event.get("deviation_found")).isEqualTo(false);
  }

  @Test
  void monthlyEventsCarryTheFeeMonthSoEachMonthDiffsOnItsOwnHistory() {
    accrueFor(LAST_DAY_OF_MAY);
    accrueFor(FIRST_DAY_OF_JUNE);

    runMonthlyChecks();

    assertThat(findEvent("SETTLEMENT_COMPLETENESS", "MANAGEMENT").get("fee_month").toString())
        .isEqualTo(MAY.toString());
  }

  @Test
  void everyPensionFundsDebitMatchingItsMonthPassesTheMorningAfter() {
    PENSION_FUNDS.forEach(
        fund -> {
          accrueNovember30And(fund, DECEMBER_1);
          insertManagementFeePayment(fund, DECEMBER_1, NOVEMBER_FEE);
        });

    feeCheckService.runDailyChecks(PENSION_FUNDS, DECEMBER_2);

    assertThat(PENSION_FUNDS)
        .extracting(fund -> severityOf(fund, "CASH_SETTLEMENT_OBSERVED", "MANAGEMENT"))
        .containsOnly("PASS");
  }

  @Test
  void noDebitByTheDueDateWarnsTheMorningAfter() {
    accrueNovember30And(TKF100, DECEMBER_1);

    feeCheckService.runDailyChecks(List.of(TKF100), DECEMBER_2);

    assertThat(severityOf(TKF100, "CASH_SETTLEMENT_OBSERVED", "MANAGEMENT")).isEqualTo("WARNING");
  }

  @Test
  void aDebitTwoCentsAwayFromItsMonthStillPasses() {
    accrueNovember30And(TKF100, DECEMBER_1);
    insertManagementFeePayment(TKF100, DECEMBER_1, NOVEMBER_FEE.add(new BigDecimal("0.02")));

    feeCheckService.runDailyChecks(List.of(TKF100), DECEMBER_2);

    assertThat(severityOf(TKF100, "CASH_SETTLEMENT_OBSERVED", "MANAGEMENT")).isEqualTo("PASS");
  }

  @Test
  void aDebitThreeCentsAwayFromItsMonthWarns() {
    accrueNovember30And(TKF100, DECEMBER_1);
    insertManagementFeePayment(TKF100, DECEMBER_1, NOVEMBER_FEE.add(new BigDecimal("0.03")));

    feeCheckService.runDailyChecks(List.of(TKF100), DECEMBER_2);

    assertThat(severityOf(TKF100, "CASH_SETTLEMENT_OBSERVED", "MANAGEMENT")).isEqualTo("WARNING");
  }

  @Test
  void twoDebitsThatTogetherPayTheMonthPass() {
    accrueNovember30And(TKF100, DECEMBER_1);
    var part = new BigDecimal("4000.00");
    insertManagementFeePayment(TKF100, DECEMBER_1, part);
    insertManagementFeePayment(TKF100, DECEMBER_1, NOVEMBER_FEE.subtract(part));

    feeCheckService.runDailyChecks(List.of(TKF100), DECEMBER_2);

    assertThat(severityOf(TKF100, "CASH_SETTLEMENT_OBSERVED", "MANAGEMENT")).isEqualTo("PASS");
  }

  @Test
  void aMonthStillWaitingForItsDebitIsNotRunAndPassesOnceTheDebitSettlesIt() {
    accrueNovember30And(TUK75, DECEMBER_1);

    feeCheckService.runMonthlyChecks(List.of(TUK75), List.of(NOVEMBER), DECEMBER_1);
    var beforeTheDebit = findEvent("SETTLEMENT_COMPLETENESS", "MANAGEMENT").get("severity");
    insertManagementFeePayment(TUK75, DECEMBER_1, NOVEMBER_FEE);
    accrueFor(TUK75, DECEMBER_2);
    feeCheckService.runMonthlyChecks(List.of(TUK75), List.of(NOVEMBER), DECEMBER_2);

    assertThat(beforeTheDebit).isEqualTo("NOT_RUN");
    assertThat(findEvent("SETTLEMENT_COMPLETENESS", "MANAGEMENT").get("severity"))
        .isEqualTo("PASS");
  }

  @Test
  void aBrTasudPaymentMovedOffTheManagementFeeNoLongerPaysTheMonthItHadCleared() {
    assertTakingTheBrTasudPaymentOffTheManagementFeeReopensTheMonthItCleared(
        reference ->
            underlyingFundFeeMoves.move(
                underlyingFundFeeMoves.findManagementFeePayments(TUK75).getFirst()));
  }

  @Test
  void aBrTasudPaymentAdjustedByHandOffTheManagementFeeNoLongerPaysTheMonthItHadCleared() {
    assertTakingTheBrTasudPaymentOffTheManagementFeeReopensTheMonthItCleared(
        reference ->
            savingsFundLedger.recordAdjustment(
                "UNDERLYING_FUND_MANAGEMENT_FEE:TUK75",
                null,
                "MANAGEMENT_FEE:TUK75",
                null,
                NOVEMBER_FEE,
                reference,
                "BR tasud moved by hand",
                "test"));
  }

  private void assertTakingTheBrTasudPaymentOffTheManagementFeeReopensTheMonthItCleared(
      Consumer<UUID> takeOffTheManagementFee) {
    accrueFor(TUK75, NOVEMBER_30);
    var reference = UUID.randomUUID();
    fundBankLedger.recordManagementFeePayment(
        TUK75, NOVEMBER_FEE, reference, "BR tasud TUK75", DECEMBER_1);
    var whileBookedAsTheManagementFee =
        feeCalculationService.calculateFeesForNav(TUK75, DECEMBER_1, BASE_VALUE, null);
    var settledWhileBookedAsTheManagementFee = managementFeeSettledOnTheLedger();

    takeOffTheManagementFee.accept(reference);
    var afterTheMove =
        feeCalculationService.calculateFeesForNav(TUK75, DECEMBER_2, BASE_VALUE, null);
    feeCheckService.runDailyChecks(List.of(TUK75), DECEMBER_2);

    assertThat(whileBookedAsTheManagementFee.managementFeeAccrual())
        .isEqualByComparingTo(NOVEMBER_FEE);
    assertThat(settledWhileBookedAsTheManagementFee).isEqualByComparingTo(NOVEMBER_FEE);
    assertThat(afterTheMove.managementFeeAccrual())
        .isEqualByComparingTo(NOVEMBER_FEE.add(TWO_DECEMBER_DAYS_FEE));
    assertThat(managementFeeSettledOnTheLedger()).isEqualByComparingTo(BigDecimal.ZERO);
    assertThat(severityOf(TUK75, "CASH_SETTLEMENT_OBSERVED", "MANAGEMENT")).isEqualTo("WARNING");
  }

  @Test
  void aMonthItsDebitClearedFailsWhileTheLedgerHasNotSettledIt() {
    accrueNovember30And(TUK75, DECEMBER_1);
    insertManagementFeePayment(TUK75, DECEMBER_1, NOVEMBER_FEE);

    feeCheckService.runMonthlyChecks(List.of(TUK75), List.of(NOVEMBER), DECEMBER_2);

    assertThat(findEvent("SETTLEMENT_COMPLETENESS", "MANAGEMENT").get("severity"))
        .isEqualTo("FAIL");
  }

  @Test
  void aCorrectionToAMonthReleasedBeforeTheFirstHeldOneIsReleasedOnceMonthsAreHeld() {
    accrueFor(OCTOBER_30);
    accrueFor(NOVEMBER_2);
    insertManagementFeeCorrection(LocalDate.of(2026, 10, 20), CORRECTION);

    accrueFor(NOVEMBER_3);

    assertThat(managementFeeBalanceBefore(NOVEMBER)).isEqualByComparingTo(BigDecimal.ZERO);
    assertThat(settlementsDatedOn(OCTOBER_31))
        .containsExactlyInAnyOrder(new BigDecimal("13698.64"), CORRECTION.negate());
  }

  // A deviation is announced once. The second run, with identical state, must produce no transition
  // rather than repeat itself for as long as the deviation goes unfixed.
  @Test
  void aRepeatedRunWithTheSameStateSendsNothingASecondTime() {
    accrueFor(LAST_DAY_OF_MAY);
    accrueFor(FIRST_DAY_OF_JUNE);
    insertManagementFeeCorrection(LocalDate.of(2026, 5, 19), CORRECTION);

    runMonthlyChecks();
    runMonthlyChecks();

    verify(notificationService, times(1)).sendMessage(any(), any());
  }

  @Test
  void aCleanlySettledMonthSendsNothingAtAll() {
    accrueFor(LAST_DAY_OF_MAY);
    accrueFor(FIRST_DAY_OF_JUNE);

    runMonthlyChecks();

    verifyNoInteractions(notificationService);
  }

  private void accrueNovember30And(TulevaFund fund, LocalDate day) {
    accrueFor(fund, NOVEMBER_30);
    accrueFor(fund, day);
  }

  private void insertManagementFeePayment(TulevaFund fund, LocalDate date, BigDecimal amount) {
    if (!accountExists("MANAGEMENT_FEE:" + fund.name())) {
      insertSystemAccount("MANAGEMENT_FEE:" + fund.name(), "EXPENSE");
    }
    var transactionId = UUID.randomUUID();
    jdbcClient
        .sql(
            """
            INSERT INTO ledger.transaction (id, transaction_type, transaction_date, metadata)
            VALUES (:id, CAST('MANAGEMENT_FEE_PAYMENT' AS ledger.transaction_type), :date,
                    CAST('{"operationType":"MANAGEMENT_FEE_PAYMENT"}' AS jsonb))
            """)
        .param("id", transactionId)
        .param("date", Timestamp.from(instantAt(date)))
        .update();
    insertEntry(transactionId, accountId("MANAGEMENT_FEE:" + fund.name()), amount);
  }

  private void insertSystemAccount(String name, String accountType) {
    jdbcClient
        .sql(
            """
            INSERT INTO ledger.account (id, name, purpose, asset_type, account_type)
            VALUES (:id, :name, CAST('SYSTEM_ACCOUNT' AS ledger.account_purpose),
                    CAST('EUR' AS ledger.asset_type), CAST(:accountType AS ledger.account_type))
            """)
        .param("id", UUID.randomUUID())
        .param("name", name)
        .param("accountType", accountType)
        .update();
  }

  private boolean accountExists(String name) {
    return jdbcClient
            .sql("SELECT COUNT(*) FROM ledger.account WHERE name = :name")
            .param("name", name)
            .query(Integer.class)
            .single()
        > 0;
  }

  private String severityOf(TulevaFund fund, String checkType, String feeScope) {
    return jdbcClient
        .sql(
            """
            SELECT severity FROM investment_fee_check_event
            WHERE fund_code = :fundCode AND check_type = :checkType AND fee_scope = :feeScope
            ORDER BY created_at DESC, id DESC
            """)
        .param("fundCode", fund.name())
        .param("checkType", checkType)
        .param("feeScope", feeScope)
        .query(String.class)
        .list()
        .getFirst();
  }

  private void runMonthlyChecks() {
    feeCheckService.runMonthlyChecks(List.of(TUK75), List.of(MAY), THIRD_BUSINESS_DAY_OF_JUNE);
  }

  private void accrueFor(LocalDate date) {
    accrueFor(TUK75, date);
  }

  private void accrueFor(TulevaFund fund, LocalDate date) {
    feeCalculationService.calculateFeesForNav(fund, date, BASE_VALUE, null);
  }

  private BigDecimal managementFeeSettledOnTheLedger() {
    return jdbcClient
        .sql(
            """
            SELECT COALESCE(SUM(e.amount), 0)
            FROM ledger.entry e
            JOIN ledger.account a ON e.account_id = a.id
            JOIN ledger.transaction t ON e.transaction_id = t.id
            WHERE a.name = 'MANAGEMENT_FEE_ACCRUAL:TUK75'
              AND t.transaction_type = CAST('FEE_SETTLEMENT' AS ledger.transaction_type)
            """)
        .query(BigDecimal.class)
        .single();
  }

  private BigDecimal managementFeeBalanceBefore(LocalDate date) {
    return jdbcClient
        .sql(
            """
            SELECT COALESCE(SUM(e.amount), 0)
            FROM ledger.entry e
            JOIN ledger.account a ON e.account_id = a.id
            JOIN ledger.transaction t ON e.transaction_id = t.id
            WHERE a.name = 'MANAGEMENT_FEE_ACCRUAL:TUK75' AND t.transaction_date < :before
            """)
        .param("before", Timestamp.from(date.atStartOfDay(ESTONIAN_ZONE).toInstant()))
        .query(BigDecimal.class)
        .single();
  }

  private List<BigDecimal> settlementsDatedOn(LocalDate date) {
    return jdbcClient
        .sql(
            """
            SELECT e.amount
            FROM ledger.entry e
            JOIN ledger.account a ON e.account_id = a.id
            JOIN ledger.transaction t ON e.transaction_id = t.id
            WHERE a.name = 'MANAGEMENT_FEE_ACCRUAL:TUK75'
              AND t.transaction_type = CAST('FEE_SETTLEMENT' AS ledger.transaction_type)
              AND t.transaction_date >= :from AND t.transaction_date < :to
            """)
        .param("from", Timestamp.from(date.atStartOfDay(ESTONIAN_ZONE).toInstant()))
        .param("to", Timestamp.from(date.plusDays(1).atStartOfDay(ESTONIAN_ZONE).toInstant()))
        .query(BigDecimal.class)
        .list()
        .stream()
        .map(amount -> amount.setScale(2, java.math.RoundingMode.HALF_UP))
        .toList();
  }

  private void insertManagementFeeCorrection(LocalDate date, BigDecimal amount) {
    var transactionId = UUID.randomUUID();
    jdbcClient
        .sql(
            """
            INSERT INTO ledger.transaction (id, transaction_type, transaction_date, metadata)
            VALUES (:id, CAST('ADJUSTMENT' AS ledger.transaction_type), :date,
                    CAST('{"operationType":"MANAGEMENT_FEE_CORRECTION","fund":"TUK75"}' AS jsonb))
            """)
        .param("id", transactionId)
        .param("date", Timestamp.from(instantAt(date)))
        .update();
    insertEntry(transactionId, accountId("MANAGEMENT_FEE_ACCRUAL:TUK75"), amount);
    insertEntry(transactionId, accountId("NAV_EQUITY:TUK75"), amount.negate());
  }

  private void insertEntry(UUID transactionId, UUID accountId, BigDecimal amount) {
    jdbcClient
        .sql(
            """
            INSERT INTO ledger.entry (id, account_id, transaction_id, amount, asset_type)
            VALUES (:id, :accountId, :transactionId, :amount, CAST('EUR' AS ledger.asset_type))
            """)
        .param("id", UUID.randomUUID())
        .param("accountId", accountId)
        .param("transactionId", transactionId)
        .param("amount", amount)
        .update();
  }

  private UUID accountId(String name) {
    return jdbcClient
        .sql("SELECT id FROM ledger.account WHERE name = :name")
        .param("name", name)
        .query(UUID.class)
        .single();
  }

  private Instant instantAt(LocalDate date) {
    return date.atTime(8, 0).atZone(ESTONIAN_ZONE).toInstant();
  }

  private Map<String, Object> findEvent(String checkType, String feeScope) {
    return jdbcClient
        .sql(
            """
            SELECT severity, deviation_found, deviation_amount, fee_month, result
            FROM investment_fee_check_event
            WHERE fund_code = :fundCode AND check_type = :checkType AND fee_scope = :feeScope
            ORDER BY created_at DESC, id DESC
            """)
        .param("fundCode", TUK75.name())
        .param("checkType", checkType)
        .param("feeScope", feeScope)
        .query()
        .listOfRows()
        .getFirst();
  }

  private void insertFeeRates() {
    for (TulevaFund fund : TulevaFund.values()) {
      jdbcClient
          .sql(
              """
              INSERT INTO investment_fee_rate (fund_code, fee_type, annual_rate, valid_from, created_by)
              VALUES (:fundCode, 'MANAGEMENT', 0.0025, :validFrom, 'TEST')
              """)
          .param("fundCode", fund.name())
          .param("validFrom", LocalDate.of(2025, 1, 1))
          .update();
    }
  }

  private void insertDepotFeeTiers() {
    jdbcClient
        .sql(
            """
            INSERT INTO investment_depot_fee_tier (min_aum, annual_rate, valid_from)
            VALUES (0, 0.01, :validFrom)
            """)
        .param("validFrom", LocalDate.of(2025, 1, 1))
        .update();
  }
}
