package ee.tuleva.onboarding.ledger;

import static ee.tuleva.onboarding.ledger.LedgerTransaction.TransactionType.*;
import static ee.tuleva.onboarding.ledger.SavingsFundLedger.MetadataKey.*;
import static java.time.temporal.ChronoUnit.MICROS;

import ee.tuleva.onboarding.ledger.LedgerTransaction.TransactionType;
import ee.tuleva.onboarding.ledger.LedgerTransactionService.LedgerEntryDto;
import ee.tuleva.onboarding.tulevafund.TulevaFund;
import jakarta.transaction.Transactional;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.NullMarked;
import org.springframework.stereotype.Service;

@Slf4j
@Service
@NullMarked
@RequiredArgsConstructor
public class FundBankLedger {

  private static final ZoneId ESTONIAN_ZONE = ZoneId.of("Europe/Tallinn");

  private static final Map<TransactionType, SystemAccount> RECLASSIFICATION_TARGETS =
      Map.of(
          REGISTRAR_CONTRIBUTION, SystemAccount.REGISTRAR_CASH_SETTLEMENT,
          REGISTRAR_PAYOUT, SystemAccount.REGISTRAR_CASH_SETTLEMENT,
          MANAGEMENT_FEE_PAYMENT, SystemAccount.MANAGEMENT_FEE,
          MANAGEMENT_FEE_REBATE, SystemAccount.MANAGEMENT_FEE_REBATE,
          UNDERLYING_FUND_MANAGEMENT_FEE_PAYMENT, SystemAccount.UNDERLYING_FUND_MANAGEMENT_FEE,
          OWN_ACCOUNT_TRANSFER, SystemAccount.OWN_ACCOUNT_TRANSFER,
          BANK_FEE, SystemAccount.BANK_FEE);

  private final LedgerAccountService ledgerAccountService;
  private final LedgerTransactionService ledgerTransactionService;
  private final ReversedBankEntries reversedBankEntries;
  private final Clock clock;

  @Transactional
  public LedgerTransaction recordManagementFeePayment(
      TulevaFund fund,
      BigDecimal amount,
      UUID externalReference,
      String description,
      LocalDate bookingDate) {
    LedgerAccount managementFeeAccount = getSystemAccount(SystemAccount.MANAGEMENT_FEE, fund);
    LedgerAccount clearingAccount =
        getSystemAccount(SystemAccount.FUND_INVESTMENT_CASH_CLEARING, fund);

    return ledgerTransactionService.createTransaction(
        MANAGEMENT_FEE_PAYMENT,
        transactionDate(bookingDate),
        externalReference,
        describedAs(MANAGEMENT_FEE_PAYMENT, description),
        entry(managementFeeAccount, amount),
        entry(clearingAccount, amount.negate()));
  }

  @Transactional
  public LedgerTransaction recordBankFee(
      TulevaFund fund,
      BigDecimal amount,
      UUID externalReference,
      SystemAccount clearingAccount,
      LocalDate bookingDate,
      String description) {
    return recordCharge(
        BANK_FEE,
        SystemAccount.BANK_FEE,
        fund,
        amount,
        externalReference,
        clearingAccount,
        bookingDate,
        description);
  }

  @Transactional
  public LedgerTransaction recordFormerDepositaryFee(
      TulevaFund fund,
      BigDecimal amount,
      UUID externalReference,
      SystemAccount clearingAccount,
      LocalDate bookingDate,
      String description) {
    return recordCharge(
        BANK_FEE,
        SystemAccount.FORMER_DEPOSITARY_FEE,
        fund,
        amount,
        externalReference,
        clearingAccount,
        bookingDate,
        description);
  }

  @Transactional
  public LedgerTransaction recordOverdraftInterest(
      TulevaFund fund,
      BigDecimal amount,
      UUID externalReference,
      SystemAccount clearingAccount,
      LocalDate bookingDate,
      String description) {
    return recordCharge(
        INTEREST_RECEIVED,
        SystemAccount.OVERDRAFT_INTEREST,
        fund,
        amount,
        externalReference,
        clearingAccount,
        bookingDate,
        description);
  }

