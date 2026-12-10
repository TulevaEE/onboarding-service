package ee.tuleva.onboarding.ledger;

import static ee.tuleva.onboarding.ledger.SystemAccount.FUND_INVESTMENT_CASH_CLEARING;
import static ee.tuleva.onboarding.ledger.SystemAccount.INCOMING_PAYMENTS_CLEARING;
import static ee.tuleva.onboarding.ledger.SystemAccount.INTEREST_INCOME;
import static ee.tuleva.onboarding.ledger.SystemAccount.PAYOUTS_CASH_CLEARING;
import static ee.tuleva.onboarding.ledger.SystemAccount.UNPAIRED_BANK_REVERSAL;
import static ee.tuleva.onboarding.tulevafund.TulevaFund.TKF100;
import static ee.tuleva.onboarding.tulevafund.TulevaFund.TUK75;
import static java.util.UUID.randomUUID;
import static org.assertj.core.api.Assertions.assertThat;

import ee.tuleva.onboarding.ledger.FundBankLedger.BankCharge;
import ee.tuleva.onboarding.time.ClockConfig;
import ee.tuleva.onboarding.tulevafund.TulevaFund;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;

@DataJpaTest
@Import({
  LedgerAccountService.class,
  LedgerTransactionService.class,
  UserUnitBalanceGuard.class,
  FundBankLedger.class,
  BankReversals.class,
  BankChargesRepository.class,
  ClockConfig.class
})
class BankChargesRepositoryTest {

  private static final LocalDate MARCH_FIRST = LocalDate.of(2026, 3, 1);
  private static final LocalDate MARCH_LAST = LocalDate.of(2026, 3, 31);
  private static final List<SystemAccount> SEB_ACCOUNTS =
      List.of(INCOMING_PAYMENTS_CLEARING, PAYOUTS_CASH_CLEARING, FUND_INVESTMENT_CASH_CLEARING);

  @Autowired FundBankLedger fundBankLedger;
  @Autowired BankReversals bankReversals;
  @Autowired BankChargesRepository repository;
  @Autowired JdbcClient jdbcClient;

  @Test
  void addsUpTheBankFeesNetOfRefundsAndTheOverdraftInterestTheFundPaid() {
    bankStatementFee(TKF100, "-0.18", LocalDate.of(2026, 3, 5));
    bankStatementFee(TKF100, "0.06", LocalDate.of(2026, 3, 20));
    overdraftInterest(TKF100, "-4.20", MARCH_LAST);

    assertThat(repository.chargedBetween(TKF100, MARCH_FIRST, MARCH_LAST))
        .usingRecursiveComparison()
        .withComparatorForType(BigDecimal::compareTo, BigDecimal.class)
        .isEqualTo(new BankCharges(new BigDecimal("0.12"), new BigDecimal("4.20")));
  }

  @Test
  void interestTheFundEarnedIsNotACharge() {
    bankStatementInterest(TKF100, "12.34", MARCH_LAST);

    assertThat(repository.chargedBetween(TKF100, MARCH_FIRST, MARCH_LAST).total())
        .isEqualByComparingTo(BigDecimal.ZERO);
  }

  @Test
  void aManualEntryOnTheInterestAccountIsNotOverdraftInterest() {
    new BankStatementLedgerLines(jdbcClient)
        .book(
            TKF100, "JOURNAL_ENTRY", LocalDateTime.of(2026, 3, 10, 8, 0), INTEREST_INCOME, "7.00");

    assertThat(repository.chargedBetween(TKF100, MARCH_FIRST, MARCH_LAST).total())
        .isEqualByComparingTo(BigDecimal.ZERO);
  }

  @Test
  void countsOnlyTheFundsOwnFeesBookedOnTheDaysOfTheWindow() {
    bankStatementFee(TUK75, "-5.00", LocalDate.of(2026, 3, 5));
    bankStatementFee(TKF100, "-1.00", LocalDate.of(2026, 2, 28));
    bankStatementFee(TKF100, "-0.06", MARCH_FIRST);
    bankStatementFee(TKF100, "-0.12", MARCH_LAST);
    bankStatementFee(TKF100, "-2.00", LocalDate.of(2026, 4, 1));

    assertThat(repository.chargedBetween(TKF100, MARCH_FIRST, MARCH_LAST).bankFees())
        .isEqualByComparingTo("0.18");
  }

  @Test
  void anInvoiceOfTheFormerDepositaryBankIsNoBankChargeOfTheFund() {
    fundBankLedger.recordCharge(
        BankCharge.FORMER_DEPOSITARY_FEE,
        TUK75,
        new BigDecimal("-140.00"),
        randomUUID(),
        FUND_INVESTMENT_CASH_CLEARING,
        LocalDate.of(2026, 3, 5),
        "Arve nr 03-03-2026-3");
    bankStatementFee(TUK75, "-0.30", MARCH_LAST);

    assertThat(repository.chargedBetween(TUK75, MARCH_FIRST, MARCH_LAST).bankFees())
        .isEqualByComparingTo("0.30");
  }

