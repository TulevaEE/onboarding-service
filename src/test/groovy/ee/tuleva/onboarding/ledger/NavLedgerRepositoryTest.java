package ee.tuleva.onboarding.ledger;

import static ee.tuleva.onboarding.ledger.LedgerAccount.AccountPurpose.USER_ACCOUNT;
import static ee.tuleva.onboarding.ledger.LedgerAccount.AccountType.ASSET;
import static ee.tuleva.onboarding.ledger.LedgerAccount.AccountType.LIABILITY;
import static ee.tuleva.onboarding.ledger.LedgerAccount.AssetType.EUR;
import static ee.tuleva.onboarding.ledger.LedgerAccount.AssetType.FUND_UNIT;
import static ee.tuleva.onboarding.ledger.LedgerTransaction.TransactionType.ADJUSTMENT;
import static ee.tuleva.onboarding.ledger.LedgerTransaction.TransactionType.FEE_ACCRUAL;
import static ee.tuleva.onboarding.ledger.LedgerTransaction.TransactionType.MANAGEMENT_FEE_PAYMENT;
import static ee.tuleva.onboarding.ledger.LedgerTransaction.TransactionType.UNDERLYING_FUND_MANAGEMENT_FEE_PAYMENT;
import static ee.tuleva.onboarding.ledger.SystemAccount.*;
import static ee.tuleva.onboarding.tulevafund.TulevaFund.TKF100;
import static ee.tuleva.onboarding.tulevafund.TulevaFund.TUK75;
import static java.util.UUID.randomUUID;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

import ee.tuleva.onboarding.tulevafund.TulevaFund;
import jakarta.persistence.EntityManager;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.context.annotation.Import;

@DataJpaTest
@Import({NavLedgerRepository.class, LedgerAccountService.class})
class NavLedgerRepositoryTest {

  @Autowired NavLedgerRepository navLedgerRepository;
  @Autowired LedgerAccountService ledgerAccountService;
  @Autowired EntityManager entityManager;

  @Test
  void getSecuritiesUnitBalances_returnsIsinToBalanceMap() {
    createSecuritiesUnitsBalance("IE00BFG1TM61", new BigDecimal("1000.00000"));
    createSecuritiesUnitsBalance("IE00BMDBMY19", new BigDecimal("500.00000"));
    entityManager.flush();

    Map<String, BigDecimal> balances = navLedgerRepository.getSecuritiesUnitBalances(TKF100);

    assertThat(balances).hasSize(2);
    assertThat(balances.get("IE00BFG1TM61")).isEqualByComparingTo("1000.00000");
    assertThat(balances.get("IE00BMDBMY19")).isEqualByComparingTo("500.00000");
  }

  @Test
  void getSecuritiesUnitBalances_returnsEmptyMap_whenNoEntries() {
    Map<String, BigDecimal> balances = navLedgerRepository.getSecuritiesUnitBalances(TKF100);

    assertThat(balances).isEmpty();
  }

  @Test
  void getSecuritiesUnitBalances_sumsMultipleEntriesPerIsin() {
    createSecuritiesUnitsBalance("IE00BFG1TM61", new BigDecimal("1000.00000"));
    createSecuritiesUnitsBalance("IE00BFG1TM61", new BigDecimal("200.00000"));
    entityManager.flush();

    Map<String, BigDecimal> balances = navLedgerRepository.getSecuritiesUnitBalances(TKF100);

    assertThat(balances).hasSize(1);
    assertThat(balances.get("IE00BFG1TM61")).isEqualByComparingTo("1200.00000");
  }

  @Test
  void getSecuritiesUnitBalancesAt_excludesFullyLiquidatedInstruments() {
    createSecuritiesUnitsBalance("IE00BFG1TM61", new BigDecimal("1000.00000"));
    createSecuritiesUnitsBalance("IE00BFNM3D14", new BigDecimal("500.00000"));
    createSecuritiesUnitsBalance("IE00BFNM3D14", new BigDecimal("-500.00000"));
    entityManager.flush();

    Instant cutoff = Instant.now().plusSeconds(3600);

    Map<String, BigDecimal> balances =
        navLedgerRepository.getSecuritiesUnitBalancesAt(cutoff, TKF100);

    assertThat(balances).hasSize(1);
    assertThat(balances.get("IE00BFG1TM61")).isEqualByComparingTo("1000.00000");
    assertThat(balances).doesNotContainKey("IE00BFNM3D14");
  }

