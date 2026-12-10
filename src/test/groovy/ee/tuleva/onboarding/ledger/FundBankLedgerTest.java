package ee.tuleva.onboarding.ledger;

import static ee.tuleva.onboarding.ledger.LedgerTransaction.TransactionType.BANK_FEE;
import static ee.tuleva.onboarding.ledger.LedgerTransaction.TransactionType.UNDERLYING_FUND_MANAGEMENT_FEE_PAYMENT;
import static ee.tuleva.onboarding.ledger.SystemAccount.*;
import static ee.tuleva.onboarding.tulevafund.TulevaFund.TKF100;
import static ee.tuleva.onboarding.tulevafund.TulevaFund.TUK00;
import static ee.tuleva.onboarding.tulevafund.TulevaFund.TUK75;
import static ee.tuleva.onboarding.tulevafund.TulevaFund.TUV100;
import static java.math.BigDecimal.ZERO;
import static java.util.UUID.randomUUID;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ee.tuleva.onboarding.ledger.FundBankLedger.BankCharge;
import ee.tuleva.onboarding.time.ClockHolder;
import ee.tuleva.onboarding.tulevafund.TulevaFund;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.context.annotation.Import;

@DataJpaTest
@Import(LedgerJpaTestConfiguration.class)
class FundBankLedgerTest {

  private static final LocalDate BOOKING_DATE = LocalDate.of(2026, 5, 28);
  private static final Instant AFTER_EVERY_BOOKING = Instant.parse("2100-01-01T00:00:00Z");

  @Autowired LedgerService ledgerService;
  @Autowired LedgerAccountService ledgerAccountService;
  @Autowired FundBankLedger fundBankLedger;

  @AfterEach
  void tearDown() {
    ClockHolder.setDefaultClock();
  }

  @Test
  void recordManagementFeePayment_createsCorrectLedgerEntries() {
    var feeAmount = new BigDecimal("742.34");
    var externalReference = randomUUID();
    var description = "Valitsemistasu 02.-28.02.26";
    var managementFeeBefore = getSystemAccount(MANAGEMENT_FEE, TKF100).getBalance();
    var cashClearingBefore = getSystemAccount(FUND_INVESTMENT_CASH_CLEARING, TKF100).getBalance();

    var transaction =
        fundBankLedger.recordManagementFeePayment(
            TKF100, feeAmount, externalReference, description, BOOKING_DATE);

    assertThat(transaction.getMetadata().get("operationType")).isEqualTo("MANAGEMENT_FEE_PAYMENT");
    assertThat(transaction.getMetadata().get("description")).isEqualTo(description);
    assertThat(transaction.getExternalReference()).isEqualTo(externalReference);
    assertThat(deltaSince(managementFeeBefore, getSystemAccount(MANAGEMENT_FEE, TKF100)))
        .isEqualByComparingTo(feeAmount);
    assertThat(
            deltaSince(cashClearingBefore, getSystemAccount(FUND_INVESTMENT_CASH_CLEARING, TKF100)))
        .isEqualByComparingTo(feeAmount.negate());
    verifyDoubleEntry(transaction);
  }

  @Test
  void recordBankFee_createsCorrectLedgerEntries() {
    var amount = new BigDecimal("-1.50");
    var externalReference = randomUUID();
    var bankFeeBefore = getSystemAccount(SystemAccount.BANK_FEE, TKF100).getBalance();
    var clearingBefore = getSystemAccount(INCOMING_PAYMENTS_CLEARING, TKF100).getBalance();

    var transaction =
        fundBankLedger.recordCharge(
            BankCharge.BANK_FEE,
            TKF100,
            amount,
            externalReference,
            INCOMING_PAYMENTS_CLEARING,
            BOOKING_DATE,
            "Teenustasu");

    assertThat(transaction.getMetadata())
        .isEqualTo(Map.of("operationType", "BANK_FEE", "description", "Teenustasu"));
    assertThat(transaction.getExternalReference()).isEqualTo(externalReference);
    assertThat(deltaSince(bankFeeBefore, getSystemAccount(SystemAccount.BANK_FEE, TKF100)))
        .isEqualByComparingTo(amount.negate());
    assertThat(deltaSince(clearingBefore, getSystemAccount(INCOMING_PAYMENTS_CLEARING, TKF100)))
        .isEqualByComparingTo(amount);
    verifyDoubleEntry(transaction);
  }

  @Test
  void recordInterestReceived_createsCorrectLedgerEntries() {
    var amount = new BigDecimal("5.00");
    var externalReference = randomUUID();
    var clearingBefore = getSystemAccount(INCOMING_PAYMENTS_CLEARING, TKF100).getBalance();
    var interestIncomeBefore = getSystemAccount(INTEREST_INCOME, TKF100).getBalance();

    var transaction =
        fundBankLedger.recordInterestReceived(
            TKF100, amount, externalReference, INCOMING_PAYMENTS_CLEARING, BOOKING_DATE, "Intress");

    assertThat(transaction.getMetadata())
        .isEqualTo(Map.of("operationType", "INTEREST_RECEIVED", "description", "Intress"));
    assertThat(transaction.getExternalReference()).isEqualTo(externalReference);
    assertThat(deltaSince(clearingBefore, getSystemAccount(INCOMING_PAYMENTS_CLEARING, TKF100)))
        .isEqualByComparingTo(amount);
    assertThat(deltaSince(interestIncomeBefore, getSystemAccount(INTEREST_INCOME, TKF100)))
        .isEqualByComparingTo(amount.negate());
    verifyDoubleEntry(transaction);
  }

