package ee.tuleva.onboarding.ledger;

import static ee.tuleva.onboarding.ledger.LedgerTransaction.TransactionType.BANK_ADJUSTMENT;
import static ee.tuleva.onboarding.ledger.LedgerTransaction.TransactionType.BANK_FEE;
import static ee.tuleva.onboarding.ledger.LedgerTransaction.TransactionType.INTEREST_RECEIVED;
import static ee.tuleva.onboarding.ledger.SystemAccount.FUND_INVESTMENT_CASH_CLEARING;
import static ee.tuleva.onboarding.ledger.SystemAccount.INCOMING_PAYMENTS_CLEARING;
import static ee.tuleva.onboarding.ledger.SystemAccount.INTEREST_INCOME;
import static ee.tuleva.onboarding.ledger.SystemAccount.OVERDRAFT_INTEREST;
import static ee.tuleva.onboarding.ledger.SystemAccount.UNPAIRED_BANK_REVERSAL;
import static ee.tuleva.onboarding.tulevafund.TulevaFund.TKF100;
import static ee.tuleva.onboarding.tulevafund.TulevaFund.TUK75;
import static java.util.UUID.randomUUID;
import static org.assertj.core.api.Assertions.assertThat;

import ee.tuleva.onboarding.ledger.FundBankLedger.BankCharge;
import ee.tuleva.onboarding.tulevafund.TulevaFund;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.context.annotation.Import;

@DataJpaTest
@Import(LedgerJpaTestConfiguration.class)
class BankReversalsTest {

  private static final LocalDate JANUARY_21 = LocalDate.of(2026, 1, 21);
  private static final LocalDate JANUARY_23 = LocalDate.of(2026, 1, 23);

  @Autowired FundBankLedger fundBankLedger;
  @Autowired BankReversals bankReversals;
  @Autowired LedgerService ledgerService;

  @Test
  void aRefundedServiceFeeIsBookedBackOnTheBankFeeAccountItWasChargedTo() {
    var fee = fee(TKF100, "-0.06", JANUARY_21, "Teenustasu RD313060795");

    var reversal = reverse(TKF100, "0.06", JANUARY_23, "Teenustasu RD313060795 tagastus");

    assertThat(reversal.getTransactionType()).isEqualTo(BANK_FEE);
    assertThat(reversal.getMetadata()).containsEntry("reversalOf", fee.getId().toString());
    assertThat(balance(SystemAccount.BANK_FEE, TKF100)).isZero();
    assertThat(balance(FUND_INVESTMENT_CASH_CLEARING, TKF100)).isZero();
  }

  @Test
  void theRemittanceTextPicksTheOriginalOverACloserChargeOfTheSameAmount() {
    fee(TKF100, "-0.06", JANUARY_21, "Teenustasu RD313060795");
    overdraftInterest(TKF100, "-0.06", LocalDate.of(2026, 1, 22), "Arvelduskrediidi intress");

    reverse(TKF100, "0.06", JANUARY_23, "Teenustasu RD313060795 tagastus");

    assertThat(balance(SystemAccount.BANK_FEE, TKF100)).isZero();
    assertThat(balance(OVERDRAFT_INTEREST, TKF100)).isEqualByComparingTo("0.06");
  }

  @Test
  void withoutAMatchingTextTheClosestEarlierChargeOfTheSameAmountIsTheOriginal() {
    fee(TKF100, "-0.06", JANUARY_21, "Teenustasu RD313060795");
    overdraftInterest(TKF100, "-0.06", LocalDate.of(2026, 1, 22), "Arvelduskrediidi intress");

    reverse(TKF100, "0.06", JANUARY_23, "Tasu tagastus");

    assertThat(balance(SystemAccount.BANK_FEE, TKF100)).isEqualByComparingTo("0.06");
    assertThat(balance(OVERDRAFT_INTEREST, TKF100)).isZero();
  }

  @Test
  void sixRefundsOfSixEqualFeesEachTakeTheirOwnOriginal() {
    var fees = new ArrayList<String>();
    for (int fee = 0; fee < 6; fee++) {
      fees.add(fee(TKF100, "-0.06", JANUARY_21, "Teenustasu RD31306079" + fee).getId().toString());
    }

    var reversed = new ArrayList<Object>();
    for (int refund = 0; refund < 6; refund++) {
      reversed.add(
          reverse(TKF100, "0.06", JANUARY_23, "Teenustasu tagastus")
              .getMetadata()
              .get("reversalOf"));
    }

    assertThat(reversed).containsExactlyInAnyOrderElementsOf(fees);
    assertThat(balance(SystemAccount.BANK_FEE, TKF100)).isZero();
  }

  @Test
  void aSecondReversalOfTheSameAmountTakesTheNextOriginalNotTheOneAlreadyReversed() {
    fee(TKF100, "-0.06", JANUARY_21, "Teenustasu RD313060795");
    overdraftInterest(TKF100, "-0.06", LocalDate.of(2026, 1, 22), "Arvelduskrediidi intress");

    reverse(TKF100, "0.06", JANUARY_23, "Tasu tagastus");
    reverse(TKF100, "0.06", JANUARY_23, "Tasu tagastus");

    assertThat(balance(SystemAccount.BANK_FEE, TKF100)).isZero();
    assertThat(balance(OVERDRAFT_INTEREST, TKF100)).isZero();
  }