  @Test
  void interestEarnedOfTheSameAmountDoesNotCancelAnOverdraftCharge() {
    bankStatementInterest(TKF100, "5.00", LocalDate.of(2026, 2, 27));
    overdraftInterest(TKF100, "-5.00", LocalDate.of(2026, 3, 10));
    bankStatementInterest(TKF100, "5.00", LocalDate.of(2026, 3, 20));

    assertThat(repository.chargedBetween(TKF100, MARCH_FIRST, MARCH_LAST).overdraftInterest())
        .isEqualByComparingTo("5.00");
  }

  @Test
  void countsOnlyTheFundsOwnOverdraftInterestBookedOnTheDaysOfTheWindow() {
    overdraftInterest(TUK75, "-5.00", LocalDate.of(2026, 3, 5));
    overdraftInterest(TKF100, "-1.00", LocalDate.of(2026, 2, 28));
    overdraftInterest(TKF100, "-0.70", MARCH_LAST);
    overdraftInterest(TKF100, "-2.00", LocalDate.of(2026, 4, 1));

    assertThat(repository.chargedBetween(TKF100, MARCH_FIRST, MARCH_LAST).overdraftInterest())
        .isEqualByComparingTo("0.70");
  }

  @Test
  void aRefundInTheWindowOfAFeeChargedBeforeItIsNotTakenOffTheWindowsCharges() {
    bankStatementFee(TKF100, "-50.00", LocalDate.of(2026, 2, 27));
    reversal(TKF100, "50.00", LocalDate.of(2026, 3, 2));
    bankStatementFee(TKF100, "-0.12", MARCH_LAST);

    assertThat(repository.chargedBetween(TKF100, MARCH_FIRST, MARCH_LAST).bankFees())
        .isEqualByComparingTo("0.12");
  }

  @Test
  void aRefundInTheWindowOfAFeeChargedInItNetsOff() {
    bankStatementFee(TKF100, "-50.00", LocalDate.of(2026, 3, 3));
    reversal(TKF100, "50.00", LocalDate.of(2026, 3, 5));

    assertThat(repository.chargedBetween(TKF100, MARCH_FIRST, MARCH_LAST).bankFees()).isZero();
  }

  @Test
  void aReversalWithoutItsOriginalInTheWindowIsAnUnpairedReversal() {
    reversal(TKF100, "0.06", LocalDate.of(2026, 3, 12));

    assertThat(repository.hasUnpairedReversalBetween(TKF100, MARCH_FIRST, MARCH_LAST)).isTrue();
  }

  @Test
  void aReversalPairedWithItsOriginalIsNoUnpairedReversal() {
    bankStatementFee(TKF100, "-0.06", LocalDate.of(2026, 3, 10));
    reversal(TKF100, "0.06", LocalDate.of(2026, 3, 12));

    assertThat(repository.hasUnpairedReversalBetween(TKF100, MARCH_FIRST, MARCH_LAST)).isFalse();
  }

  @Test
  void anUnpairedReversalOutsideTheWindowOrOfAnotherFundIsNotThisWindows() {
    reversal(TKF100, "0.06", LocalDate.of(2026, 2, 27));
    reversal(TKF100, "0.06", LocalDate.of(2026, 4, 1));
    reversal(TUK75, "0.06", LocalDate.of(2026, 3, 12));

    assertThat(repository.hasUnpairedReversalBetween(TKF100, MARCH_FIRST, MARCH_LAST)).isFalse();
  }

  @Test
  void anUnpairedReversalClearsOnceAJournalEntryMovesItToItsOriginalsAccount() {
    reversal(TKF100, "0.06", LocalDate.of(2026, 3, 12));
    new BankStatementLedgerLines(jdbcClient)
        .book(
            TKF100,
            "JOURNAL_ENTRY",
            LocalDateTime.of(2026, 12, 10, 8, 0),
            UNPAIRED_BANK_REVERSAL,
            "0.06");

    assertThat(repository.hasUnpairedReversalBetween(TKF100, MARCH_FIRST, MARCH_LAST)).isFalse();
  }

  @Test
  void theLedgerHoldsAFundsBankStatementsFromTheMonthOfTheFirstLineOnItsSebAccount() {
    registrarContribution(TUK75, LocalDate.of(2026, 1, 20));
    bankStatementInterest(TUK75, "0.50", LocalDate.of(2026, 2, 27));
    bankStatementFee(TUK75, "-0.06", LocalDate.of(2026, 3, 2));

    assertThat(repository.statementsInLedgerFrom(TUK75, SEB_ACCOUNTS))
        .contains(LocalDate.of(2026, 1, 1));
  }