  @Test
  void
      recordOverdraftInterest_chargesTheInterestTheBankDebitedToTheFundsOverdraftInterestAccount() {
    var amount = new BigDecimal("-1.25");
    var externalReference = randomUUID();
    var clearingBefore = getSystemAccount(FUND_INVESTMENT_CASH_CLEARING, TUK75).getBalance();
    var interestIncomeBefore = getSystemAccount(INTEREST_INCOME, TUK75).getBalance();

    var transaction =
        fundBankLedger.recordCharge(
            BankCharge.OVERDRAFT_INTEREST,
            TUK75,
            amount,
            externalReference,
            FUND_INVESTMENT_CASH_CLEARING,
            BOOKING_DATE,
            "arvelduskrediidi intress");

    assertThat(transaction.getMetadata())
        .isEqualTo(
            Map.of(
                "operationType", "INTEREST_RECEIVED", "description", "arvelduskrediidi intress"));
    assertThat(transaction.getExternalReference()).isEqualTo(externalReference);
    assertThat(getSystemAccount(OVERDRAFT_INTEREST, TUK75).getBalance())
        .isEqualByComparingTo("1.25");
    assertThat(deltaSince(clearingBefore, getSystemAccount(FUND_INVESTMENT_CASH_CLEARING, TUK75)))
        .isEqualByComparingTo(amount);
    assertThat(deltaSince(interestIncomeBefore, getSystemAccount(INTEREST_INCOME, TUK75))).isZero();
    verifyDoubleEntry(transaction);
  }

  @Test
  void recordFormerDepositaryFee_booksTheInvoiceOnTheFormerDepositaryFeeAccountNotAsABankFee() {
    var cashBefore = getSystemAccount(FUND_INVESTMENT_CASH_CLEARING, TUV100).getBalance();
    var bankFeeBefore = getSystemAccount(SystemAccount.BANK_FEE, TUV100).getBalance();

    var transaction =
        fundBankLedger.recordCharge(
            BankCharge.FORMER_DEPOSITARY_FEE,
            TUV100,
            new BigDecimal("-515.45"),
            randomUUID(),
            FUND_INVESTMENT_CASH_CLEARING,
            BOOKING_DATE,
            "Arve nr 18-03-2026-1");

    assertThat(transaction.getTransactionType()).isEqualTo(BANK_FEE);
    assertThat(transaction.getMetadata())
        .isEqualTo(Map.of("operationType", "BANK_FEE", "description", "Arve nr 18-03-2026-1"));
    assertThat(getSystemAccount(FORMER_DEPOSITARY_FEE, TUV100).getBalance())
        .isEqualByComparingTo("515.45");
    assertThat(deltaSince(cashBefore, getSystemAccount(FUND_INVESTMENT_CASH_CLEARING, TUV100)))
        .isEqualByComparingTo("-515.45");
    assertThat(deltaSince(bankFeeBefore, getSystemAccount(SystemAccount.BANK_FEE, TUV100)))
        .isZero();
    verifyDoubleEntry(transaction);
  }

  @Test
  void recordManagementFeeRebate_createsCorrectLedgerEntries() {
    var amount = new BigDecimal("4370.58");
    var externalReference = randomUUID();
    var description = "Management fee kickback VP68168 02/2026";
    var cashClearingBefore = getSystemAccount(FUND_INVESTMENT_CASH_CLEARING, TKF100).getBalance();
    var managementFeeRebateBefore = getSystemAccount(MANAGEMENT_FEE_REBATE, TKF100).getBalance();

    var transaction =
        fundBankLedger.recordManagementFeeRebate(
            TKF100,
            amount,
            externalReference,
            FUND_INVESTMENT_CASH_CLEARING,
            BOOKING_DATE,
            description);

    assertThat(transaction.getMetadata().get("operationType")).isEqualTo("MANAGEMENT_FEE_REBATE");
    assertThat(transaction.getMetadata().get("description")).isEqualTo(description);
    assertThat(transaction.getExternalReference()).isEqualTo(externalReference);
    assertThat(
            deltaSince(cashClearingBefore, getSystemAccount(FUND_INVESTMENT_CASH_CLEARING, TKF100)))
        .isEqualByComparingTo(amount);
    assertThat(
            deltaSince(managementFeeRebateBefore, getSystemAccount(MANAGEMENT_FEE_REBATE, TKF100)))
        .isEqualByComparingTo(amount.negate());
    verifyDoubleEntry(transaction);
  }

  @Test
  void recordUnderlyingFundManagementFeePayment_booksTheOutgoingCashOnItsOwnExpenseAccount() {
    var amount = new BigDecimal("-50.00");
    var externalReference = randomUUID();
    var description = "BR tasud TUK75";
    var cashClearingBefore = getSystemAccount(FUND_INVESTMENT_CASH_CLEARING, TUK75).getBalance();
    var underlyingFeeBefore = getSystemAccount(UNDERLYING_FUND_MANAGEMENT_FEE, TUK75).getBalance();
    var managementFeeBefore = getSystemAccount(MANAGEMENT_FEE, TUK75).getBalance();

    var transaction =
        fundBankLedger.recordUnderlyingFundManagementFeePayment(
            TUK75,
            amount,
            externalReference,
            FUND_INVESTMENT_CASH_CLEARING,
            BOOKING_DATE,
            description);

    assertThat(transaction.getTransactionType()).isEqualTo(UNDERLYING_FUND_MANAGEMENT_FEE_PAYMENT);
    assertThat(transaction.getMetadata().get("operationType"))
        .isEqualTo("UNDERLYING_FUND_MANAGEMENT_FEE_PAYMENT");
    assertThat(transaction.getMetadata().get("description")).isEqualTo(description);
    assertThat(transaction.getExternalReference()).isEqualTo(externalReference);
    assertThat(
            deltaSince(
                underlyingFeeBefore, getSystemAccount(UNDERLYING_FUND_MANAGEMENT_FEE, TUK75)))
        .isEqualByComparingTo(new BigDecimal("50.00"));
    assertThat(
            deltaSince(cashClearingBefore, getSystemAccount(FUND_INVESTMENT_CASH_CLEARING, TUK75)))
        .isEqualByComparingTo(amount);
    assertThat(deltaSince(managementFeeBefore, getSystemAccount(MANAGEMENT_FEE, TUK75)))
        .isEqualByComparingTo(ZERO);
    verifyDoubleEntry(transaction);
  }

