package ee.tuleva.onboarding.banking.seb.processor;

import static ee.tuleva.onboarding.banking.check.payment.PaymentCheckSeverity.WARNING;
import static ee.tuleva.onboarding.banking.check.payment.PaymentCheckType.UNCLASSIFIED_BANK_OPERATION;
import static ee.tuleva.onboarding.banking.check.payment.PaymentCheckType.UNRECOGNISED_MANAGEMENT_COMPANY_CREDIT;
import static ee.tuleva.onboarding.banking.check.payment.PaymentCheckType.UNRECOGNISED_MANAGEMENT_COMPANY_DEBIT;
import static ee.tuleva.onboarding.banking.statement.BankStatement.BankStatementType.INTRA_DAY_REPORT;

import ee.tuleva.onboarding.banking.BankAccount;
import ee.tuleva.onboarding.banking.BankEntryReference;
import ee.tuleva.onboarding.banking.check.payment.PaymentCheckService;
import ee.tuleva.onboarding.banking.check.payment.PaymentCheckType;
import ee.tuleva.onboarding.banking.statement.BankStatement;
import ee.tuleva.onboarding.banking.statement.BankStatementBalance;
import ee.tuleva.onboarding.banking.statement.BankStatementEntry;
import ee.tuleva.onboarding.ledger.BankReversals;
import ee.tuleva.onboarding.ledger.FundBankLedger;
import ee.tuleva.onboarding.ledger.FundBankLedger.BankCharge;
import ee.tuleva.onboarding.ledger.UnclassifiedEntryDetails;
import ee.tuleva.onboarding.tulevafund.TulevaFund;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.NullMarked;

@Slf4j
@NullMarked
@RequiredArgsConstructor
public class PensionFundStatementProcessor {

  private static final ZoneId ESTONIAN_ZONE = ZoneId.of("Europe/Tallinn");

  private final PensionFundEntryClassifier classifier;
  private final FundBankLedger fundBankLedger;
  private final BankReversals bankReversals;
  private final PaymentCheckService paymentCheckService;

  public void process(BankStatement statement, BankAccount account) {
    log.info(
        "Processing pension fund bank statement: account={}, type={}, entries={}",
        account,
        statement.getType(),
        statement.getEntries().size());
    if (statement.getType() == INTRA_DAY_REPORT) {
      processIntradayReport(statement, account);
      return;
    }
    seedOpeningBalance(statement, account);
    statement.getEntries().forEach(entry -> processEntry(entry, account));
  }

  private void processIntradayReport(BankStatement report, BankAccount account) {
    if (bookingWouldPreemptTheFirstStatementsOpeningBalance(account)) {
      log.info(
          "Leaving an intraday report to the account's first end-of-day statement: account={}",
          account);
      return;
    }
    report.getEntries().forEach(entry -> processIntradayEntry(entry, account));
  }

  private boolean bookingWouldPreemptTheFirstStatementsOpeningBalance(BankAccount account) {
    return !fundBankLedger.hasBankEntries(account.fund());
  }

  private void processIntradayEntry(BankStatementEntry entry, BankAccount account) {
    if (!entry.booked()) {
      log.info(
          "Leaving an entry the intraday report does not show as booked to the end-of-day"
              + " statement: externalId={}, amount={}",
          entry.externalId(),
          entry.amount());
      return;
    }
    processEntry(entry, account);
  }

  private void seedOpeningBalance(BankStatement statement, BankAccount account) {
    statement.getBalances().stream()
        .filter(balance -> balance.type() == BankStatementBalance.StatementBalanceType.OPEN)
        .filter(balance -> balance.balance().signum() != 0)
        .findFirst()
        .ifPresent(
            opening ->
                fundBankLedger.seedOpeningBalanceIfFirstStatement(
                    account.fund(), opening.balance(), opening.time()));
  }