  @Test
  void getSystemAccountBalanceBefore_excludesEntriesAtOrAfterCutoff() {
    ZoneId eet = ZoneId.of("Europe/Tallinn");
    LedgerAccount feeAccount =
        ledgerAccountService
            .findSystemAccount(MANAGEMENT_FEE_ACCRUAL, TKF100)
            .orElseGet(
                () -> ledgerAccountService.createSystemAccount(MANAGEMENT_FEE_ACCRUAL, TKF100));
    LedgerAccount equityAccount =
        ledgerAccountService
            .findSystemAccount(NAV_EQUITY, TKF100)
            .orElseGet(() -> ledgerAccountService.createSystemAccount(NAV_EQUITY, TKF100));

    Instant feb25 = LocalDate.of(2026, 2, 25).atTime(12, 0).atZone(eet).toInstant();
    Instant feb26 = LocalDate.of(2026, 2, 26).atTime(12, 0).atZone(eet).toInstant();
    Instant feb28 = LocalDate.of(2026, 2, 28).atTime(12, 0).atZone(eet).toInstant();

    createSystemAccountEntry(feeAccount, equityAccount, new BigDecimal("-100.00"), feb25);
    createSystemAccountEntry(feeAccount, equityAccount, new BigDecimal("-100.00"), feb26);
    createSystemAccountEntry(feeAccount, equityAccount, new BigDecimal("-100.00"), feb28);
    entityManager.flush();

    Instant cutoff = LocalDate.of(2026, 2, 28).atStartOfDay().atZone(eet).toInstant();

    BigDecimal balance =
        navLedgerRepository.getSystemAccountBalanceBefore(
            MANAGEMENT_FEE_ACCRUAL.getAccountName(TKF100), cutoff);

    assertThat(balance).isEqualByComparingTo("-200.00");
  }

  @Test
  void getSystemAccountBalanceBefore_returnsZeroWhenNoEntries() {
    Instant cutoff = Instant.now();

    BigDecimal balance =
        navLedgerRepository.getSystemAccountBalanceBefore(
            MANAGEMENT_FEE_ACCRUAL.getAccountName(TKF100), cutoff);

    assertThat(balance).isEqualByComparingTo("0");
  }

  @Test
  void findEntriesByTransactionTypeBetween_returnsOnlyMatchingTypeInsideTheHalfOpenWindow() {
    var account = feeAccrualAccount();
    var counter = navEquityAccount();
    var inside = instantAt("2026-06-02");
    var atUpperBound = instantAt("2026-06-04");

    createSystemAccountEntry(account, counter, new BigDecimal("-5.89"), inside, FEE_ACCRUAL);
    createSystemAccountEntry(
        account, counter, new BigDecimal("-1.11"), instantAt("2026-06-03"), FEE_ACCRUAL);
    createSystemAccountEntry(account, counter, new BigDecimal("-9.99"), inside, ADJUSTMENT);
    createSystemAccountEntry(account, counter, new BigDecimal("-7.77"), atUpperBound, FEE_ACCRUAL);
    entityManager.flush();

    var entries =
        navLedgerRepository.findEntriesByTransactionTypeBetween(
            MANAGEMENT_FEE_ACCRUAL.getAccountName(TKF100),
            FEE_ACCRUAL,
            instantAt("2026-06-02"),
            atUpperBound);

    assertThat(entries)
        .extracting(LedgerEntryAmount::transactionDate, LedgerEntryAmount::amount)
        .containsExactly(
            tuple(inside, new BigDecimal("-5.89")),
            tuple(instantAt("2026-06-03"), new BigDecimal("-1.11")));
  }