  @Test
  void recordBankAdjustment_createsCorrectLedgerEntries() {
    var amount = new BigDecimal("0.500");
    var externalReference = randomUUID();
    var bankAdjustmentBefore = getSystemAccount(BANK_ADJUSTMENT, TKF100).getBalance();
    var clearingBefore = getSystemAccount(INCOMING_PAYMENTS_CLEARING, TKF100).getBalance();

    var transaction =
        fundBankLedger.recordBankAdjustment(
            TKF100, amount, externalReference, INCOMING_PAYMENTS_CLEARING, BOOKING_DATE);

    assertThat(transaction.getMetadata().get("operationType")).isEqualTo("BANK_ADJUSTMENT");
    assertThat(transaction.getExternalReference()).isEqualTo(externalReference);
    assertThat(deltaSince(bankAdjustmentBefore, getSystemAccount(BANK_ADJUSTMENT, TKF100)))
        .isEqualByComparingTo(amount.negate());
    assertThat(deltaSince(clearingBefore, getSystemAccount(INCOMING_PAYMENTS_CLEARING, TKF100)))
        .isEqualByComparingTo(amount);
    verifyDoubleEntry(transaction);
  }

  @Test
  void recordTradeSettlement_createsAFourEntryTransactionCarryingTheBanksReferenceAndPrice() {
    var amount = new BigDecimal("-209025.86");
    var units = new BigDecimal("11704.00000");
    var externalReference = randomUUID();
    var isin = "LU1291102447";
    var cashClearingBefore = getSystemAccount(FUND_INVESTMENT_CASH_CLEARING, TKF100).getBalance();

    var transaction =
        fundBankLedger.recordTradeSettlement(
            TKF100,
            amount,
            units,
            externalReference,
            FUND_INVESTMENT_CASH_CLEARING,
            new TradeSettlementDetails(
                "DLA0553690",
                isin,
                "EJAP",
                "BNP Paribas Easy MSCI Japan Min TE UCITS ETF",
                new BigDecimal("17.864")),
            BOOKING_DATE);

    assertThat(transaction.getMetadata())
        .isEqualTo(
            Map.of(
                "operationType", "TRADE_SETTLEMENT",
                "brokerReference", "DLA0553690",
                "instrument", isin,
                "ticker", "EJAP",
                "displayName", "BNP Paribas Easy MSCI Japan Min TE UCITS ETF",
                "price", new BigDecimal("17.864")));
    assertThat(transaction.getExternalReference()).isEqualTo(externalReference);
    assertThat(transaction.getEntries()).hasSize(4);
    assertThat(
            deltaSince(cashClearingBefore, getSystemAccount(FUND_INVESTMENT_CASH_CLEARING, TKF100)))
        .isEqualByComparingTo(amount);
    assertThat(getInstrumentAccount(TRADE_CASH_SETTLEMENT, TKF100, isin).getBalance())
        .isEqualByComparingTo(amount.negate());
    assertThat(getInstrumentAccount(TRADE_UNIT_SETTLEMENT, TKF100, isin).getBalance())
        .isEqualByComparingTo(units.negate());
    assertThat(getInstrumentAccount(SECURITIES_CUSTODY, TKF100, isin).getBalance())
        .isEqualByComparingTo(units);
    verifyDoubleEntry(transaction);
  }

  @Test
  void recordTradeSettlement_createsPerInstrumentAccounts() {
    var amount1 = new BigDecimal("-209025.86");
    var units1 = new BigDecimal("11704.00000");
    var amount2 = new BigDecimal("-995467.50");
    var units2 = new BigDecimal("19422.00000");
    var isin1 = "LU1291102447";
    var isin2 = "IE00BJZ2DC62";

    fundBankLedger.recordTradeSettlement(
        TKF100,
        amount1,
        units1,
        randomUUID(),
        FUND_INVESTMENT_CASH_CLEARING,
        new TradeSettlementDetails(
            "DLA0553690", isin1, "EJAP", "BNP Japan", new BigDecimal("17.864")),
        BOOKING_DATE);
    fundBankLedger.recordTradeSettlement(
        TKF100,
        amount2,
        units2,
        randomUUID(),
        FUND_INVESTMENT_CASH_CLEARING,
        new TradeSettlementDetails(
            "DLA0553685", isin2, "XRSM", "Xtrackers USA", new BigDecimal("51.25")),
        BOOKING_DATE);

    assertThat(getInstrumentAccount(TRADE_CASH_SETTLEMENT, TKF100, isin1).getBalance())
        .isEqualByComparingTo(amount1.negate());
    assertThat(getInstrumentAccount(TRADE_CASH_SETTLEMENT, TKF100, isin2).getBalance())
        .isEqualByComparingTo(amount2.negate());
    assertThat(getInstrumentAccount(TRADE_UNIT_SETTLEMENT, TKF100, isin1).getBalance())
        .isEqualByComparingTo(units1.negate());
    assertThat(getInstrumentAccount(TRADE_UNIT_SETTLEMENT, TKF100, isin2).getBalance())
        .isEqualByComparingTo(units2.negate());
  }