  private LedgerTransaction recordCharge(
      TransactionType transactionType,
      SystemAccount chargeAccount,
      TulevaFund fund,
      BigDecimal amount,
      UUID externalReference,
      SystemAccount clearingAccount,
      LocalDate bookingDate,
      String description) {
    return ledgerTransactionService.createTransaction(
        transactionType,
        transactionDate(bookingDate),
        externalReference,
        describedAs(transactionType, description),
        entry(getSystemAccount(chargeAccount, fund), amount.negate()),
        entry(getSystemAccount(clearingAccount, fund), amount));
  }

  @Transactional
  public LedgerTransaction recordInterestReceived(
      TulevaFund fund,
      BigDecimal amount,
      UUID externalReference,
      SystemAccount clearingAccount,
      LocalDate bookingDate,
      String description) {
    LedgerAccount clearingLedgerAccount = getSystemAccount(clearingAccount, fund);
    LedgerAccount interestIncomeAccount = getSystemAccount(SystemAccount.INTEREST_INCOME, fund);

    return ledgerTransactionService.createTransaction(
        INTEREST_RECEIVED,
        transactionDate(bookingDate),
        externalReference,
        describedAs(INTEREST_RECEIVED, description),
        entry(clearingLedgerAccount, amount),
        entry(interestIncomeAccount, amount.negate()));
  }

  @Transactional
  public LedgerTransaction recordReversal(
      TulevaFund fund,
      BigDecimal amount,
      UUID externalReference,
      SystemAccount clearingAccount,
      LocalDate bookingDate,
      String description) {
    LedgerAccount clearingLedgerAccount = getSystemAccount(clearingAccount, fund);
    Instant bookedAt = transactionDate(bookingDate);

    return reversedBankEntries
        .originalChargeOf(clearingLedgerAccount, amount, bookedAt, description)
        .map(
            original ->
                ledgerTransactionService.createTransaction(
                    original.getTransaction().getTransactionType(),
                    bookedAt,
                    externalReference,
                    reversing(original.getTransaction(), description),
                    entry(original.getAccount(), amount.negate()),
                    entry(clearingLedgerAccount, amount)))
        .orElseGet(
            () -> {
              log.warn(
                  "Reversal without its original entry in the ledger: fund={}, amount={},"
                      + " externalRef={}, description={}",
                  fund,
                  amount,
                  externalReference,
                  description);
              return ledgerTransactionService.createTransaction(
                  BANK_ADJUSTMENT,
                  bookedAt,
                  externalReference,
                  describedAs(BANK_ADJUSTMENT, description),
                  entry(
                      getSystemAccount(SystemAccount.UNPAIRED_BANK_REVERSAL, fund),
                      amount.negate()),
                  entry(clearingLedgerAccount, amount));
            });
  }

  private static Map<String, Object> reversing(LedgerTransaction original, String description) {
    return Map.of(
        OPERATION_TYPE.getKey(),
        original.getTransactionType().name(),
        DESCRIPTION.getKey(),
        description,
        REVERSAL_OF.getKey(),
        original.getId().toString());
  }

  @Transactional
  public LedgerTransaction recordManagementFeeRebate(
      TulevaFund fund,
      BigDecimal amount,
      UUID externalReference,
      SystemAccount clearingAccount,
      LocalDate bookingDate,
      String description) {
    LedgerAccount rebateIncomeAccount = getSystemAccount(SystemAccount.MANAGEMENT_FEE_REBATE, fund);
    LedgerAccount clearingLedgerAccount = getSystemAccount(clearingAccount, fund);

    return ledgerTransactionService.createTransaction(
        MANAGEMENT_FEE_REBATE,
        transactionDate(bookingDate),
        externalReference,
        describedAs(MANAGEMENT_FEE_REBATE, description),
        entry(clearingLedgerAccount, amount),
        entry(rebateIncomeAccount, amount.negate()));
  }