  @Test
  void findManagementFeePaymentsBetween_returnsTheFundsPaymentsInsideTheHalfOpenWindow() {
    var paidOnJune2 = randomUUID();
    var paidOnJune3 = randomUUID();
    payment(TKF100, paidOnJune2, "100.25", "2026-06-02", MANAGEMENT_FEE_PAYMENT);
    payment(TKF100, paidOnJune3, "40.75", "2026-06-03", MANAGEMENT_FEE_PAYMENT);
    payment(TKF100, randomUUID(), "9.99", "2026-06-02", ADJUSTMENT);
    payment(TKF100, randomUUID(), "7.77", "2026-06-04", MANAGEMENT_FEE_PAYMENT);
    payment(TUK75, randomUUID(), "5.55", "2026-06-02", MANAGEMENT_FEE_PAYMENT);
    entityManager.flush();

    var payments =
        navLedgerRepository.findManagementFeePaymentsBetween(
            TKF100, instantAt("2026-06-02"), instantAt("2026-06-04"));

    assertThat(payments)
        .extracting(LedgerEntryAmount::transactionDate, LedgerEntryAmount::amount)
        .containsExactly(
            tuple(instantAt("2026-06-02"), new BigDecimal("100.25")),
            tuple(instantAt("2026-06-03"), new BigDecimal("40.75")));
  }

  @Test
  void findManagementFeePaymentsBetween_leavesOutAPaymentMovedToTheUnderlyingFundFee() {
    var managementFee = randomUUID();
    var underlyingFundFee = randomUUID();
    payment(TKF100, managementFee, "100.25", "2026-06-02", MANAGEMENT_FEE_PAYMENT);
    payment(TKF100, underlyingFundFee, "50.25", "2026-06-02", MANAGEMENT_FEE_PAYMENT);
    payment(
        TKF100, underlyingFundFee, "-50.25", "2026-06-02", UNDERLYING_FUND_MANAGEMENT_FEE_PAYMENT);
    entityManager.flush();

    var payments =
        navLedgerRepository.findManagementFeePaymentsBetween(
            TKF100, instantAt("2026-06-01"), instantAt("2026-06-30"));

    assertThat(payments)
        .extracting(LedgerEntryAmount::amount)
        .containsExactly(new BigDecimal("100.25"));
  }

  @Test
  void findManagementFeePaymentsBetween_keepsAPaymentWhoseReferenceMovedOnAnotherFund() {
    var reference = randomUUID();
    payment(TKF100, reference, "100.25", "2026-06-02", MANAGEMENT_FEE_PAYMENT);
    payment(TUK75, reference, "-100.25", "2026-06-02", UNDERLYING_FUND_MANAGEMENT_FEE_PAYMENT);
    entityManager.flush();

    var payments =
        navLedgerRepository.findManagementFeePaymentsBetween(
            TKF100, instantAt("2026-06-01"), instantAt("2026-06-30"));

    assertThat(payments)
        .extracting(LedgerEntryAmount::amount)
        .containsExactly(new BigDecimal("100.25"));
  }

  @Test
  void findManagementFeePaymentsBetween_leavesOutAPaymentAnAdjustmentWithItsReferenceTookOff() {
    var adjustedByHand = randomUUID();
    payment(TKF100, adjustedByHand, "50.25", "2026-06-02", MANAGEMENT_FEE_PAYMENT);
    payment(TKF100, adjustedByHand, "-50.25", "2026-06-20", ADJUSTMENT);
    entityManager.flush();

    var payments =
        navLedgerRepository.findManagementFeePaymentsBetween(
            TKF100, instantAt("2026-06-01"), instantAt("2026-06-30"));

    assertThat(payments).isEmpty();
  }

  @Test
  void findManagementFeePaymentsBetween_countsWhatAPartlyAdjustedPaymentLeavesOnTheManagementFee() {
    var partlyAdjusted = randomUUID();
    payment(TKF100, partlyAdjusted, "50.25", "2026-06-02", MANAGEMENT_FEE_PAYMENT);
    payment(TKF100, partlyAdjusted, "-20.00", "2026-06-20", ADJUSTMENT);
    entityManager.flush();

    var payments =
        navLedgerRepository.findManagementFeePaymentsBetween(
            TKF100, instantAt("2026-06-01"), instantAt("2026-06-30"));

    assertThat(payments)
        .extracting(LedgerEntryAmount::transactionDate, LedgerEntryAmount::amount)
        .containsExactly(tuple(instantAt("2026-06-02"), new BigDecimal("30.25")));
  }