  @Test
  void bankOperations_areQualifiedByFund() {
    var isin = "IE00BFG1TM61";
    var cashClearingBefore = getSystemAccount(FUND_INVESTMENT_CASH_CLEARING, TUK75).getBalance();
    var bankFeeTkf100Before = getSystemAccount(SystemAccount.BANK_FEE, TKF100).getBalance();

    fundBankLedger.recordCharge(
        BankCharge.BANK_FEE,
        TUK75,
        new BigDecimal("-2.50"),
        randomUUID(),
        FUND_INVESTMENT_CASH_CLEARING,
        BOOKING_DATE,
        "Teenustasu");
    var tradeSettlement =
        fundBankLedger.recordTradeSettlement(
            TUK75,
            new BigDecimal("-999000.00"),
            new BigDecimal("29000.00000"),
            randomUUID(),
            FUND_INVESTMENT_CASH_CLEARING,
            new TradeSettlementDetails(
                "DLA0544429",
                isin,
                "BDWTEIA",
                "iShares Developed World Screened Index Fund",
                new BigDecimal("34.448275862")),
            BOOKING_DATE);

    assertThat(getSystemAccount(SystemAccount.BANK_FEE, TUK75).getName())
        .isEqualTo("BANK_FEE:TUK75");
    assertThat(getSystemAccount(FUND_INVESTMENT_CASH_CLEARING, TUK75).getName())
        .isEqualTo("FUND_INVESTMENT_CASH_CLEARING:TUK75");
    assertThat(
            deltaSince(cashClearingBefore, getSystemAccount(FUND_INVESTMENT_CASH_CLEARING, TUK75)))
        .isEqualByComparingTo(new BigDecimal("-999002.50"));
    assertThat(getInstrumentAccount(SECURITIES_CUSTODY, TUK75, isin).getName())
        .isEqualTo("SECURITIES_CUSTODY:TUK75:" + isin);
    assertThat(deltaSince(bankFeeTkf100Before, getSystemAccount(SystemAccount.BANK_FEE, TKF100)))
        .isEqualByComparingTo(ZERO);
    verifyDoubleEntry(tradeSettlement);
  }

  @Test
  void hasLedgerEntry_checksReferenceAndTransactionType() {
    var externalReference = randomUUID();
    fundBankLedger.recordCharge(
        BankCharge.BANK_FEE,
        TKF100,
        new BigDecimal("-1.50"),
        externalReference,
        INCOMING_PAYMENTS_CLEARING,
        BOOKING_DATE,
        "Teenustasu");

    assertThat(fundBankLedger.hasLedgerEntry(externalReference, BANK_FEE)).isTrue();
    assertThat(fundBankLedger.hasLedgerEntry(randomUUID(), BANK_FEE)).isFalse();
    assertThat(
            fundBankLedger.hasLedgerEntry(
                externalReference, LedgerTransaction.TransactionType.INTEREST_RECEIVED))
        .isFalse();
  }

  @Test
  void recordManagementFeePayment_usesBookingDateWhenDifferentFromToday() {
    ClockHolder.setClock(Clock.fixed(Instant.parse("2025-10-02T12:00:00Z"), ZoneId.of("UTC")));

    var transaction =
        fundBankLedger.recordManagementFeePayment(
            TKF100,
            new BigDecimal("742.34"),
            randomUUID(),
            "Valitsemistasu",
            LocalDate.of(2025, 10, 1));

    assertThat(transaction.getTransactionDate()).isBefore(Instant.parse("2025-10-02T00:00:00Z"));
  }

  @Test
  void recordManagementFeePayment_usesClockWhenSameDay() {
    var clockInstant = Instant.parse("2025-10-01T14:54:35Z");
    ClockHolder.setClock(Clock.fixed(clockInstant, ZoneId.of("UTC")));

    var transaction =
        fundBankLedger.recordManagementFeePayment(
            TKF100,
            new BigDecimal("742.34"),
            randomUUID(),
            "Valitsemistasu",
            LocalDate.of(2025, 10, 1));

    assertThat(transaction.getTransactionDate()).isEqualTo(clockInstant);
  }

  @Test
  void recordRegistrarContribution_movesCashAgainstRegistrarSettlement() {
    var amount = new BigDecimal("1000000.00");
    var externalReference = randomUUID();
    var cashClearingBefore = getSystemAccount(FUND_INVESTMENT_CASH_CLEARING, TUK75).getBalance();
    var registrarSettlementBefore = getSystemAccount(REGISTRAR_CASH_SETTLEMENT, TUK75).getBalance();

    var transaction =
        fundBankLedger.recordRegistrarContribution(
            TUK75, amount, externalReference, BOOKING_DATE, "EPIS osakute laekumine");

    assertThat(transaction.getTransactionType())
        .isEqualTo(LedgerTransaction.TransactionType.REGISTRAR_CONTRIBUTION);
    assertThat(transaction.getExternalReference()).isEqualTo(externalReference);
    assertThat(transaction.getMetadata().get("operationType")).isEqualTo("REGISTRAR_CONTRIBUTION");
    assertThat(transaction.getMetadata().get("description")).isEqualTo("EPIS osakute laekumine");
    assertThat(
            deltaSince(cashClearingBefore, getSystemAccount(FUND_INVESTMENT_CASH_CLEARING, TUK75)))
        .isEqualByComparingTo(amount);
    assertThat(
            deltaSince(
                registrarSettlementBefore, getSystemAccount(REGISTRAR_CASH_SETTLEMENT, TUK75)))
        .isEqualByComparingTo(amount.negate());
    assertThat(getSystemAccount(REGISTRAR_CASH_SETTLEMENT, TUK75).getName())
        .isEqualTo("REGISTRAR_CASH_SETTLEMENT:TUK75");
    verifyDoubleEntry(transaction);
  }