  @Transactional
  public LedgerTransaction recordUnderlyingFundManagementFeePayment(
      TulevaFund fund,
      BigDecimal amount,
      UUID externalReference,
      SystemAccount clearingAccount,
      LocalDate bookingDate,
      String description) {
    LedgerAccount underlyingFundFeeAccount =
        getSystemAccount(SystemAccount.UNDERLYING_FUND_MANAGEMENT_FEE, fund);
    LedgerAccount clearingLedgerAccount = getSystemAccount(clearingAccount, fund);

    return ledgerTransactionService.createTransaction(
        UNDERLYING_FUND_MANAGEMENT_FEE_PAYMENT,
        transactionDate(bookingDate),
        externalReference,
        describedAs(UNDERLYING_FUND_MANAGEMENT_FEE_PAYMENT, description),
        entry(underlyingFundFeeAccount, amount.negate()),
        entry(clearingLedgerAccount, amount));
  }

  @Transactional
  public LedgerTransaction recordBankAdjustment(
      TulevaFund fund,
      BigDecimal amount,
      UUID externalReference,
      SystemAccount clearingAccount,
      LocalDate bookingDate) {
    LedgerAccount bankAdjustmentAccount = getSystemAccount(SystemAccount.BANK_ADJUSTMENT, fund);
    LedgerAccount clearingLedgerAccount = getSystemAccount(clearingAccount, fund);

    Map<String, Object> metadata = Map.of(OPERATION_TYPE.getKey(), BANK_ADJUSTMENT.name());

    return ledgerTransactionService.createTransaction(
        BANK_ADJUSTMENT,
        transactionDate(bookingDate),
        externalReference,
        metadata,
        entry(bankAdjustmentAccount, amount.negate()),
        entry(clearingLedgerAccount, amount));
  }

  @Transactional
  public LedgerTransaction recordTradeSettlement(
      TulevaFund fund,
      BigDecimal amount,
      BigDecimal units,
      UUID externalReference,
      SystemAccount clearingAccount,
      TradeSettlementDetails trade,
      LocalDate bookingDate) {
    LedgerAccount clearingLedgerAccount = getSystemAccount(clearingAccount, fund);
    LedgerAccount tradeSettlementAccount =
        getInstrumentAccount(SystemAccount.TRADE_CASH_SETTLEMENT, fund, trade.isin());
    LedgerAccount securityUnitsAccount =
        getInstrumentAccount(SystemAccount.TRADE_UNIT_SETTLEMENT, fund, trade.isin());
    LedgerAccount securitiesCustodyAccount =
        getInstrumentAccount(SystemAccount.SECURITIES_CUSTODY, fund, trade.isin());

    Map<String, Object> metadata =
        Map.of(
            OPERATION_TYPE.getKey(), TRADE_SETTLEMENT.name(),
            BROKER_REFERENCE.getKey(), trade.brokerReference(),
            INSTRUMENT.getKey(), trade.isin(),
            TICKER.getKey(), trade.ticker(),
            DISPLAY_NAME.getKey(), trade.displayName(),
            PRICE.getKey(), trade.price());

    return ledgerTransactionService.createTransaction(
        TRADE_SETTLEMENT,
        transactionDate(bookingDate),
        externalReference,
        metadata,
        entry(clearingLedgerAccount, amount),
        entry(tradeSettlementAccount, amount.negate()),
        entry(securityUnitsAccount, units.negate()),
        entry(securitiesCustodyAccount, units));
  }

  public boolean hasLedgerEntry(UUID externalReference, TransactionType transactionType) {
    return ledgerTransactionService.existsByExternalReferenceAndTransactionType(
        externalReference, transactionType);
  }

  public boolean existsForExternalReference(UUID externalReference) {
    return ledgerTransactionService.existsByExternalReference(externalReference);
  }

  public boolean hasBankEntries(TulevaFund fund) {
    return ledgerTransactionService.hasEntriesForAccountName(
        SystemAccount.FUND_INVESTMENT_CASH_CLEARING.getAccountName(fund));
  }

  public long countUnresolvedUnclassifiedEntriesBefore(TulevaFund fund, Instant before) {
    var account = SystemAccount.UNCLASSIFIED_BANK_ENTRY.getAccountName(fund);
    return ledgerTransactionService.countUnresolvedBefore(UNCLASSIFIED_BANK_ENTRY, account, before);
  }