  @Test
  void findManagementFeePaymentsBetween_countsOneBankPaymentBookedTwiceOnceOnItsFirstBooking() {
    var bookedTwice = randomUUID();
    payment(TKF100, bookedTwice, "50.25", "2026-06-02", MANAGEMENT_FEE_PAYMENT);
    payment(TKF100, bookedTwice, "50.25", "2026-06-03", MANAGEMENT_FEE_PAYMENT);
    payment(TKF100, bookedTwice, "-50.25", "2026-06-20", ADJUSTMENT);
    entityManager.flush();

    var payments =
        navLedgerRepository.findManagementFeePaymentsBetween(
            TKF100, instantAt("2026-06-01"), instantAt("2026-06-30"));

    assertThat(payments)
        .extracting(LedgerEntryAmount::transactionDate, LedgerEntryAmount::amount)
        .containsExactly(tuple(instantAt("2026-06-02"), new BigDecimal("50.25")));
  }

  @Test
  void findManagementFeePaymentsBetween_leavesOutABankPaymentBookedTwiceAndMovedInFull() {
    var bookedTwice = randomUUID();
    payment(TKF100, bookedTwice, "50.25", "2026-06-02", MANAGEMENT_FEE_PAYMENT);
    payment(TKF100, bookedTwice, "50.25", "2026-06-02", MANAGEMENT_FEE_PAYMENT);
    payment(TKF100, bookedTwice, "-100.50", "2026-06-02", UNDERLYING_FUND_MANAGEMENT_FEE_PAYMENT);
    entityManager.flush();

    var payments =
        navLedgerRepository.findManagementFeePaymentsBetween(
            TKF100, instantAt("2026-06-01"), instantAt("2026-06-30"));

    assertThat(payments).isEmpty();
  }

  @Test
  void findManagementFeePaymentsBetween_countsEachPaymentWithoutAReference() {
    paymentWithoutAReference(TKF100, "50.25", "2026-06-02");
    paymentWithoutAReference(TKF100, "40.75", "2026-06-02");
    entityManager.flush();

    var payments =
        navLedgerRepository.findManagementFeePaymentsBetween(
            TKF100, instantAt("2026-06-01"), instantAt("2026-06-30"));

    assertThat(payments)
        .extracting(LedgerEntryAmount::amount)
        .containsExactlyInAnyOrder(new BigDecimal("50.25"), new BigDecimal("40.75"));
  }

  @Test
  void existsTransactionRecordedAfter_findsOneRecordedLaterAndDatedOnTheGivenDay() {
    var earlier = recordedAt(otherTransaction(), "2026-06-01T15:00");
    recordedAt(adjustmentDated("2026-06-01"), "2026-06-01T16:00");

    assertThat(adjustmentRecordedAfter(earlier, "2026-06-01")).isTrue();
  }

  @Test
  void existsTransactionRecordedAfter_skipsOneDatedTheSameDayButRecordedBefore() {
    var earlier = recordedAt(otherTransaction(), "2026-06-01T15:00");
    recordedAt(adjustmentDated("2026-06-01"), "2026-06-01T07:00");

    assertThat(adjustmentRecordedAfter(earlier, "2026-06-01")).isFalse();
  }

  @Test
  void existsTransactionRecordedAfter_skipsOneRecordedLaterButDatedBeforeTheGivenDay() {
    var earlier = recordedAt(otherTransaction(), "2026-06-01T15:00");
    recordedAt(adjustmentDated("2026-05-29"), "2026-06-01T16:00");

    assertThat(adjustmentRecordedAfter(earlier, "2026-06-01")).isFalse();
  }

  @Test
  void existsTransactionRecordedAfter_skipsOtherTransactionTypes() {
    var earlier = recordedAt(otherTransaction(), "2026-06-01T15:00");
    recordedAt(
        createSystemAccountEntry(
            feeAccrualAccount(),
            navEquityAccount(),
            new BigDecimal("-1.00"),
            instantAt("2026-06-02"),
            FEE_ACCRUAL),
        "2026-06-02T16:00");

    assertThat(adjustmentRecordedAfter(earlier, "2026-06-01")).isFalse();
  }

  @Test
  void sumBalanceByAccountName_sumsEntriesForUserAccountOnly() {
    LedgerAccount account = persistUserAccount("TEST_USER_CASH", EUR);
    LedgerAccount counter = navEquityAccount();
    createSystemAccountEntry(account, counter, new BigDecimal("150.00"), Instant.now());
    entityManager.flush();

    BigDecimal balance = navLedgerRepository.sumBalanceByAccountName("TEST_USER_CASH");

    assertThat(balance).isEqualByComparingTo("150.00");
  }