  @Test
  void recordRegistrarPayout_movesCashOutAgainstRegistrarSettlement() {
    var amount = new BigDecimal("-250000.00");
    var externalReference = randomUUID();
    var cashClearingBefore = getSystemAccount(FUND_INVESTMENT_CASH_CLEARING, TUK75).getBalance();
    var registrarSettlementBefore = getSystemAccount(REGISTRAR_CASH_SETTLEMENT, TUK75).getBalance();

    var transaction =
        fundBankLedger.recordRegistrarPayout(
            TUK75, amount, externalReference, BOOKING_DATE, "EPIS väljamaksed");

    assertThat(transaction.getTransactionType())
        .isEqualTo(LedgerTransaction.TransactionType.REGISTRAR_PAYOUT);
    assertThat(
            deltaSince(cashClearingBefore, getSystemAccount(FUND_INVESTMENT_CASH_CLEARING, TUK75)))
        .isEqualByComparingTo(amount);
    assertThat(
            deltaSince(
                registrarSettlementBefore, getSystemAccount(REGISTRAR_CASH_SETTLEMENT, TUK75)))
        .isEqualByComparingTo(amount.negate());
    verifyDoubleEntry(transaction);
  }

  @Test
  void recordUnclassifiedBankEntry_booksCashCorrectlyAndParksCounterLegInSuspense() {
    var amount = new BigDecimal("99.99");
    var externalReference = randomUUID();
    var details =
        new UnclassifiedEntryDetails(
            "Mystery Counterparty OU", "EE001234567890123499", "Selgituseta laekumine", "OTHR");
    var cashClearingBefore = getSystemAccount(FUND_INVESTMENT_CASH_CLEARING, TUK75).getBalance();
    var unclassifiedBefore = getSystemAccount(UNCLASSIFIED_BANK_ENTRY, TUK75).getBalance();

    var transaction =
        fundBankLedger.recordUnclassifiedBankEntry(
            TUK75, amount, externalReference, FUND_INVESTMENT_CASH_CLEARING, BOOKING_DATE, details);

    assertThat(transaction.getTransactionType())
        .isEqualTo(LedgerTransaction.TransactionType.UNCLASSIFIED_BANK_ENTRY);
    assertThat(transaction.getMetadata())
        .containsEntry("counterpartyName", "Mystery Counterparty OU")
        .containsEntry("counterpartyIban", "EE001234567890123499")
        .containsEntry("description", "Selgituseta laekumine")
        .containsEntry("subFamilyCode", "OTHR");
    assertThat(
            deltaSince(cashClearingBefore, getSystemAccount(FUND_INVESTMENT_CASH_CLEARING, TUK75)))
        .isEqualByComparingTo(amount);
    assertThat(deltaSince(unclassifiedBefore, getSystemAccount(UNCLASSIFIED_BANK_ENTRY, TUK75)))
        .isEqualByComparingTo(amount.negate());
    verifyDoubleEntry(transaction);
  }

  @Test
  void recordOpeningBalance_postsAtEndOfHistoricDateWithDeterministicReference() {
    ClockHolder.setClock(Clock.fixed(Instant.parse("2026-08-17T12:00:00Z"), ZoneId.of("UTC")));
    var amount = new BigDecimal("500000.00");
    var asOfDate = LocalDate.of(2026, 1, 31);
    var cashClearingBefore = getSystemAccount(FUND_INVESTMENT_CASH_CLEARING, TUK75).getBalance();
    var registrarSettlementBefore = getSystemAccount(REGISTRAR_CASH_SETTLEMENT, TUK75).getBalance();

    var transaction = fundBankLedger.recordOpeningBalance(TUK75, amount, asOfDate);

    assertThat(transaction.getTransactionType())
        .isEqualTo(LedgerTransaction.TransactionType.OPENING_BALANCE);
    assertThat(transaction.getTransactionDate())
        .isBefore(Instant.parse("2026-02-01T00:00:00Z"))
        .isAfter(Instant.parse("2026-01-31T00:00:00Z"));
    assertThat(
            deltaSince(cashClearingBefore, getSystemAccount(FUND_INVESTMENT_CASH_CLEARING, TUK75)))
        .isEqualByComparingTo(amount);
    assertThat(
            deltaSince(
                registrarSettlementBefore, getSystemAccount(REGISTRAR_CASH_SETTLEMENT, TUK75)))
        .isEqualByComparingTo(amount.negate());

    var replay = fundBankLedger.recordOpeningBalance(TUK75, amount, asOfDate);

    assertThat(replay).isEqualTo(transaction);
    assertThat(
            deltaSince(cashClearingBefore, getSystemAccount(FUND_INVESTMENT_CASH_CLEARING, TUK75)))
        .isEqualByComparingTo(amount);
  }