  @Test
  void statementsWithoutAnyBankFeeOrInterestLineStillPutTheFundInTheLedger() {
    registrarContribution(TUK75, LocalDate.of(2026, 1, 20));

    assertThat(repository.statementsInLedgerFrom(TUK75, SEB_ACCOUNTS))
        .contains(LocalDate.of(2026, 1, 1));
  }

  @Test
  void theOpeningBalanceSeededFromTheFirstStatementPutsTheFundInTheLedger() {
    fundBankLedger.seedOpeningBalanceIfFirstStatement(
        TUK75, new BigDecimal("1000.00"), LocalDate.of(2026, 3, 1));
    registrarContribution(TUK75, LocalDate.of(2026, 4, 7));

    assertThat(repository.statementsInLedgerFrom(TUK75, SEB_ACCOUNTS))
        .contains(LocalDate.of(2026, 3, 1));
  }

  @Test
  void aFeeOnTheDepositAccountBeforeTheFirstInvestmentAccountLinePutsTheFundInTheLedger() {
    fundBankLedger.recordCharge(
        BankCharge.BANK_FEE,
        TKF100,
        new BigDecimal("-0.06"),
        randomUUID(),
        INCOMING_PAYMENTS_CLEARING,
        LocalDate.of(2026, 2, 10),
        "Teenustasu");
    registrarContribution(TKF100, LocalDate.of(2026, 3, 4));

    assertThat(repository.statementsInLedgerFrom(TKF100, SEB_ACCOUNTS))
        .contains(LocalDate.of(2026, 2, 1));
  }

  @Test
  void anAccountOutsideTheOnesAskedForDoesNotPutTheFundInTheLedger() {
    registrarContribution(TKF100, LocalDate.of(2026, 1, 20));

    assertThat(repository.statementsInLedgerFrom(TKF100, List.of(INCOMING_PAYMENTS_CLEARING)))
        .isEmpty();
  }

  @Test
  void aLineBookedOnTheLastDayOfAMonthBelongsToThatMonth() {
    registrarContribution(TUK75, LocalDate.of(2026, 1, 31));

    assertThat(repository.statementsInLedgerFrom(TUK75, SEB_ACCOUNTS))
        .contains(LocalDate.of(2026, 1, 1));
  }

  @Test
  void anotherFundsStatementsDoNotPutThisFundInTheLedger() {
    registrarContribution(TKF100, LocalDate.of(2026, 1, 20));
    new BankStatementLedgerLines(jdbcClient)
        .book(TUK75, "JOURNAL_ENTRY", LocalDateTime.of(2026, 1, 10, 8, 0), INTEREST_INCOME, "1.00");

    assertThat(repository.statementsInLedgerFrom(TUK75, SEB_ACCOUNTS)).isEmpty();
  }

  private void bankStatementFee(TulevaFund fund, String statementAmount, LocalDate bookingDate) {
    fundBankLedger.recordCharge(
        BankCharge.BANK_FEE,
        fund,
        new BigDecimal(statementAmount),
        randomUUID(),
        FUND_INVESTMENT_CASH_CLEARING,
        bookingDate,
        "Teenustasu");
  }

  private void bankStatementInterest(
      TulevaFund fund, String statementAmount, LocalDate bookingDate) {
    fundBankLedger.recordInterestReceived(
        fund,
        new BigDecimal(statementAmount),
        randomUUID(),
        FUND_INVESTMENT_CASH_CLEARING,
        bookingDate,
        "Intress");
  }

  private void overdraftInterest(TulevaFund fund, String statementAmount, LocalDate bookingDate) {
    fundBankLedger.recordCharge(
        BankCharge.OVERDRAFT_INTEREST,
        fund,
        new BigDecimal(statementAmount),
        randomUUID(),
        FUND_INVESTMENT_CASH_CLEARING,
        bookingDate,
        "arvelduskrediidi intress");
  }

  private void reversal(TulevaFund fund, String statementAmount, LocalDate bookingDate) {
    bankReversals.recordReversal(
        fund,
        new BigDecimal(statementAmount),
        randomUUID(),
        FUND_INVESTMENT_CASH_CLEARING,
        bookingDate,
        "Teenustasu tagastus");
  }

  private void registrarContribution(TulevaFund fund, LocalDate bookingDate) {
    fundBankLedger.recordRegistrarContribution(
        fund, new BigDecimal("100.00"), randomUUID(), bookingDate, "Synthetic contribution");
  }
}