  @Test
  void getFundUnitsBalance_sumsEntriesForUserFundUnitAccountOnly() {
    LedgerAccount account = persistUserAccount("TEST_USER_FUND_UNITS", FUND_UNIT);
    LedgerAccount counter = persistUserAccount("TEST_USER_FUND_UNITS_COUNTER", FUND_UNIT);
    var amount = new BigDecimal("25.00000");
    var transaction =
        LedgerTransaction.builder()
            .transactionType(ADJUSTMENT)
            .transactionDate(Instant.now())
            .build();
    var entry =
        LedgerEntry.builder()
            .amount(amount)
            .assetType(FUND_UNIT)
            .account(account)
            .transaction(transaction)
            .build();
    var counterEntry =
        LedgerEntry.builder()
            .amount(amount.negate())
            .assetType(FUND_UNIT)
            .account(counter)
            .transaction(transaction)
            .build();
    transaction.getEntries().add(entry);
    transaction.getEntries().add(counterEntry);
    entityManager.persist(transaction);
    entityManager.flush();

    BigDecimal balance = navLedgerRepository.getFundUnitsBalance("TEST_USER_FUND_UNITS");

    assertThat(balance).isEqualByComparingTo("25.00000");
  }

  @Test
  void getSystemAccountBalance_sumsEntriesForSystemAccountOnly() {
    LedgerAccount account = feeAccrualAccount();
    LedgerAccount counter = navEquityAccount();
    createSystemAccountEntry(account, counter, new BigDecimal("-40.00"), Instant.now());
    entityManager.flush();

    BigDecimal balance =
        navLedgerRepository.getSystemAccountBalance(MANAGEMENT_FEE_ACCRUAL.getAccountName(TKF100));

    assertThat(balance).isEqualByComparingTo("-40.00");
  }

  private LedgerAccount persistUserAccount(String name, LedgerAccount.AssetType assetType) {
    LedgerParty owner =
        LedgerParty.builder()
            .partyType(LedgerParty.PartyType.PERSON)
            .ownerId(name)
            .details(Map.of())
            .build();
    entityManager.persist(owner);
    LedgerAccount account =
        LedgerAccount.builder()
            .name(name)
            .purpose(USER_ACCOUNT)
            .owner(owner)
            .assetType(assetType)
            .accountType(LIABILITY)
            .build();
    entityManager.persist(account);
    return account;
  }

  private LedgerAccount feeAccrualAccount() {
    return systemAccount(MANAGEMENT_FEE_ACCRUAL.getAccountName(TKF100));
  }

  private LedgerAccount navEquityAccount() {
    return systemAccount(NAV_EQUITY.getAccountName(TKF100));
  }

  private LedgerAccount systemAccount(String name) {
    return ledgerAccountService
        .findSystemAccountByName(name, LIABILITY, EUR)
        .orElseGet(() -> ledgerAccountService.createSystemAccount(name, LIABILITY, EUR));
  }

  private Instant instantAt(String date) {
    return LocalDate.parse(date).atTime(9, 0).atZone(ZoneId.of("Europe/Tallinn")).toInstant();
  }

  private boolean adjustmentRecordedAfter(LedgerTransaction earlier, String datedFrom) {
    return navLedgerRepository.existsTransactionRecordedAfter(
        MANAGEMENT_FEE_ACCRUAL.getAccountName(TKF100),
        ADJUSTMENT,
        earlier.getId(),
        LocalDate.parse(datedFrom).atStartOfDay(ZoneId.of("Europe/Tallinn")).toInstant());
  }

  private LedgerTransaction otherTransaction() {
    return createSystemAccountEntry(
        navEquityAccount(),
        systemAccount("COUNTERPARTY:TKF100"),
        new BigDecimal("1.00"),
        instantAt("2026-06-01"),
        FEE_ACCRUAL);
  }

  private LedgerTransaction adjustmentDated(String date) {
    return createSystemAccountEntry(
        feeAccrualAccount(),
        navEquityAccount(),
        new BigDecimal("-1.00"),
        LocalDate.parse(date).atTime(8, 0).atZone(ZoneId.of("Europe/Tallinn")).toInstant(),
        ADJUSTMENT);
  }