  @Test
  void recordOwnAccountTransfer_booksCashAgainstTheOwnTransferAccount() {
    var cashClearingBefore = getSystemAccount(FUND_INVESTMENT_CASH_CLEARING, TUK75).getBalance();
    var ownAccountTransferBefore = getSystemAccount(OWN_ACCOUNT_TRANSFER, TUK75).getBalance();
    var externalReference = randomUUID();

    var transaction =
        fundBankLedger.recordOwnAccountTransfer(
            TUK75,
            new BigDecimal("1633975.32"),
            externalReference,
            BOOKING_DATE,
            "Ülekanne fondi teisele kontole");

    assertThat(transaction).isNotNull();
    assertThat(transaction.getTransactionType())
        .isEqualTo(LedgerTransaction.TransactionType.OWN_ACCOUNT_TRANSFER);
    assertThat(transaction.getExternalReference()).isEqualTo(externalReference);
    assertThat(transaction.getMetadata().get("description"))
        .isEqualTo("Ülekanne fondi teisele kontole");
    assertThat(
            deltaSince(cashClearingBefore, getSystemAccount(FUND_INVESTMENT_CASH_CLEARING, TUK75)))
        .isEqualByComparingTo(new BigDecimal("1633975.32"));
    assertThat(deltaSince(ownAccountTransferBefore, getSystemAccount(OWN_ACCOUNT_TRANSFER, TUK75)))
        .isEqualByComparingTo(new BigDecimal("-1633975.32"));
    verifyDoubleEntry(transaction);
  }

  @Test
  void recordOwnAccountTransfer_booksOutgoingTransfersWithTheOppositeSign() {
    var cashClearingBefore = getSystemAccount(FUND_INVESTMENT_CASH_CLEARING, TUK75).getBalance();
    var ownAccountTransferBefore = getSystemAccount(OWN_ACCOUNT_TRANSFER, TUK75).getBalance();

    fundBankLedger.recordOwnAccountTransfer(
        TUK75, new BigDecimal("-50000.00"), randomUUID(), BOOKING_DATE, "Ülekanne");

    assertThat(
            deltaSince(cashClearingBefore, getSystemAccount(FUND_INVESTMENT_CASH_CLEARING, TUK75)))
        .isEqualByComparingTo(new BigDecimal("-50000.00"));
    assertThat(deltaSince(ownAccountTransferBefore, getSystemAccount(OWN_ACCOUNT_TRANSFER, TUK75)))
        .isEqualByComparingTo(new BigDecimal("50000.00"));
  }

  @Test
  void seedOpeningBalanceIfFirstStatement_booksOnceAndOnlyOnAnUntouchedAccount() {
    var openingBalance = new BigDecimal("123456.78");
    var asOfDate = LocalDate.of(2026, 1, 31);
    var cashClearingBefore = getSystemAccount(FUND_INVESTMENT_CASH_CLEARING, TUK75).getBalance();
    var registrarSettlementBefore = getSystemAccount(REGISTRAR_CASH_SETTLEMENT, TUK75).getBalance();

    fundBankLedger.seedOpeningBalanceIfFirstStatement(TUK75, openingBalance, asOfDate);

    assertThat(
            deltaSince(cashClearingBefore, getSystemAccount(FUND_INVESTMENT_CASH_CLEARING, TUK75)))
        .isEqualByComparingTo(openingBalance);
    assertThat(
            deltaSince(
                registrarSettlementBefore, getSystemAccount(REGISTRAR_CASH_SETTLEMENT, TUK75)))
        .isEqualByComparingTo(openingBalance.negate());

    fundBankLedger.seedOpeningBalanceIfFirstStatement(TUK75, new BigDecimal("999.99"), asOfDate);

    assertThat(
            deltaSince(cashClearingBefore, getSystemAccount(FUND_INVESTMENT_CASH_CLEARING, TUK75)))
        .isEqualByComparingTo(openingBalance);
  }

  @Test
  void seedOpeningBalanceIfFirstStatement_skipsWhenTheCashAccountAlreadyHasEntries() {
    var cashClearingBefore = getSystemAccount(FUND_INVESTMENT_CASH_CLEARING, TUK75).getBalance();

    fundBankLedger.recordCharge(
        BankCharge.BANK_FEE,
        TUK75,
        new BigDecimal("-1.00"),
        randomUUID(),
        FUND_INVESTMENT_CASH_CLEARING,
        BOOKING_DATE,
        "Teenustasu");

    fundBankLedger.seedOpeningBalanceIfFirstStatement(
        TUK75, new BigDecimal("123456.78"), LocalDate.of(2026, 1, 31));

    assertThat(
            deltaSince(cashClearingBefore, getSystemAccount(FUND_INVESTMENT_CASH_CLEARING, TUK75)))
        .isEqualByComparingTo(new BigDecimal("-1.00"));
  }

  @Test
  void hasBankEntries_turnsTrueWithTheCashAccountsFirstEntry() {
    assertThat(fundBankLedger.hasBankEntries(TUK75)).isFalse();

    fundBankLedger.recordCharge(
        BankCharge.BANK_FEE,
        TUK75,
        new BigDecimal("-1.00"),
        randomUUID(),
        FUND_INVESTMENT_CASH_CLEARING,
        BOOKING_DATE,
        "Teenustasu");

    assertThat(fundBankLedger.hasBankEntries(TUK75)).isTrue();
    assertThat(fundBankLedger.hasBankEntries(TUK00)).isFalse();
  }

  @Test
  void reclassifySuspenseEntry_rejectsUnsupportedTargetTypes() {
    assertThatThrownBy(
            () ->
                fundBankLedger.reclassifySuspenseEntry(
                    TUK75,
                    new BigDecimal("10.00"),
                    randomUUID(),
                    LedgerTransaction.TransactionType.TRADE_SETTLEMENT,
                    BOOKING_DATE))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("TRADE_SETTLEMENT");
  }