  public List<LedgerTransaction> findUnresolvedUnclassifiedEntries(TulevaFund fund) {
    return ledgerTransactionService.findUnresolvedByTransactionTypeAndAccountName(
        UNCLASSIFIED_BANK_ENTRY, SystemAccount.UNCLASSIFIED_BANK_ENTRY.getAccountName(fund));
  }

  @Transactional
  public LedgerTransaction reclassifySuspenseEntry(
      TulevaFund fund,
      BigDecimal amount,
      UUID externalReference,
      TransactionType targetType,
      LocalDate bookingDate) {
    var existing =
        ledgerTransactionService.findByExternalReferenceAndTransactionType(
            externalReference, targetType);
    if (existing.isPresent()) {
      return existing.get();
    }

    LedgerAccount suspenseAccount = getSystemAccount(SystemAccount.UNCLASSIFIED_BANK_ENTRY, fund);
    LedgerAccount targetAccount = getSystemAccount(reclassificationTarget(targetType), fund);

    return ledgerTransactionService.createTransaction(
        targetType,
        transactionDate(bookingDate),
        externalReference,
        describedAs(targetType, "Reclassified from suspense"),
        entry(suspenseAccount, amount),
        entry(targetAccount, amount.negate()));
  }

  private static SystemAccount reclassificationTarget(TransactionType targetType) {
    return Optional.ofNullable(RECLASSIFICATION_TARGETS.get(targetType))
        .orElseThrow(
            () ->
                new IllegalArgumentException(
                    "Unsupported reclassification target: targetType=%s".formatted(targetType)));
  }

  @Transactional
  public LedgerTransaction recordRegistrarContribution(
      TulevaFund fund,
      BigDecimal amount,
      UUID externalReference,
      LocalDate bookingDate,
      String description) {
    return recordRegistrarCashMovement(
        REGISTRAR_CONTRIBUTION, fund, amount, externalReference, bookingDate, description);
  }

  @Transactional
  public LedgerTransaction recordRegistrarPayout(
      TulevaFund fund,
      BigDecimal amount,
      UUID externalReference,
      LocalDate bookingDate,
      String description) {
    return recordRegistrarCashMovement(
        REGISTRAR_PAYOUT, fund, amount, externalReference, bookingDate, description);
  }

  private LedgerTransaction recordRegistrarCashMovement(
      TransactionType transactionType,
      TulevaFund fund,
      BigDecimal amount,
      UUID externalReference,
      LocalDate bookingDate,
      String description) {
    LedgerAccount cashAccount = getSystemAccount(SystemAccount.FUND_INVESTMENT_CASH_CLEARING, fund);
    LedgerAccount registrarAccount =
        getSystemAccount(SystemAccount.REGISTRAR_CASH_SETTLEMENT, fund);

    return ledgerTransactionService.createTransaction(
        transactionType,
        transactionDate(bookingDate),
        externalReference,
        describedAs(transactionType, description),
        entry(cashAccount, amount),
        entry(registrarAccount, amount.negate()));
  }

  @Transactional
  public LedgerTransaction recordUnclassifiedBankEntry(
      TulevaFund fund,
      BigDecimal amount,
      UUID externalReference,
      SystemAccount clearingAccount,
      LocalDate bookingDate,
      UnclassifiedEntryDetails details) {
    LedgerAccount cashAccount = getSystemAccount(clearingAccount, fund);
    LedgerAccount suspenseAccount = getSystemAccount(SystemAccount.UNCLASSIFIED_BANK_ENTRY, fund);

    var metadata = new HashMap<String, Object>();
    metadata.put(OPERATION_TYPE.getKey(), UNCLASSIFIED_BANK_ENTRY.name());
    if (details.counterpartyName() != null) {
      metadata.put(COUNTERPARTY_NAME.getKey(), details.counterpartyName());
    }
    if (details.counterpartyIban() != null) {
      metadata.put(COUNTERPARTY_IBAN.getKey(), details.counterpartyIban());
    }
    if (details.remittanceInformation() != null) {
      metadata.put(DESCRIPTION.getKey(), details.remittanceInformation());
    }
    if (details.subFamilyCode() != null) {
      metadata.put(SUB_FAMILY_CODE.getKey(), details.subFamilyCode());
    }

    return ledgerTransactionService.createTransaction(
        UNCLASSIFIED_BANK_ENTRY,
        transactionDate(bookingDate),
        externalReference,
        metadata,
        entry(cashAccount, amount),
        entry(suspenseAccount, amount.negate()));
  }

