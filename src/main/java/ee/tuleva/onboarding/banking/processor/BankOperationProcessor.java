package ee.tuleva.onboarding.banking.processor;

import static ee.tuleva.onboarding.banking.check.payment.PaymentCheckSeverity.WARNING;
import static ee.tuleva.onboarding.banking.check.payment.PaymentCheckType.UNCLASSIFIED_BANK_OPERATION;

import ee.tuleva.onboarding.banking.BankAccount;
import ee.tuleva.onboarding.banking.BankEntryReference;
import ee.tuleva.onboarding.banking.check.payment.PaymentCheckService;
import ee.tuleva.onboarding.banking.statement.BankStatementEntry;
import ee.tuleva.onboarding.ledger.BankReversals;
import ee.tuleva.onboarding.ledger.FundBankLedger;
import ee.tuleva.onboarding.ledger.FundBankLedger.BankCharge;
import ee.tuleva.onboarding.ledger.UnclassifiedEntryDetails;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.Set;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
@Slf4j
public class BankOperationProcessor {
  private static final ZoneId ESTONIAN_ZONE = ZoneId.of("Europe/Tallinn");
  private static final String FEES = "FEES";
  private static final String COMM = "COMM";
  private static final String INTR = "INTR";
  private static final String ADJT = "ADJT";
  private static final String OTHR = "OTHR";
  private static final String TRAD = "TRAD";
  private static final String SUBS = "SUBS";
  private static final String REDM = "REDM";
  private static final String BOOK = "BOOK";
  private static final Set<String> CODES_THE_BANK_REVERSES_AS_CHARGES_OR_INTEREST =
      Set.of(INTR, FEES, COMM, ADJT, OTHR);

  private final FundBankLedger fundBankLedger;
  private final BankReversals bankReversals;
  private final PaymentCheckService paymentCheckService;
  private final TradeSettlementParser tradeSettlementParser;

  public void processBankOperation(BankStatementEntry entry, BankAccount account) {
    if (entry.details() != null) {
      return;
    }

    if (entry.externalId() == null || entry.externalId().isBlank()) {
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

    var amount = normalizeAmount(entry.amount());
    var clearingAccount = account.ledgerAccount();
    var subFamilyCode = entry.subFamilyCode();

    var bookingDate = bookingDate(entry);

    if (entry.isReversal()
        && subFamilyCode != null
        && CODES_THE_BANK_REVERSES_AS_CHARGES_OR_INTEREST.contains(subFamilyCode)) {
      bankReversals.recordReversal(
          account.fund(),
          amount,
          externalReference,
          clearingAccount,
          bookingDate,
          entry.remittanceInformation());
      return;
    }

    switch (subFamilyCode) {
      case INTR -> recordInterest(entry, account, amount, externalReference, bookingDate);
      case FEES, COMM -> {
        log.info(
            "Bank fee charged: amount={}, externalRef={}, account={}, description={}",
            amount,
            externalReference,
            account,
            entry.remittanceInformation());
        fundBankLedger.recordCharge(
            BankCharge.BANK_FEE,
            account.fund(),
            amount,
            externalReference,
            clearingAccount,
            bookingDate,
            entry.remittanceInformation());
      }
      case ADJT, OTHR -> {
        log.info(
            "Bank adjustment: amount={}, externalRef={}, account={}, description={}",
            amount,
            externalReference,
            account,
            entry.remittanceInformation());
        fundBankLedger.recordBankAdjustment(
            account.fund(), amount, externalReference, clearingAccount, bookingDate);
      }
      case TRAD, SUBS, REDM -> {
        var tradeInfo = tradeSettlementParser.parse(entry.remittanceInformation());
        if (tradeInfo.isEmpty()) {
          parkInSuspense(
              entry, account, externalReference, amount, "unknown ticker or unreadable remittance");
          return;
        }
        var settlement = tradeInfo.get();
        var units = settlement.signedUnits(amount);
        log.info(
            "Trade settlement: amount={}, units={}, externalRef={}, account={}, ticker={}, isin={}",
            amount,
            units,
            externalReference,
            account,
            settlement.details().ticker(),
            settlement.details().isin());
        fundBankLedger.recordTradeSettlement(
            account.fund(),
            amount,
            units,
            externalReference,
            clearingAccount,
            settlement.details(),
            bookingDate);
      }
      case BOOK -> {
        if (!isManagementFeeRebate(entry.remittanceInformation())) {
          parkInSuspense(entry, account, externalReference, amount, "unknown subFamilyCode");
          return;
        }
        log.info(
            "Management fee rebate received: amount={}, externalRef={}, account={}, description={}",
            amount,
            externalReference,
            account,
            entry.remittanceInformation());
        fundBankLedger.recordManagementFeeRebate(
            account.fund(),
            amount,
            externalReference,
            clearingAccount,
            bookingDate,
            entry.remittanceInformation());
      }
      case null, default ->
          parkInSuspense(entry, account, externalReference, amount, "unknown subFamilyCode");
    }
  }

  private void recordInterest(
      BankStatementEntry entry,
      BankAccount account,
      BigDecimal amount,
      UUID externalReference,
      LocalDate bookingDate) {
    log.info(
        "Bank interest: amount={}, externalRef={}, account={}, description={}",
        amount,
        externalReference,
        account,
        entry.remittanceInformation());
    if (amount.signum() < 0) {
      fundBankLedger.recordCharge(
          BankCharge.OVERDRAFT_INTEREST,
          account.fund(),
          amount,
          externalReference,
          account.ledgerAccount(),
          bookingDate,
          entry.remittanceInformation());
      return;
    }
    fundBankLedger.recordInterestReceived(
        account.fund(),
        amount,
        externalReference,
        account.ledgerAccount(),
        bookingDate,
        entry.remittanceInformation());
  }

  private static boolean isManagementFeeRebate(@Nullable String remittanceInformation) {
    return remittanceInformation != null
        && remittanceInformation.toLowerCase().contains("kickback");
  }

  private void parkInSuspense(
      BankStatementEntry entry,
      BankAccount account,
      UUID externalReference,
      BigDecimal amount,
      String reason) {
    log.error(
        "Unclassified bank operation: account={}, externalId={}, amount={}, subFamilyCode={}, reason={}",
        account,
        entry.externalId(),
        entry.amount(),
        entry.subFamilyCode(),
        reason);
    paymentCheckService.record(
        UNCLASSIFIED_BANK_OPERATION,
        WARNING,
        externalReference.toString(),
        "cash parked in suspense, fund=%s, subFamilyCode=%s, reason=%s"
            .formatted(account.fund().getCode(), entry.subFamilyCode(), reason));
    fundBankLedger.recordUnclassifiedBankEntry(
        account.fund(),
        amount,
        externalReference,
        account.ledgerAccount(),
        bookingDate(entry),
        new UnclassifiedEntryDetails(
            null, null, entry.remittanceInformation(), entry.subFamilyCode()));
  }

  private static LocalDate bookingDate(BankStatementEntry entry) {
    var receivedBefore = entry.receivedBefore();
    if (receivedBefore == null) {
      throw new IllegalStateException(
          "Bank entry without booking time: externalId=%s".formatted(entry.externalId()));
    }
    return receivedBefore.atZone(ESTONIAN_ZONE).toLocalDate();
  }

  private BigDecimal normalizeAmount(BigDecimal amount) {
    var normalized = amount.setScale(2, RoundingMode.HALF_UP);
    if (amount.compareTo(normalized) != 0) {
      log.info("Normalized bank operation amount: original={}, normalized={}", amount, normalized);
    }
    return normalized;
  }
}