  @Test
  void existsForExternalReference_isClassificationIndependent() {
    var externalReference = randomUUID();
    fundBankLedger.recordUnclassifiedBankEntry(
        TUK75,
        new BigDecimal("10.00"),
        externalReference,
        FUND_INVESTMENT_CASH_CLEARING,
        BOOKING_DATE,
        new UnclassifiedEntryDetails(null, null, null, "OTHR"));

    assertThat(fundBankLedger.existsForExternalReference(externalReference)).isTrue();
    assertThat(fundBankLedger.existsForExternalReference(randomUUID())).isFalse();
  }

  @Test
  void countUnresolvedUnclassifiedEntries_countsEntriesNotNetBalance() {
    var unclassifiedBefore = getSystemAccount(UNCLASSIFIED_BANK_ENTRY, TUK75).getBalance();

    fundBankLedger.recordUnclassifiedBankEntry(
        TUK75,
        new BigDecimal("100.00"),
        randomUUID(),
        FUND_INVESTMENT_CASH_CLEARING,
        BOOKING_DATE,
        new UnclassifiedEntryDetails(null, null, "credit", "OTHR"));
    fundBankLedger.recordUnclassifiedBankEntry(
        TUK75,
        new BigDecimal("-100.00"),
        randomUUID(),
        FUND_INVESTMENT_CASH_CLEARING,
        BOOKING_DATE,
        new UnclassifiedEntryDetails(null, null, "offsetting debit", "OTHR"));

    assertThat(deltaSince(unclassifiedBefore, getSystemAccount(UNCLASSIFIED_BANK_ENTRY, TUK75)))
        .isEqualByComparingTo(ZERO);
    assertThat(fundBankLedger.countUnresolvedUnclassifiedEntriesBefore(TUK75, AFTER_EVERY_BOOKING))
        .isEqualTo(2);
    assertThat(fundBankLedger.countUnresolvedUnclassifiedEntriesBefore(TKF100, AFTER_EVERY_BOOKING))
        .isZero();
  }

  @Test
  void countUnresolvedUnclassifiedEntriesBefore_leavesOutEntriesBookedAfterTheCutoff() {
    fundBankLedger.recordUnclassifiedBankEntry(
        TUK75,
        new BigDecimal("100.00"),
        randomUUID(),
        FUND_INVESTMENT_CASH_CLEARING,
        BOOKING_DATE,
        new UnclassifiedEntryDetails(null, null, "on the reconciled day", "OTHR"));
    fundBankLedger.recordUnclassifiedBankEntry(
        TUK75,
        new BigDecimal("200.00"),
        randomUUID(),
        FUND_INVESTMENT_CASH_CLEARING,
        BOOKING_DATE.plusDays(1),
        new UnclassifiedEntryDetails(null, null, "the day after", "OTHR"));

    assertThat(
            fundBankLedger.countUnresolvedUnclassifiedEntriesBefore(
                TUK75, startOfDay(BOOKING_DATE.plusDays(1))))
        .isEqualTo(1);
    assertThat(
            fundBankLedger.countUnresolvedUnclassifiedEntriesBefore(
                TUK75, startOfDay(BOOKING_DATE.plusDays(2))))
        .isEqualTo(2);
  }

  @Test
  void findUnresolvedUnclassifiedEntries_returnsOnlyUnresolvedTransactions() {
    var externalReference = randomUUID();
    fundBankLedger.recordUnclassifiedBankEntry(
        TUK75,
        new BigDecimal("100.00"),
        externalReference,
        FUND_INVESTMENT_CASH_CLEARING,
        BOOKING_DATE,
        new UnclassifiedEntryDetails(null, null, "credit", "OTHR"));

    var unresolved = fundBankLedger.findUnresolvedUnclassifiedEntries(TUK75);

    assertThat(unresolved).hasSize(1);
    assertThat(unresolved.get(0).getExternalReference()).isEqualTo(externalReference);
    assertThat(fundBankLedger.findUnresolvedUnclassifiedEntries(TKF100)).isEmpty();

    fundBankLedger.recordRegistrarContribution(
        TUK75, ZERO, externalReference, BOOKING_DATE, "reclassified from suspense");

    assertThat(fundBankLedger.findUnresolvedUnclassifiedEntries(TUK75)).isEmpty();
  }

  @Test
  void countUnresolvedUnclassifiedEntries_treatsSameReferenceResolutionAsResolved() {
    var externalReference = randomUUID();
    fundBankLedger.recordUnclassifiedBankEntry(
        TUK75,
        new BigDecimal("1000.00"),
        externalReference,
        FUND_INVESTMENT_CASH_CLEARING,
        BOOKING_DATE,
        new UnclassifiedEntryDetails(
            "AS Pensionikeskus", "EE001234567890123477", "laekumine", null));

    assertThat(fundBankLedger.countUnresolvedUnclassifiedEntriesBefore(TUK75, AFTER_EVERY_BOOKING))
        .isEqualTo(1);

    fundBankLedger.recordRegistrarContribution(
        TUK75, ZERO, externalReference, BOOKING_DATE, "reclassified from suspense");

    assertThat(fundBankLedger.countUnresolvedUnclassifiedEntriesBefore(TUK75, AFTER_EVERY_BOOKING))
        .isZero();
  }