  @Test
  void aReversalOfEarnedInterestIsBookedBackOnInterestIncomeAndIsNoOverdraftCharge() {
    interestEarned(TUK75, "5.00", JANUARY_21, "Intress");

    var reversal = reverse(TUK75, "-5.00", JANUARY_23, "Intress tagastus");

    assertThat(reversal.getTransactionType()).isEqualTo(INTEREST_RECEIVED);
    assertThat(balance(INTEREST_INCOME, TUK75)).isZero();
    assertThat(balance(OVERDRAFT_INTEREST, TUK75)).isZero();
  }

  @Test
  void aRefundedOverdraftChargeIsBookedBackOnTheOverdraftInterestAccount() {
    overdraftInterest(TUK75, "-1.25", JANUARY_21, "Arvelduskrediidi intress");
    interestEarned(TUK75, "1.25", LocalDate.of(2026, 1, 22), "Intress");

    reverse(TUK75, "1.25", JANUARY_23, "Arvelduskrediidi intress tagastus");

    assertThat(balance(OVERDRAFT_INTEREST, TUK75)).isZero();
    assertThat(balance(INTEREST_INCOME, TUK75)).isEqualByComparingTo("-1.25");
  }

  @Test
  void aReversedAdjustmentIsBookedBackOnTheAdjustmentAccountAndIsNotUnpaired() {
    fundBankLedger.recordBankAdjustment(
        TUK75, new BigDecimal("-10.00"), randomUUID(), FUND_INVESTMENT_CASH_CLEARING, JANUARY_21);

    var reversal = reverse(TUK75, "10.00", JANUARY_23, "Korrektsioon tagastus");

    assertThat(reversal.getTransactionType()).isEqualTo(BANK_ADJUSTMENT);
    assertThat(balance(SystemAccount.BANK_ADJUSTMENT, TUK75)).isZero();
    assertThat(balance(UNPAIRED_BANK_REVERSAL, TUK75)).isZero();
  }

  @Test
  void aReversalWithoutAnEarlierOppositeEntryOfTheSameAmountIsBookedAsUnpaired() {
    fee(TKF100, "-0.07", JANUARY_21, "Teenustasu RD313060795");
    fee(TKF100, "0.06", JANUARY_21, "Teenustasu RD313060796");
    fee(TKF100, "-0.06", LocalDate.of(2026, 1, 24), "Teenustasu RD313060797");

    var reversal = reverse(TKF100, "0.06", JANUARY_23, "Teenustasu RD313060797 tagastus");

    assertThat(reversal.getTransactionType()).isEqualTo(BANK_ADJUSTMENT);
    assertThat(balance(UNPAIRED_BANK_REVERSAL, TKF100)).isEqualByComparingTo("-0.06");
    assertThat(balance(SystemAccount.BANK_FEE, TKF100)).isEqualByComparingTo("0.07");
  }

  @Test
  void aChargeOnAnotherOfTheFundsAccountsIsNotTheOriginal() {
    fundBankLedger.recordCharge(
        BankCharge.BANK_FEE,
        TKF100,
        new BigDecimal("-0.06"),
        randomUUID(),
        INCOMING_PAYMENTS_CLEARING,
        JANUARY_21,
        "Teenustasu RD313060795");

    reverse(TKF100, "0.06", JANUARY_23, "Teenustasu RD313060795 tagastus");

    assertThat(balance(UNPAIRED_BANK_REVERSAL, TKF100)).isEqualByComparingTo("-0.06");
  }

  @Test
  void aChargeOfTheSameAmountWithAnotherTextMoreThanAFewDaysEarlierIsNotTheOriginal() {
    fee(TKF100, "-0.06", LocalDate.of(2026, 1, 15), "Teenustasu RD313060795");

    reverse(TKF100, "0.06", JANUARY_23, "Tasu tagastus");

    assertThat(balance(UNPAIRED_BANK_REVERSAL, TKF100)).isEqualByComparingTo("-0.06");
  }

  @Test
  void theMatchingTextFindsAnOriginalMoreThanAFewDaysEarlier() {
    fee(TKF100, "-0.06", LocalDate.of(2026, 1, 2), "Teenustasu RD313060795");

    reverse(TKF100, "0.06", JANUARY_23, "Teenustasu RD313060795 tagastus");

    assertThat(balance(SystemAccount.BANK_FEE, TKF100)).isZero();
  }

  private LedgerTransaction fee(
      TulevaFund fund, String amount, LocalDate bookingDate, String remittance) {
    return fundBankLedger.recordCharge(
        BankCharge.BANK_FEE,
        fund,
        new BigDecimal(amount),
        randomUUID(),
        FUND_INVESTMENT_CASH_CLEARING,
        bookingDate,
        remittance);
  }

  private void overdraftInterest(
      TulevaFund fund, String amount, LocalDate bookingDate, String remittance) {
    fundBankLedger.recordCharge(
        BankCharge.OVERDRAFT_INTEREST,
        fund,
        new BigDecimal(amount),
        randomUUID(),
        FUND_INVESTMENT_CASH_CLEARING,
        bookingDate,
        remittance);
  }

  private void interestEarned(
      TulevaFund fund, String amount, LocalDate bookingDate, String remittance) {
    fundBankLedger.recordInterestReceived(
        fund,
        new BigDecimal(amount),
        randomUUID(),
        FUND_INVESTMENT_CASH_CLEARING,
        bookingDate,
        remittance);
  }

  private LedgerTransaction reverse(
      TulevaFund fund, String amount, LocalDate bookingDate, String remittance) {
    return bankReversals.recordReversal(
        fund,
        new BigDecimal(amount),
        randomUUID(),
        FUND_INVESTMENT_CASH_CLEARING,
        bookingDate,
        remittance);
  }

  private BigDecimal balance(SystemAccount account, TulevaFund fund) {
    return ledgerService.getSystemAccount(account, fund).getBalance();
  }
}