  private void processEntry(BankStatementEntry entry, BankAccount account) {
    if (entry.externalId() == null) {
      throw new IllegalStateException(
          "Bank entry without external id: account=%s, amount=%s"
              .formatted(account, entry.amount()));
    }

    var externalReference = BankEntryReference.of(account.iban(), entry.externalId());

    if (fundBankLedger.existsForExternalReference(externalReference)) {
      log.debug(
          "Ledger entry already exists: account={}, externalRef={}", account, externalReference);
      return;
    }

    var fund = account.fund();
    var amount = normalizeAmount(entry.amount());
    var bookingDate = bookingDate(entry, account);

    switch (classifier.classify(entry)) {
      case PensionFundEntryClassifier.InterestReceived() ->
          fundBankLedger.recordInterestReceived(
              fund,
              amount,
              externalReference,
              account.ledgerAccount(),
              bookingDate,
              entry.remittanceInformation());
      case PensionFundEntryClassifier.OverdraftInterest() ->
          fundBankLedger.recordCharge(
              BankCharge.OVERDRAFT_INTEREST,
              fund,
              amount,
              externalReference,
              account.ledgerAccount(),
              bookingDate,
              entry.remittanceInformation());
      case PensionFundEntryClassifier.BankFee() ->
          fundBankLedger.recordCharge(
              BankCharge.BANK_FEE,
              fund,
              amount,
              externalReference,
              account.ledgerAccount(),
              bookingDate,
              entry.remittanceInformation());
      case PensionFundEntryClassifier.FormerDepositaryFee() ->
          fundBankLedger.recordCharge(
              BankCharge.FORMER_DEPOSITARY_FEE,
              fund,
              amount,
              externalReference,
              account.ledgerAccount(),
              bookingDate,
              entry.remittanceInformation());
      case PensionFundEntryClassifier.Reversal() ->
          bankReversals.recordReversal(
              fund,
              amount,
              externalReference,
              account.ledgerAccount(),
              bookingDate,
              entry.remittanceInformation());
      case PensionFundEntryClassifier.BankAdjustment() ->
          fundBankLedger.recordBankAdjustment(
              fund, amount, externalReference, account.ledgerAccount(), bookingDate);
      case PensionFundEntryClassifier.ManagementFeeRebate() ->
          fundBankLedger.recordManagementFeeRebate(
              fund,
              amount,
              externalReference,
              account.ledgerAccount(),
              bookingDate,
              entry.remittanceInformation());
      case PensionFundEntryClassifier.UnrecognisedManagementCompanyCredit() ->
          holdManagementCompanyEntryForBookingByHand(
              entry,
              account,
              amount,
              externalReference,
              bookingDate,
              UNRECOGNISED_MANAGEMENT_COMPANY_CREDIT,
              "credit not stated as a rebate or kickback");
      case PensionFundEntryClassifier.UnrecognisedManagementCompanyDebit() ->
          holdManagementCompanyEntryForBookingByHand(
              entry,
              account,
              amount,
              externalReference,
              bookingDate,
              UNRECOGNISED_MANAGEMENT_COMPANY_DEBIT,
              "debit not stated as a management fee");
      case PensionFundEntryClassifier.ManagementFeePayment() ->
          fundBankLedger.recordManagementFeePayment(
              fund, amount.negate(), externalReference, entry.remittanceInformation(), bookingDate);
      case PensionFundEntryClassifier.UnderlyingFundManagementFeePayment() ->
          fundBankLedger.recordUnderlyingFundManagementFeePayment(
              fund,
              amount,
              externalReference,
              account.ledgerAccount(),
              bookingDate,
              entry.remittanceInformation());
      case PensionFundEntryClassifier.RegistrarContribution() ->
          fundBankLedger.recordRegistrarContribution(
              fund, amount, externalReference, bookingDate, entry.remittanceInformation());
      case PensionFundEntryClassifier.RegistrarPayout() ->
          fundBankLedger.recordRegistrarPayout(
              fund, amount, externalReference, bookingDate, entry.remittanceInformation());
      case PensionFundEntryClassifier.OwnAccountTransfer() ->
          fundBankLedger.recordOwnAccountTransfer(
              fund, amount, externalReference, bookingDate, entry.remittanceInformation());
      case PensionFundEntryClassifier.TradeSettlement(var trade) ->
          fundBankLedger.recordTradeSettlement(
              fund,
              amount,
              trade.signedUnits(amount),
              externalReference,
              account.ledgerAccount(),
              trade.details(),
              bookingDate);
      case PensionFundEntryClassifier.Unclassified(var reason) -> {
        log.error(
            "Unclassified pension fund bank entry: account={}, externalId={}, amount={}, subFamilyCode={}, reason={}",
            account,
            entry.externalId(),
            entry.amount(),
            entry.subFamilyCode(),
            reason);
        recordInSuspense(entry, account, fund, amount, externalReference, bookingDate);
        paymentCheckService.record(
            UNCLASSIFIED_BANK_OPERATION,
            WARNING,
            externalReference.toString(),
            "cash parked in suspense, fund=%s, subFamilyCode=%s, reason=%s"
                .formatted(fund.getCode(), entry.subFamilyCode(), reason));
      }
    }
  }

  private void holdManagementCompanyEntryForBookingByHand(
      BankStatementEntry entry,
      BankAccount account,
      BigDecimal amount,
      UUID externalReference,
      LocalDate bookingDate,
      PaymentCheckType checkType,
      String whatIsHeld) {
    var fund = account.fund();
    log.warn(
        "Management company entry held in suspense: checkType={}, account={}, externalId={}, amount={}",
        checkType,
        account,
        entry.externalId(),
        entry.amount());
    recordInSuspense(entry, account, fund, amount, externalReference, bookingDate);
    paymentCheckService.record(
        checkType,
        WARNING,
        externalReference.toString(),
        "%s is held in suspense, book it with a ledger adjustment: fund=%s, amount=%s, bookingDate=%s, externalReference=%s"
            .formatted(
                whatIsHeld,
                fund.getCode(),
                amount.toPlainString(),
                bookingDate,
                externalReference));
  }

  private void recordInSuspense(
      BankStatementEntry entry,
      BankAccount account,
      TulevaFund fund,
      BigDecimal amount,
      UUID externalReference,
      LocalDate bookingDate) {
    var details = entry.details();
    fundBankLedger.recordUnclassifiedBankEntry(
        fund,
        amount,
        externalReference,
        account.ledgerAccount(),
        bookingDate,
        new UnclassifiedEntryDetails(
            details == null ? null : details.getName(),
            details == null ? null : details.getIban(),
            entry.remittanceInformation(),
            entry.subFamilyCode()));
  }

  private static LocalDate bookingDate(BankStatementEntry entry, BankAccount account) {
    var receivedBefore = entry.receivedBefore();
    if (receivedBefore == null) {
      throw new IllegalStateException(
          "Bank entry without booking time: account=%s, externalId=%s"
              .formatted(account, entry.externalId()));
    }
    return receivedBefore.atZone(ESTONIAN_ZONE).toLocalDate();
  }

  private BigDecimal normalizeAmount(BigDecimal amount) {
    var normalized = amount.setScale(2, RoundingMode.HALF_UP);
    if (amount.compareTo(normalized) != 0) {
      log.info("Normalized bank entry amount: original={}, normalized={}", amount, normalized);
    }
    return normalized;
  }
}