  @Test
  void reclassifySuspenseEntry_movesCounterLegToRegistrarWithoutTouchingCash() {
    var amount = new BigDecimal("1000000.00");
    var externalReference = randomUUID();
    var cashClearingBefore = getSystemAccount(FUND_INVESTMENT_CASH_CLEARING, TUK75).getBalance();
    var unclassifiedBefore = getSystemAccount(UNCLASSIFIED_BANK_ENTRY, TUK75).getBalance();
    var registrarSettlementBefore = getSystemAccount(REGISTRAR_CASH_SETTLEMENT, TUK75).getBalance();
    fundBankLedger.recordUnclassifiedBankEntry(
        TUK75,
        amount,
        externalReference,
        FUND_INVESTMENT_CASH_CLEARING,
        BOOKING_DATE,
        new UnclassifiedEntryDetails(
            "AS Pensionikeskus", "EE001234567890123477", "laekumine", null));

    var correction =
        fundBankLedger.reclassifySuspenseEntry(
            TUK75,
            amount,
            externalReference,
            LedgerTransaction.TransactionType.REGISTRAR_CONTRIBUTION,
            BOOKING_DATE);

    assertThat(correction.getTransactionType())
        .isEqualTo(LedgerTransaction.TransactionType.REGISTRAR_CONTRIBUTION);
    assertThat(correction.getExternalReference()).isEqualTo(externalReference);
    assertThat(
            deltaSince(cashClearingBefore, getSystemAccount(FUND_INVESTMENT_CASH_CLEARING, TUK75)))
        .isEqualByComparingTo(amount);
    assertThat(deltaSince(unclassifiedBefore, getSystemAccount(UNCLASSIFIED_BANK_ENTRY, TUK75)))
        .isEqualByComparingTo(ZERO);
    assertThat(
            deltaSince(
                registrarSettlementBefore, getSystemAccount(REGISTRAR_CASH_SETTLEMENT, TUK75)))
        .isEqualByComparingTo(amount.negate());
    assertThat(fundBankLedger.countUnresolvedUnclassifiedEntriesBefore(TUK75, AFTER_EVERY_BOOKING))
        .isZero();

    var replay =
        fundBankLedger.reclassifySuspenseEntry(
            TUK75,
            amount,
            externalReference,
            LedgerTransaction.TransactionType.REGISTRAR_CONTRIBUTION,
            BOOKING_DATE);

    assertThat(replay).isEqualTo(correction);
    assertThat(
            deltaSince(
                registrarSettlementBefore, getSystemAccount(REGISTRAR_CASH_SETTLEMENT, TUK75)))
        .isEqualByComparingTo(amount.negate());
  }

  @Test
  void reclassifySuspenseEntry_toManagementFeeMovesCounterLegToExpense() {
    var amount = new BigDecimal("-742.34");
    var externalReference = randomUUID();
    var cashClearingBefore = getSystemAccount(FUND_INVESTMENT_CASH_CLEARING, TUK75).getBalance();
    var unclassifiedBefore = getSystemAccount(UNCLASSIFIED_BANK_ENTRY, TUK75).getBalance();
    var managementFeeBefore = getSystemAccount(MANAGEMENT_FEE, TUK75).getBalance();
    fundBankLedger.recordUnclassifiedBankEntry(
        TUK75,
        amount,
        externalReference,
        FUND_INVESTMENT_CASH_CLEARING,
        BOOKING_DATE,
        new UnclassifiedEntryDetails(
            "Tuleva Fondid AS", "EE001234567890123488", "Valitsemistasu 02/2026", null));

    fundBankLedger.reclassifySuspenseEntry(
        TUK75,
        amount,
        externalReference,
        LedgerTransaction.TransactionType.MANAGEMENT_FEE_PAYMENT,
        BOOKING_DATE);

    assertThat(
            deltaSince(cashClearingBefore, getSystemAccount(FUND_INVESTMENT_CASH_CLEARING, TUK75)))
        .isEqualByComparingTo(amount);
    assertThat(deltaSince(unclassifiedBefore, getSystemAccount(UNCLASSIFIED_BANK_ENTRY, TUK75)))
        .isEqualByComparingTo(ZERO);
    assertThat(deltaSince(managementFeeBefore, getSystemAccount(MANAGEMENT_FEE, TUK75)))
        .isEqualByComparingTo(amount.negate());
  }

  private LedgerAccount getSystemAccount(SystemAccount systemAccount, TulevaFund fund) {
    return ledgerService.getSystemAccount(systemAccount, fund);
  }

  private LedgerAccount getInstrumentAccount(
      SystemAccount systemAccount, TulevaFund fund, String isin) {
    return ledgerAccountService
        .findSystemAccountByName(
            systemAccount.getAccountName(fund, isin),
            systemAccount.getAccountType(),
            systemAccount.getAssetType())
        .orElseThrow();
  }

  private BigDecimal deltaSince(BigDecimal before, LedgerAccount account) {
    return account.getBalance().subtract(before);
  }

  private static void verifyDoubleEntry(LedgerTransaction transaction) {
    List<LedgerEntry> entries = transaction.getEntries();
    assertThat(entries.size()).isGreaterThan(1);

    BigDecimal totalDebits =
        entries.stream()
            .map(LedgerEntry::getAmount)
            .filter(amount -> amount.compareTo(ZERO) > 0)
            .reduce(ZERO, BigDecimal::add);

    BigDecimal totalCredits =
        entries.stream()
            .filter(entry -> entry.getAmount().compareTo(ZERO) < 0)
            .map(entry -> entry.getAmount().abs())
            .reduce(ZERO, BigDecimal::add);

    assertThat(totalDebits.compareTo(totalCredits)).isEqualTo(0);
  }

  private static Instant startOfDay(LocalDate day) {
    return day.atStartOfDay(ZoneId.of("Europe/Tallinn")).toInstant();
  }
}