  private LedgerTransaction recordedAt(LedgerTransaction transaction, String localDateTime) {
    entityManager.flush();
    entityManager
        .createNativeQuery("UPDATE ledger.transaction SET created_at = :recordedAt WHERE id = :id")
        .setParameter("recordedAt", LocalDateTime.parse(localDateTime))
        .setParameter("id", transaction.getId())
        .executeUpdate();
    return transaction;
  }

  private void payment(
      TulevaFund fund,
      UUID externalReference,
      String amountOnTheManagementFee,
      String date,
      LedgerTransaction.TransactionType transactionType) {
    persistWithEntries(
        LedgerTransaction.builder()
            .transactionType(transactionType)
            .transactionDate(instantAt(date))
            .externalReference(externalReference)
            .build(),
        systemAccount(MANAGEMENT_FEE.getAccountName(fund)),
        systemAccount(FUND_INVESTMENT_CASH_CLEARING.getAccountName(fund)),
        new BigDecimal(amountOnTheManagementFee));
  }

  private void paymentWithoutAReference(TulevaFund fund, String amount, String date) {
    createSystemAccountEntry(
        systemAccount(MANAGEMENT_FEE.getAccountName(fund)),
        systemAccount(FUND_INVESTMENT_CASH_CLEARING.getAccountName(fund)),
        new BigDecimal(amount),
        instantAt(date),
        MANAGEMENT_FEE_PAYMENT);
  }

  private LedgerTransaction createSystemAccountEntry(
      LedgerAccount account,
      LedgerAccount counterAccount,
      BigDecimal amount,
      Instant timestamp,
      LedgerTransaction.TransactionType transactionType) {
    return persistWithEntries(
        LedgerTransaction.builder()
            .transactionType(transactionType)
            .transactionDate(timestamp)
            .build(),
        account,
        counterAccount,
        amount);
  }

  private LedgerTransaction persistWithEntries(
      LedgerTransaction transaction,
      LedgerAccount account,
      LedgerAccount counterAccount,
      BigDecimal amount) {
    var entry =
        LedgerEntry.builder()
            .amount(amount)
            .assetType(EUR)
            .account(account)
            .transaction(transaction)
            .build();
    var counterEntry =
        LedgerEntry.builder()
            .amount(amount.negate())
            .assetType(EUR)
            .account(counterAccount)
            .transaction(transaction)
            .build();

    transaction.getEntries().add(entry);
    transaction.getEntries().add(counterEntry);
    entityManager.persist(transaction);
    return transaction;
  }

  private void createSystemAccountEntry(
      LedgerAccount account, LedgerAccount counterAccount, BigDecimal amount, Instant timestamp) {
    createSystemAccountEntry(account, counterAccount, amount, timestamp, ADJUSTMENT);
  }

  private void createSecuritiesUnitsBalance(String isin, BigDecimal amount) {
    String accountName = SECURITIES_UNITS.getAccountName(TKF100, isin);
    String equityAccountName = SECURITIES_UNITS_EQUITY.getAccountName(TKF100, isin);
    LedgerAccount account =
        ledgerAccountService
            .findSystemAccountByName(accountName, ASSET, FUND_UNIT)
            .orElseGet(
                () -> ledgerAccountService.createSystemAccount(accountName, ASSET, FUND_UNIT));
    LedgerAccount equityAccount =
        ledgerAccountService
            .findSystemAccountByName(equityAccountName, LIABILITY, FUND_UNIT)
            .orElseGet(
                () ->
                    ledgerAccountService.createSystemAccount(
                        equityAccountName, LIABILITY, FUND_UNIT));

    var transaction =
        LedgerTransaction.builder()
            .transactionType(ADJUSTMENT)
            .transactionDate(Instant.now())
            .build();

    var entry =
        LedgerEntry.builder()
            .amount(amount)
            .assetType(FUND_UNIT)
            .account(account)
            .transaction(transaction)
            .build();

    var counterEntry =
        LedgerEntry.builder()
            .amount(amount.negate())
            .assetType(FUND_UNIT)
            .account(equityAccount)
            .transaction(transaction)
            .build();

    transaction.getEntries().add(entry);
    transaction.getEntries().add(counterEntry);
    entityManager.persist(transaction);
  }
}