  @Transactional
  public LedgerTransaction recordOwnAccountTransfer(
      TulevaFund fund,
      BigDecimal amount,
      UUID externalReference,
      LocalDate bookingDate,
      String description) {
    LedgerAccount cashAccount = getSystemAccount(SystemAccount.FUND_INVESTMENT_CASH_CLEARING, fund);
    LedgerAccount ownTransferAccount = getSystemAccount(SystemAccount.OWN_ACCOUNT_TRANSFER, fund);

    return ledgerTransactionService.createTransaction(
        OWN_ACCOUNT_TRANSFER,
        transactionDate(bookingDate),
        externalReference,
        describedAs(OWN_ACCOUNT_TRANSFER, description),
        entry(cashAccount, amount),
        entry(ownTransferAccount, amount.negate()));
  }

  @Transactional
  public void seedOpeningBalanceIfFirstStatement(
      TulevaFund fund, BigDecimal openingBalance, LocalDate asOfDate) {
    if (hasBankEntries(fund)) {
      return;
    }
    recordOpeningBalance(fund, openingBalance, asOfDate);
    log.info("Seeded the opening balance: fund={}, asOfDate={}", fund, asOfDate);
  }

  @Transactional
  public LedgerTransaction recordOpeningBalance(
      TulevaFund fund, BigDecimal amount, LocalDate asOfDate) {
    var externalReference =
        UUID.nameUUIDFromBytes(("OPENING:" + fund.name()).getBytes(StandardCharsets.UTF_8));
    var existing =
        ledgerTransactionService.findByExternalReferenceAndTransactionType(
            externalReference, OPENING_BALANCE);
    if (existing.isPresent()) {
      return existing.get();
    }

    LedgerAccount cashAccount = getSystemAccount(SystemAccount.FUND_INVESTMENT_CASH_CLEARING, fund);
    LedgerAccount registrarAccount =
        getSystemAccount(SystemAccount.REGISTRAR_CASH_SETTLEMENT, fund);

    Map<String, Object> metadata = Map.of(OPERATION_TYPE.getKey(), OPENING_BALANCE.name());

    return ledgerTransactionService.createTransaction(
        OPENING_BALANCE,
        transactionDate(asOfDate),
        externalReference,
        metadata,
        entry(cashAccount, amount),
        entry(registrarAccount, amount.negate()));
  }

  private LedgerAccount getSystemAccount(SystemAccount systemAccount, TulevaFund fund) {
    return ledgerAccountService
        .findSystemAccount(systemAccount, fund)
        .orElseGet(() -> ledgerAccountService.createSystemAccount(systemAccount, fund));
  }

  private LedgerAccount getInstrumentAccount(
      SystemAccount systemAccount, TulevaFund fund, String isin) {
    var accountName = systemAccount.getAccountName(fund, isin);
    return ledgerAccountService
        .findSystemAccountByName(
            accountName, systemAccount.getAccountType(), systemAccount.getAssetType())
        .orElseGet(
            () ->
                ledgerAccountService.createSystemAccount(
                    accountName, systemAccount.getAccountType(), systemAccount.getAssetType()));
  }

  private Instant transactionDate(LocalDate bookingDate) {
    Instant now = Instant.now(clock);
    if (now.atZone(ESTONIAN_ZONE).toLocalDate().equals(bookingDate)) {
      return now;
    }
    return bookingDate.atTime(LocalTime.MAX).atZone(ESTONIAN_ZONE).toInstant().truncatedTo(MICROS);
  }

  private static Map<String, Object> describedAs(TransactionType type, String description) {
    return Map.of(OPERATION_TYPE.getKey(), type.name(), DESCRIPTION.getKey(), description);
  }

  private LedgerEntryDto entry(LedgerAccount account, BigDecimal amount) {
    return new LedgerEntryDto(account, amount);
  }
}
