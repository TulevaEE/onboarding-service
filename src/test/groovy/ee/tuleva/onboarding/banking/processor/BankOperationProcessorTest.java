package ee.tuleva.onboarding.banking.processor;

import static ee.tuleva.onboarding.banking.BankAccountType.DEPOSIT_EUR;
import static ee.tuleva.onboarding.banking.BankAccountType.FUND_INVESTMENT_EUR;
import static ee.tuleva.onboarding.banking.check.payment.PaymentCheckSeverity.WARNING;
import static ee.tuleva.onboarding.banking.check.payment.PaymentCheckType.UNCLASSIFIED_BANK_OPERATION;
import static ee.tuleva.onboarding.banking.statement.BankStatementEntry.ReversalIndicator.ORIGINAL;
import static ee.tuleva.onboarding.banking.statement.BankStatementEntry.ReversalIndicator.REVERSAL;
import static ee.tuleva.onboarding.ledger.SystemAccount.FUND_INVESTMENT_CASH_CLEARING;
import static ee.tuleva.onboarding.ledger.SystemAccount.INCOMING_PAYMENTS_CLEARING;
import static ee.tuleva.onboarding.tulevafund.TulevaFund.TKF100;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.*;

import ee.tuleva.onboarding.banking.BankAccount;
import ee.tuleva.onboarding.banking.BankEntryReference;
import ee.tuleva.onboarding.banking.check.payment.PaymentCheckService;
import ee.tuleva.onboarding.banking.statement.BankStatementEntry;
import ee.tuleva.onboarding.banking.statement.BankStatementEntry.ReversalIndicator;
import ee.tuleva.onboarding.banking.statement.TransactionType;
import ee.tuleva.onboarding.ledger.BankReversals;
import ee.tuleva.onboarding.ledger.FundBankLedger;
import ee.tuleva.onboarding.ledger.FundBankLedger.BankCharge;
import ee.tuleva.onboarding.ledger.TradeSettlementDetails;
import ee.tuleva.onboarding.ledger.UnclassifiedEntryDetails;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class BankOperationProcessorTest {

  private static final BankAccount DEPOSIT_ACCOUNT =
      new BankAccount("EE123456789012345678", DEPOSIT_EUR, TKF100, "gw-test");
  private static final BankAccount FUND_INVESTMENT_ACCOUNT =
      new BankAccount("EE123456789012345678", FUND_INVESTMENT_EUR, TKF100, "gw-test");

  @Mock FundBankLedger fundBankLedger;
  @Mock BankReversals bankReversals;
  @Mock TradeSettlementParser tradeSettlementParser;

  @Mock PaymentCheckService paymentCheckService;

  @InjectMocks BankOperationProcessor processor;

  @Test
  void processBankOperation_skipsEntriesWithCounterparty() {
    var entry = createEntryWithCounterparty();

    processor.processBankOperation(entry, DEPOSIT_ACCOUNT);

    verifyNoInteractions(fundBankLedger);
  }

  @Test
  void processBankOperation_recordsInterestReceivedWithBookingDate() {
    var amount = new BigDecimal("5.00");
    var entry = createBankOperationEntry("INTR", amount);

    processor.processBankOperation(entry, DEPOSIT_ACCOUNT);

    verify(fundBankLedger)
        .recordInterestReceived(
            eq(TKF100),
            eq(amount),
            any(UUID.class),
            eq(INCOMING_PAYMENTS_CLEARING),
            eq(LocalDate.of(2025, 10, 1)),
            any());
  }

  @Test
  void processBankOperation_recordsInterestTheBankDebitsAsOverdraftInterest() {
    var amount = new BigDecimal("-1.25");
    var entry = createBankOperationEntry("INTR", amount, "arvelduskrediidi intress");

    processor.processBankOperation(entry, FUND_INVESTMENT_ACCOUNT);

    verify(fundBankLedger)
        .recordCharge(
            eq(BankCharge.OVERDRAFT_INTEREST),
            eq(TKF100),
            eq(amount),
            any(UUID.class),
            eq(FUND_INVESTMENT_CASH_CLEARING),
            eq(LocalDate.of(2025, 10, 1)),
            eq("arvelduskrediidi intress"));
    verify(fundBankLedger, never())
        .recordInterestReceived(any(), any(), any(), any(), any(), any());
  }

  @Test
  void processBankOperation_booksAReversedServiceFeeAgainstItsOriginal() {
    var amount = new BigDecimal("0.06");
    var entry =
        createBankOperationEntry("ADJT", amount, "Teenustasu RD313060795 tagastus", REVERSAL);

    processor.processBankOperation(entry, FUND_INVESTMENT_ACCOUNT);

    verify(bankReversals)
        .recordReversal(
            TKF100,
            amount,
            BankEntryReference.of(FUND_INVESTMENT_ACCOUNT.iban(), "bank-op-ref"),
            FUND_INVESTMENT_CASH_CLEARING,
            LocalDate.of(2025, 10, 1),
            "Teenustasu RD313060795 tagastus");
    verify(fundBankLedger, never()).recordBankAdjustment(any(), any(), any(), any(), any());
  }

  @Test
  void processBankOperation_parksAReversalOfAnUnknownOperationInSuspense() {
    var entry = createBankOperationEntry("UNKN", new BigDecimal("10.00"), "tagastus", REVERSAL);

    processor.processBankOperation(entry, FUND_INVESTMENT_ACCOUNT);

    verify(fundBankLedger)
        .recordUnclassifiedBankEntry(
            eq(TKF100),
            eq(new BigDecimal("10.00")),
            any(UUID.class),
            eq(FUND_INVESTMENT_CASH_CLEARING),
            eq(LocalDate.of(2025, 10, 1)),
            eq(new UnclassifiedEntryDetails(null, null, "tagastus", "UNKN")));
    verify(bankReversals, never()).recordReversal(any(), any(), any(), any(), any(), any());
  }

  @Test
  void processBankOperation_parksAReversalWithoutATransactionCodeInSuspense() {
    var entry = createBankOperationEntry(null, new BigDecimal("10.00"), "tagastus", REVERSAL);

    processor.processBankOperation(entry, FUND_INVESTMENT_ACCOUNT);

    verify(fundBankLedger)
        .recordUnclassifiedBankEntry(
            eq(TKF100),
            eq(new BigDecimal("10.00")),
            any(UUID.class),
            eq(FUND_INVESTMENT_CASH_CLEARING),
            eq(LocalDate.of(2025, 10, 1)),
            eq(new UnclassifiedEntryDetails(null, null, "tagastus", null)));
    verifyNoInteractions(bankReversals);
  }

  @Test
  void processBankOperation_recordsBankFeeWithBookingDate() {
    var amount = new BigDecimal("-1.00");
    var entry = createBankOperationEntry("FEES", amount);

    processor.processBankOperation(entry, DEPOSIT_ACCOUNT);

    verify(fundBankLedger)
        .recordCharge(
            eq(BankCharge.BANK_FEE),
            eq(TKF100),
            eq(amount),
            any(UUID.class),
            eq(INCOMING_PAYMENTS_CLEARING),
            eq(LocalDate.of(2025, 10, 1)),
            any());
  }

  @Test
  void processBankOperation_recordsBankAdjustmentWithBookingDate() {
    var amount = new BigDecimal("0.50");
    var entry = createBankOperationEntry("ADJT", amount);

    processor.processBankOperation(entry, DEPOSIT_ACCOUNT);

    verify(fundBankLedger)
        .recordBankAdjustment(
            eq(TKF100),
            eq(amount),
            any(UUID.class),
            eq(INCOMING_PAYMENTS_CLEARING),
            eq(LocalDate.of(2025, 10, 1)));
  }

  @Test
  void processBankOperation_skipsAlreadyRecordedEntry() {
    var entry = createBankOperationEntry("INTR", new BigDecimal("5.00"));
    given(fundBankLedger.existsForExternalReference(any(UUID.class))).willReturn(true);

    processor.processBankOperation(entry, DEPOSIT_ACCOUNT);

    verify(fundBankLedger, never())
        .recordInterestReceived(any(), any(), any(), any(), any(), any());
  }

  @Test
  void processBankOperation_parksUnknownSubFamilyCodeInSuspense() {
    var entry = createBankOperationEntry("UNKN", new BigDecimal("10.00"));

    processor.processBankOperation(entry, DEPOSIT_ACCOUNT);

    verify(fundBankLedger)
        .recordUnclassifiedBankEntry(
            eq(TKF100),
            eq(new BigDecimal("10.00")),
            any(UUID.class),
            eq(INCOMING_PAYMENTS_CLEARING),
            eq(LocalDate.of(2025, 10, 1)),
            eq(new UnclassifiedEntryDetails(null, null, "Bank operation", "UNKN")));
    verify(fundBankLedger, never()).recordBankAdjustment(any(), any(), any(), any(), any());
    verify(paymentCheckService)
        .record(
            eq(UNCLASSIFIED_BANK_OPERATION),
            eq(WARNING),
            any(String.class),
            eq(
                "cash parked in suspense, fund=TKF100, subFamilyCode=UNKN, reason=unknown subFamilyCode"));
  }

  @Test
  void processBankOperation_skipsAlreadyParkedUnknownSubFamilyCode() {
    var entry = createBankOperationEntry("UNKN", new BigDecimal("10.00"));
    given(fundBankLedger.existsForExternalReference(any(UUID.class))).willReturn(true);

    processor.processBankOperation(entry, DEPOSIT_ACCOUNT);

    verify(fundBankLedger, never())
        .recordUnclassifiedBankEntry(any(), any(), any(), any(), any(), any());
  }

  @Test
  void processBankOperation_recordsBankAdjustmentForOtherCode() {
    var amount = new BigDecimal("262.53");
    var entry =
        createBankOperationEntry(
            "OTHR", amount, "Penalty CRED/VP68168/MGTCBEBEECL/2026-02/262.53 EUR");

    processor.processBankOperation(entry, FUND_INVESTMENT_ACCOUNT);

    verify(fundBankLedger)
        .recordBankAdjustment(
            eq(TKF100),
            eq(amount),
            any(UUID.class),
            eq(FUND_INVESTMENT_CASH_CLEARING),
            eq(LocalDate.of(2025, 10, 1)));
  }

  @Test
  void processBankOperation_recordsManagementFeeRebateForBookKickback() {
    var amount = new BigDecimal("4370.58");
    var entry = createBankOperationEntry("BOOK", amount, "Management fee kickback VP68168 02/2026");

    processor.processBankOperation(entry, FUND_INVESTMENT_ACCOUNT);

    verify(fundBankLedger)
        .recordManagementFeeRebate(
            eq(TKF100),
            eq(amount),
            any(UUID.class),
            eq(FUND_INVESTMENT_CASH_CLEARING),
            eq(LocalDate.of(2025, 10, 1)),
            eq("Management fee kickback VP68168 02/2026"));
  }

  @Test
  void processBankOperation_parksBookTransferWithoutKickbackInSuspense() {
    var entry = createBankOperationEntry("BOOK", new BigDecimal("100.00"), "Internal transfer");

    processor.processBankOperation(entry, FUND_INVESTMENT_ACCOUNT);

    verify(fundBankLedger)
        .recordUnclassifiedBankEntry(
            eq(TKF100),
            eq(new BigDecimal("100.00")),
            any(UUID.class),
            eq(FUND_INVESTMENT_CASH_CLEARING),
            eq(LocalDate.of(2025, 10, 1)),
            eq(new UnclassifiedEntryDetails(null, null, "Internal transfer", "BOOK")));
  }

  @Test
  void processBankOperation_skipsAlreadyRecordedManagementFeeRebate() {
    var entry =
        createBankOperationEntry(
            "BOOK", new BigDecimal("4370.58"), "Management fee kickback VP68168 02/2026");
    given(fundBankLedger.existsForExternalReference(any(UUID.class))).willReturn(true);

    processor.processBankOperation(entry, FUND_INVESTMENT_ACCOUNT);

    verify(fundBankLedger, never())
        .recordManagementFeeRebate(any(), any(), any(), any(), any(), any());
  }

  @Test
  void processBankOperation_recordsBankFeeForCommissionCode() {
    var amount = new BigDecimal("-0.48");
    var entry = createBankOperationEntry("COMM", amount);

    processor.processBankOperation(entry, DEPOSIT_ACCOUNT);

    verify(fundBankLedger)
        .recordCharge(
            eq(BankCharge.BANK_FEE),
            eq(TKF100),
            eq(amount),
            any(UUID.class),
            eq(INCOMING_PAYMENTS_CLEARING),
            eq(LocalDate.of(2025, 10, 1)),
            any());
  }

  @Test
  void processBankOperation_parksNullSubFamilyCodeInSuspense() {
    var entry = createBankOperationEntry(null, new BigDecimal("10.00"));

    processor.processBankOperation(entry, DEPOSIT_ACCOUNT);

    verify(fundBankLedger)
        .recordUnclassifiedBankEntry(
            eq(TKF100),
            eq(new BigDecimal("10.00")),
            any(UUID.class),
            eq(INCOMING_PAYMENTS_CLEARING),
            eq(LocalDate.of(2025, 10, 1)),
            eq(new UnclassifiedEntryDetails(null, null, "Bank operation", null)));
  }

  @Test
  void processBankOperation_recordsTradeSettlementWithBookingDate() {
    var amount = new BigDecimal("-209080.26");
    var remittanceInfo = "DLA0553690/EJAP GY/11704/17.864/Buy/ Euroclear, ABNCNL2AXXX, 14448";
    var entry = createBankOperationEntry("TRAD", amount, remittanceInfo);
    var tradeInfo =
        new TradeSettlementParser.TradeSettlementInfo(
            new TradeSettlementDetails(
                "DLA0553690",
                "LU1291102447",
                "EJAP",
                "BNP Paribas Easy MSCI Japan Min TE UCITS ETF",
                new BigDecimal("17.864")),
            new BigDecimal("11704"));

    given(tradeSettlementParser.parse(remittanceInfo)).willReturn(Optional.of(tradeInfo));

    processor.processBankOperation(entry, FUND_INVESTMENT_ACCOUNT);

    verify(fundBankLedger)
        .recordTradeSettlement(
            eq(TKF100),
            eq(amount),
            eq(new BigDecimal("11704.00000")),
            any(UUID.class),
            eq(FUND_INVESTMENT_CASH_CLEARING),
            eq(
                new TradeSettlementDetails(
                    "DLA0553690",
                    "LU1291102447",
                    "EJAP",
                    "BNP Paribas Easy MSCI Japan Min TE UCITS ETF",
                    new BigDecimal("17.864"))),
            eq(LocalDate.of(2025, 10, 1)));
  }

  @Test
  void processBankOperation_parksUnknownTickerTradeInSuspense() {
    var amount = new BigDecimal("-100000.00");
    var remittanceInfo = "DLA0553690/ZZZZ GY/11704/17.864/Buy/ Euroclear, ABNCNL2AXXX, 14448";
    var entry = createBankOperationEntry("TRAD", amount, remittanceInfo);

    given(tradeSettlementParser.parse(remittanceInfo)).willReturn(Optional.empty());

    processor.processBankOperation(entry, FUND_INVESTMENT_ACCOUNT);

    verify(fundBankLedger, never())
        .recordTradeSettlement(any(), any(), any(), any(), any(), any(), any());
    verify(fundBankLedger)
        .recordUnclassifiedBankEntry(
            eq(TKF100),
            eq(new BigDecimal("-100000.00")),
            any(UUID.class),
            eq(FUND_INVESTMENT_CASH_CLEARING),
            eq(LocalDate.of(2025, 10, 1)),
            eq(new UnclassifiedEntryDetails(null, null, remittanceInfo, "TRAD")));
    verify(paymentCheckService)
        .record(
            eq(UNCLASSIFIED_BANK_OPERATION),
            eq(WARNING),
            any(String.class),
            eq(
                "cash parked in suspense, fund=TKF100, subFamilyCode=TRAD, reason=unknown ticker or unreadable remittance"));
  }

  @Test
  void
      processBankOperation_leavesAParkedTradeToTheReclassifier_whenItsStatementArrivesAgainOnceTheInstrumentIsKnown() {
    var amount = new BigDecimal("-209080.26");
    var remittanceInfo = "DLA0553690/EJAP GY/11704/17.864/Buy/ Euroclear, ABNCNL2AXXX, 14448";
    var entry = createBankOperationEntry("TRAD", amount, remittanceInfo);
    given(fundBankLedger.existsForExternalReference(any(UUID.class))).willReturn(true);

    processor.processBankOperation(entry, FUND_INVESTMENT_ACCOUNT);

    verify(fundBankLedger, never())
        .recordTradeSettlement(any(), any(), any(), any(), any(), any(), any());
  }

  @Test
  void processBankOperation_recordsTradeSettlementForSubsCode() {
    var amount = new BigDecimal("-1071209.00");
    var remittanceInfo =
        "DLA0544429/BDWTEIA/31426.66/34.085995776/Buy/ BlackRock Asset Management Ireland Ltd";
    var entry = createBankOperationEntry("SUBS", amount, remittanceInfo);
    var tradeInfo =
        new TradeSettlementParser.TradeSettlementInfo(
            new TradeSettlementDetails(
                "DLA0544429",
                "IE00BFG1TM61",
                "BDWTEIA",
                "iShares Developed World Screened Index Fund",
                new BigDecimal("34.085995776")),
            new BigDecimal("31426.66"));

    given(tradeSettlementParser.parse(remittanceInfo)).willReturn(Optional.of(tradeInfo));

    processor.processBankOperation(entry, FUND_INVESTMENT_ACCOUNT);

    verify(fundBankLedger)
        .recordTradeSettlement(
            eq(TKF100),
            eq(amount),
            eq(new BigDecimal("31426.66000")),
            any(UUID.class),
            eq(FUND_INVESTMENT_CASH_CLEARING),
            eq(
                new TradeSettlementDetails(
                    "DLA0544429",
                    "IE00BFG1TM61",
                    "BDWTEIA",
                    "iShares Developed World Screened Index Fund",
                    new BigDecimal("34.085995776"))),
            eq(LocalDate.of(2025, 10, 1)));
  }

  @Test
  void processBankOperation_recordsZeroAmountSettlementWithoutNegatingUnits() {
    var amount = BigDecimal.ZERO;
    var remittanceInfo = "DLA0553690/EJAP GY/11704/17.864/Buy/ Euroclear, ABNCNL2AXXX, 14448";
    var entry = createBankOperationEntry("TRAD", amount, remittanceInfo);
    var tradeInfo =
        new TradeSettlementParser.TradeSettlementInfo(
            new TradeSettlementDetails(
                "DLA0553690",
                "LU1291102447",
                "EJAP",
                "BNP Paribas Easy MSCI Japan Min TE UCITS ETF",
                new BigDecimal("17.864")),
            new BigDecimal("11704"));

    given(tradeSettlementParser.parse(remittanceInfo)).willReturn(Optional.of(tradeInfo));

    processor.processBankOperation(entry, FUND_INVESTMENT_ACCOUNT);

    verify(fundBankLedger)
        .recordTradeSettlement(
            eq(TKF100),
            eq(amount.setScale(2, java.math.RoundingMode.HALF_UP)),
            eq(new BigDecimal("11704.00000")),
            any(UUID.class),
            eq(FUND_INVESTMENT_CASH_CLEARING),
            eq(
                new TradeSettlementDetails(
                    "DLA0553690",
                    "LU1291102447",
                    "EJAP",
                    "BNP Paribas Easy MSCI Japan Min TE UCITS ETF",
                    new BigDecimal("17.864"))),
            eq(LocalDate.of(2025, 10, 1)));
  }

  @Test
  void processBankOperation_recordsSellSettlementWithNegativeUnits() {
    var amount = new BigDecimal("50000.00");
    var remittanceInfo =
        "DLA0553691/BDWTEIA/1450.25/34.477/Sell/ BlackRock Asset Management Ireland Ltd";
    var entry = createBankOperationEntry("SUBS", amount, remittanceInfo);
    var tradeInfo =
        new TradeSettlementParser.TradeSettlementInfo(
            new TradeSettlementDetails(
                "DLA0553691",
                "IE00BFG1TM61",
                "BDWTEIA",
                "iShares Developed World Screened Index Fund",
                new BigDecimal("34.477")),
            new BigDecimal("1450.25"));

    given(tradeSettlementParser.parse(remittanceInfo)).willReturn(Optional.of(tradeInfo));

    processor.processBankOperation(entry, FUND_INVESTMENT_ACCOUNT);

    verify(fundBankLedger)
        .recordTradeSettlement(
            eq(TKF100),
            eq(amount),
            eq(new BigDecimal("-1450.25000")),
            any(UUID.class),
            eq(FUND_INVESTMENT_CASH_CLEARING),
            eq(
                new TradeSettlementDetails(
                    "DLA0553691",
                    "IE00BFG1TM61",
                    "BDWTEIA",
                    "iShares Developed World Screened Index Fund",
                    new BigDecimal("34.477"))),
            eq(LocalDate.of(2025, 10, 1)));
  }

  @Test
  void processBankOperation_recordsFundRedemptionAsATradeSettlementWithUnitsLeavingCustody() {
    var amount = new BigDecimal("1969232.78");
    var remittanceInfo =
        "DLA0695877/BDWTEIA/59145/33.295/Sale/ BlackRock Asset Management Ireland Ltd";
    var entry = createBankOperationEntry("REDM", amount, remittanceInfo);
    given(tradeSettlementParser.parse(remittanceInfo))
        .willReturn(
            Optional.of(
                new TradeSettlementParser.TradeSettlementInfo(
                    new TradeSettlementDetails(
                        "DLA0695877",
                        "IE00BFG1TM61",
                        "BDWTEIA",
                        "iShares Developed World Screened Index Fund",
                        new BigDecimal("33.295")),
                    new BigDecimal("59145"))));

    processor.processBankOperation(entry, FUND_INVESTMENT_ACCOUNT);

    verify(fundBankLedger)
        .recordTradeSettlement(
            eq(TKF100),
            eq(amount),
            eq(new BigDecimal("-59145.00000")),
            any(UUID.class),
            eq(FUND_INVESTMENT_CASH_CLEARING),
            eq(
                new TradeSettlementDetails(
                    "DLA0695877",
                    "IE00BFG1TM61",
                    "BDWTEIA",
                    "iShares Developed World Screened Index Fund",
                    new BigDecimal("33.295"))),
            eq(LocalDate.of(2025, 10, 1)));
    verifyNoInteractions(paymentCheckService);
  }

  @Test
  void processBankOperation_failsOnMissingExternalId() {
    var entry =
        new BankStatementEntry(
            null,
            new BigDecimal("10.00"),
            "EUR",
            TransactionType.CREDIT,
            "tundmatu",
            null,
            null,
            "OTHR",
            Instant.parse("2025-10-01T20:59:59.999999Z"),
            true,
            ORIGINAL);

    assertThatThrownBy(() -> processor.processBankOperation(entry, DEPOSIT_ACCOUNT))
        .isInstanceOf(IllegalStateException.class)
        .hasMessageContaining("external id");
    verifyNoInteractions(fundBankLedger);
  }

  @Test
  void processBankOperation_failsOnMissingBookingTime() {
    var entry =
        new BankStatementEntry(
            null,
            new BigDecimal("5.00"),
            "EUR",
            TransactionType.CREDIT,
            "intress",
            "bank-op-ref",
            null,
            "INTR",
            null,
            true,
            ORIGINAL);

    assertThatThrownBy(() -> processor.processBankOperation(entry, DEPOSIT_ACCOUNT))
        .isInstanceOf(IllegalStateException.class)
        .hasMessageContaining("booking time");
  }

  private BankStatementEntry createEntryWithCounterparty() {
    var counterparty = new BankStatementEntry.CounterPartyDetails("Test", "EE123", null);
    return new BankStatementEntry(
        counterparty,
        new BigDecimal("100.00"),
        "EUR",
        TransactionType.CREDIT,
        "Test payment",
        "test-ref",
        null,
        null,
        null,
        true,
        ORIGINAL);
  }

  private BankStatementEntry createBankOperationEntry(String subFamilyCode, BigDecimal amount) {
    return createBankOperationEntry(subFamilyCode, amount, "Bank operation");
  }

  private BankStatementEntry createBankOperationEntry(
      String subFamilyCode, BigDecimal amount, String remittanceInformation) {
    return createBankOperationEntry(subFamilyCode, amount, remittanceInformation, ORIGINAL);
  }

  private BankStatementEntry createBankOperationEntry(
      String subFamilyCode,
      BigDecimal amount,
      String remittanceInformation,
      ReversalIndicator reversalIndicator) {
    return new BankStatementEntry(
        null,
        amount,
        "EUR",
        amount.compareTo(BigDecimal.ZERO) >= 0 ? TransactionType.CREDIT : TransactionType.DEBIT,
        remittanceInformation,
        "bank-op-ref",
        null,
        subFamilyCode,
        Instant.parse("2025-10-01T20:59:59.999999Z"),
        true,
        reversalIndicator);
  }
}
