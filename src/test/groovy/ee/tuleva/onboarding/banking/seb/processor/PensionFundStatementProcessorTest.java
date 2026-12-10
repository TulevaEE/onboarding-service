package ee.tuleva.onboarding.banking.seb.processor;

import static ee.tuleva.onboarding.banking.BankAccountType.FUND_INVESTMENT_EUR;
import static ee.tuleva.onboarding.banking.check.payment.PaymentCheckSeverity.WARNING;
import static ee.tuleva.onboarding.banking.check.payment.PaymentCheckType.UNCLASSIFIED_BANK_OPERATION;
import static ee.tuleva.onboarding.banking.check.payment.PaymentCheckType.UNRECOGNISED_MANAGEMENT_COMPANY_CREDIT;
import static ee.tuleva.onboarding.banking.check.payment.PaymentCheckType.UNRECOGNISED_MANAGEMENT_COMPANY_DEBIT;
import static ee.tuleva.onboarding.banking.statement.BankStatementEntry.ReversalIndicator.ORIGINAL;
import static ee.tuleva.onboarding.ledger.SystemAccount.FUND_INVESTMENT_CASH_CLEARING;
import static ee.tuleva.onboarding.tulevafund.TulevaFund.TUK75;
import static java.nio.charset.StandardCharsets.UTF_8;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.*;

import ee.tuleva.onboarding.banking.BankAccount;
import ee.tuleva.onboarding.banking.check.payment.PaymentCheckService;
import ee.tuleva.onboarding.banking.processor.TradeSettlementParser.TradeSettlementInfo;
import ee.tuleva.onboarding.banking.statement.BankStatement;
import ee.tuleva.onboarding.banking.statement.BankStatement.BankStatementType;
import ee.tuleva.onboarding.banking.statement.BankStatementAccount;
import ee.tuleva.onboarding.banking.statement.BankStatementBalance;
import ee.tuleva.onboarding.banking.statement.BankStatementEntry;
import ee.tuleva.onboarding.banking.statement.StatementPeriod;
import ee.tuleva.onboarding.banking.statement.TransactionType;
import ee.tuleva.onboarding.ledger.BankReversals;
import ee.tuleva.onboarding.ledger.FundBankLedger;
import ee.tuleva.onboarding.ledger.FundBankLedger.BankCharge;
import ee.tuleva.onboarding.ledger.TradeSettlementDetails;
import ee.tuleva.onboarding.ledger.UnclassifiedEntryDetails;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class PensionFundStatementProcessorTest {

  private static final StatementPeriod STATEMENT_PERIOD =
      new StatementPeriod(LocalDate.of(2026, 1, 12), LocalDate.of(2026, 1, 12));

  private static final String TUK75_IBAN = "EE001234567890123475";
  private static final BankAccount TUK75_ACCOUNT =
      new BankAccount(TUK75_IBAN, FUND_INVESTMENT_EUR, TUK75, "gw-test");

  @Mock private PensionFundEntryClassifier classifier;
  @Mock private FundBankLedger fundBankLedger;
  @Mock private BankReversals bankReversals;
  @Mock private PaymentCheckService paymentCheckService;

  @InjectMocks private PensionFundStatementProcessor processor;

  @Test
  void interestEntry_isRecordedForTheStatementFund() {
    var entry = entry(new BigDecimal("2.00"), "intress");
    when(classifier.classify(entry)).thenReturn(new PensionFundEntryClassifier.InterestReceived());

    processor.process(statementWith(entry), TUK75_ACCOUNT);

    verify(fundBankLedger)
        .recordInterestReceived(
            eq(TUK75),
            eq(new BigDecimal("2.00")),
            any(UUID.class),
            eq(FUND_INVESTMENT_CASH_CLEARING),
            eq(LocalDate.of(2025, 10, 1)),
            any());
  }

  @Test
  void overdraftInterest_isChargedToTheStatementFund() {
    var entry = entry(new BigDecimal("-1.25"), "arvelduskrediidi intress");
    when(classifier.classify(entry)).thenReturn(new PensionFundEntryClassifier.OverdraftInterest());

    processor.process(statementWith(entry), TUK75_ACCOUNT);

    verify(fundBankLedger)
        .recordCharge(
            eq(BankCharge.OVERDRAFT_INTEREST),
            eq(TUK75),
            eq(new BigDecimal("-1.25")),
            any(UUID.class),
            eq(FUND_INVESTMENT_CASH_CLEARING),
            eq(LocalDate.of(2025, 10, 1)),
            eq("arvelduskrediidi intress"));
  }

  @Test
  void aReversal_isBookedAgainstItsOriginal() {
    var entry = entry(new BigDecimal("0.06"), "Teenustasu RD313060795 tagastus");
    when(classifier.classify(entry)).thenReturn(new PensionFundEntryClassifier.Reversal());

    processor.process(statementWith(entry), TUK75_ACCOUNT);

    verify(bankReversals)
        .recordReversal(
            eq(TUK75),
            eq(new BigDecimal("0.06")),
            any(UUID.class),
            eq(FUND_INVESTMENT_CASH_CLEARING),
            eq(LocalDate.of(2025, 10, 1)),
            eq("Teenustasu RD313060795 tagastus"));
  }

  @Test
  void anInvoiceOfTheFormerDepositary_isBookedAsItsFeeNotAsABankFee() {
    var entry = entry(new BigDecimal("-140.00"), "Arve nr 03-03-2026-3");
    when(classifier.classify(entry))
        .thenReturn(new PensionFundEntryClassifier.FormerDepositaryFee());

    processor.process(statementWith(entry), TUK75_ACCOUNT);

    verify(fundBankLedger)
        .recordCharge(
            eq(BankCharge.FORMER_DEPOSITARY_FEE),
            eq(TUK75),
            eq(new BigDecimal("-140.00")),
            any(UUID.class),
            eq(FUND_INVESTMENT_CASH_CLEARING),
            eq(LocalDate.of(2025, 10, 1)),
            eq("Arve nr 03-03-2026-3"));
  }

  @Test
  void registrarContribution_isRecordedWithRemittanceInformation() {
    var entry = entry(new BigDecimal("1000000.00"), "osakute laekumine");
    when(classifier.classify(entry))
        .thenReturn(new PensionFundEntryClassifier.RegistrarContribution());

    processor.process(statementWith(entry), TUK75_ACCOUNT);

    verify(fundBankLedger)
        .recordRegistrarContribution(
            eq(TUK75),
            eq(new BigDecimal("1000000.00")),
            any(UUID.class),
            eq(LocalDate.of(2025, 10, 1)),
            eq("osakute laekumine"));
  }

  @Test
  void registrarPayout_isRecordedWithCamtSignedAmount() {
    var entry = entry(new BigDecimal("-250000.00"), "tagasivõtmine");
    when(classifier.classify(entry)).thenReturn(new PensionFundEntryClassifier.RegistrarPayout());

    processor.process(statementWith(entry), TUK75_ACCOUNT);

    verify(fundBankLedger)
        .recordRegistrarPayout(
            eq(TUK75),
            eq(new BigDecimal("-250000.00")),
            any(UUID.class),
            eq(LocalDate.of(2025, 10, 1)),
            eq("tagasivõtmine"));
  }

  @Test
  void managementFeePayment_isRecordedWithPositiveAmount() {
    var entry = entry(new BigDecimal("-742.34"), "Valitsemistasu 02/2026");
    when(classifier.classify(entry))
        .thenReturn(new PensionFundEntryClassifier.ManagementFeePayment());

    processor.process(statementWith(entry), TUK75_ACCOUNT);

    verify(fundBankLedger)
        .recordManagementFeePayment(
            eq(TUK75),
            eq(new BigDecimal("742.34")),
            any(UUID.class),
            eq("Valitsemistasu 02/2026"),
            eq(LocalDate.of(2025, 10, 1)));
  }

  @Test
  void sellSettlement_recordsNegativeUnits() {
    var entry = entry(new BigDecimal("50000.00"), "DLA1/BDWTEIA/1450.25/34.477/Sell/");
    when(classifier.classify(entry))
        .thenReturn(
            new PensionFundEntryClassifier.TradeSettlement(
                new TradeSettlementInfo(
                    new TradeSettlementDetails(
                        "DLA1",
                        "IE00BFG1TM61",
                        "BDWTEIA",
                        "iShares Developed World Screened Index Fund",
                        new BigDecimal("34.477")),
                    new BigDecimal("1450.25"))));

    processor.process(statementWith(entry), TUK75_ACCOUNT);

    verify(fundBankLedger)
        .recordTradeSettlement(
            eq(TUK75),
            eq(new BigDecimal("50000.00")),
            eq(new BigDecimal("-1450.25000")),
            any(UUID.class),
            eq(FUND_INVESTMENT_CASH_CLEARING),
            eq(
                new TradeSettlementDetails(
                    "DLA1",
                    "IE00BFG1TM61",
                    "BDWTEIA",
                    "iShares Developed World Screened Index Fund",
                    new BigDecimal("34.477"))),
            eq(LocalDate.of(2025, 10, 1)));
  }

  @Test
  void unclassifiedEntry_landsInSuspenseAndRaisesTheUnclassifiedBankOperationFindingForTheFund() {
    var entry =
        entryWithCounterparty(
            new BigDecimal("99.99"), "selgituseta", "Mystery OU", "EE001234567890123499", "OTHR");
    when(classifier.classify(entry))
        .thenReturn(new PensionFundEntryClassifier.Unclassified("unknown counterparty"));

    processor.process(statementWith(entry), TUK75_ACCOUNT);

    verify(fundBankLedger)
        .recordUnclassifiedBankEntry(
            eq(TUK75),
            eq(new BigDecimal("99.99")),
            any(UUID.class),
            eq(FUND_INVESTMENT_CASH_CLEARING),
            eq(LocalDate.of(2025, 10, 1)),
            eq(
                new UnclassifiedEntryDetails(
                    "Mystery OU", "EE001234567890123499", "selgituseta", "OTHR")));
    var externalReference = UUID.nameUUIDFromBytes((TUK75_IBAN + ":entry-ref-1").getBytes(UTF_8));
    verify(paymentCheckService)
        .record(
            UNCLASSIFIED_BANK_OPERATION,
            WARNING,
            externalReference.toString(),
            "cash parked in suspense, fund=TUK75, subFamilyCode=OTHR, reason=unknown counterparty");
  }

  @Test
  void alreadyParkedUnclassifiedEntry_raisesNoFindingAgainOnReplay() {
    var entry =
        entryWithCounterparty(
            new BigDecimal("99.99"), "selgituseta", "Mystery OU", "EE001234567890123499", "OTHR");
    given(fundBankLedger.existsForExternalReference(any(UUID.class))).willReturn(true);

    processor.process(statementWith(entry), TUK75_ACCOUNT);

    verify(fundBankLedger, never())
        .recordUnclassifiedBankEntry(any(), any(), any(), any(), any(), any());
    verifyNoInteractions(paymentCheckService);
  }

  @Test
  void
      managementCompanyCreditNotStatedAsARebate_landsInSuspenseAndIsRecordedAsAFindingToBookByHand() {
    var entry =
        entryWithCounterparty(
            new BigDecimal("100.00"),
            "muu ülekanne",
            "Tuleva Fondid AS",
            "EE001234567890123488",
            "RCDT");
    when(classifier.classify(entry))
        .thenReturn(new PensionFundEntryClassifier.UnrecognisedManagementCompanyCredit());

    processor.process(statementWith(entry), TUK75_ACCOUNT);

    verify(fundBankLedger)
        .recordUnclassifiedBankEntry(
            eq(TUK75),
            eq(new BigDecimal("100.00")),
            any(UUID.class),
            eq(FUND_INVESTMENT_CASH_CLEARING),
            eq(LocalDate.of(2025, 10, 1)),
            eq(
                new UnclassifiedEntryDetails(
                    "Tuleva Fondid AS", "EE001234567890123488", "muu ülekanne", "RCDT")));
    var externalReference = UUID.nameUUIDFromBytes((TUK75_IBAN + ":entry-ref-1").getBytes(UTF_8));
    verify(paymentCheckService)
        .record(
            UNRECOGNISED_MANAGEMENT_COMPANY_CREDIT,
            WARNING,
            externalReference.toString(),
            "credit not stated as a rebate or kickback is held in suspense, book it with a ledger adjustment: fund=TUK75, amount=100.00, bookingDate=2025-10-01, externalReference="
                + externalReference);
  }

  @Test
  void
      managementCompanyDebitNotStatedAsAManagementFee_landsInSuspenseAndIsRecordedAsAFindingToBookByHand() {
    var entry =
        entryWithCounterparty(
            new BigDecimal("-50.00"),
            "Kulude hüvitamine",
            "Tuleva Fondid AS",
            "EE001234567890123488",
            "ICDT");
    given(classifier.classify(entry))
        .willReturn(new PensionFundEntryClassifier.UnrecognisedManagementCompanyDebit());

    processor.process(statementWith(entry), TUK75_ACCOUNT);

    verify(fundBankLedger)
        .recordUnclassifiedBankEntry(
            eq(TUK75),
            eq(new BigDecimal("-50.00")),
            any(UUID.class),
            eq(FUND_INVESTMENT_CASH_CLEARING),
            eq(LocalDate.of(2025, 10, 1)),
            eq(
                new UnclassifiedEntryDetails(
                    "Tuleva Fondid AS", "EE001234567890123488", "Kulude hüvitamine", "ICDT")));
    verify(fundBankLedger, never()).recordManagementFeePayment(any(), any(), any(), any(), any());
    var externalReference = UUID.nameUUIDFromBytes((TUK75_IBAN + ":entry-ref-1").getBytes(UTF_8));
    verify(paymentCheckService)
        .record(
            UNRECOGNISED_MANAGEMENT_COMPANY_DEBIT,
            WARNING,
            externalReference.toString(),
            "debit not stated as a management fee is held in suspense, book it with a ledger adjustment: fund=TUK75, amount=-50.00, bookingDate=2025-10-01, externalReference="
                + externalReference);
  }

  @Test
  void underlyingFundManagementFeePayment_isRecordedOnItsOwnExpenseAccountWithoutAFinding() {
    var entry =
        entryWithCounterparty(
            new BigDecimal("-50.00"),
            "BR tasud TUK75",
            "Tuleva Fondid AS",
            "EE001234567890123488",
            "ICDT");
    given(classifier.classify(entry))
        .willReturn(new PensionFundEntryClassifier.UnderlyingFundManagementFeePayment());

    processor.process(statementWith(entry), TUK75_ACCOUNT);

    verify(fundBankLedger)
        .recordUnderlyingFundManagementFeePayment(
            eq(TUK75),
            eq(new BigDecimal("-50.00")),
            any(UUID.class),
            eq(FUND_INVESTMENT_CASH_CLEARING),
            eq(LocalDate.of(2025, 10, 1)),
            eq("BR tasud TUK75"));
    verify(fundBankLedger, never()).recordManagementFeePayment(any(), any(), any(), any(), any());
    verify(fundBankLedger, never())
        .recordUnclassifiedBankEntry(any(), any(), any(), any(), any(), any());
    verifyNoInteractions(paymentCheckService);
  }

  @Test
  void bankFee_isRecordedAgainstTheAccountsClearingAccount() {
    var entry = entry(new BigDecimal("-5.00"), "kuutasu");
    when(classifier.classify(entry)).thenReturn(new PensionFundEntryClassifier.BankFee());

    processor.process(statementWith(entry), TUK75_ACCOUNT);

    verify(fundBankLedger)
        .recordCharge(
            eq(BankCharge.BANK_FEE),
            eq(TUK75),
            eq(new BigDecimal("-5.00")),
            any(UUID.class),
            eq(FUND_INVESTMENT_CASH_CLEARING),
            eq(LocalDate.of(2025, 10, 1)),
            any());
  }

  @Test
  void bankAdjustment_isRecorded() {
    var entry = entry(new BigDecimal("0.50"), "korrektsioon");
    when(classifier.classify(entry)).thenReturn(new PensionFundEntryClassifier.BankAdjustment());

    processor.process(statementWith(entry), TUK75_ACCOUNT);

    verify(fundBankLedger)
        .recordBankAdjustment(
            eq(TUK75),
            eq(new BigDecimal("0.50")),
            any(UUID.class),
            eq(FUND_INVESTMENT_CASH_CLEARING),
            eq(LocalDate.of(2025, 10, 1)));
  }

  @Test
  void managementFeeRebate_isRecordedWithRemittanceInformation() {
    var entry = entry(new BigDecimal("4370.58"), "Management fee kickback VP00001 02/2026");
    when(classifier.classify(entry))
        .thenReturn(new PensionFundEntryClassifier.ManagementFeeRebate());

    processor.process(statementWith(entry), TUK75_ACCOUNT);

    verify(fundBankLedger)
        .recordManagementFeeRebate(
            eq(TUK75),
            eq(new BigDecimal("4370.58")),
            any(UUID.class),
            eq(FUND_INVESTMENT_CASH_CLEARING),
            eq(LocalDate.of(2025, 10, 1)),
            eq("Management fee kickback VP00001 02/2026"));
  }

  @Test
  void buySettlement_recordsPositiveUnits() {
    var entry = entry(new BigDecimal("-999000.00"), "DLA1/BDWTEIA/29000/34.448/Buy/");
    when(classifier.classify(entry))
        .thenReturn(
            new PensionFundEntryClassifier.TradeSettlement(
                new TradeSettlementInfo(
                    new TradeSettlementDetails(
                        "DLA1",
                        "IE00BFG1TM61",
                        "BDWTEIA",
                        "iShares Developed World Screened Index Fund",
                        new BigDecimal("34.448")),
                    new BigDecimal("29000"))));

    processor.process(statementWith(entry), TUK75_ACCOUNT);

    verify(fundBankLedger)
        .recordTradeSettlement(
            eq(TUK75),
            eq(new BigDecimal("-999000.00")),
            eq(new BigDecimal("29000.00000")),
            any(UUID.class),
            eq(FUND_INVESTMENT_CASH_CLEARING),
            eq(
                new TradeSettlementDetails(
                    "DLA1",
                    "IE00BFG1TM61",
                    "BDWTEIA",
                    "iShares Developed World Screened Index Fund",
                    new BigDecimal("34.448"))),
            eq(LocalDate.of(2025, 10, 1)));
  }

  @Test
  void entryWithoutBookingTime_failsTheStatement() {
    var entry =
        new BankStatementEntry(
            null,
            new BigDecimal("2.00"),
            "EUR",
            TransactionType.CREDIT,
            "intress",
            "entry-ref-1",
            null,
            "INTR",
            null,
            true,
            ORIGINAL);

    assertThatThrownBy(() -> processor.process(statementWith(entry), TUK75_ACCOUNT))
        .isInstanceOf(IllegalStateException.class)
        .hasMessageContaining("booking time");
  }

  @Test
  void alreadyRecordedEntry_isSkippedRegardlessOfClassification() {
    var entry = entry(new BigDecimal("2.00"), "intress");
    when(fundBankLedger.existsForExternalReference(any(UUID.class))).thenReturn(true);

    processor.process(statementWith(entry), TUK75_ACCOUNT);

    verify(fundBankLedger, never())
        .recordInterestReceived(any(), any(), any(), any(), any(), any());
    verifyNoInteractions(classifier);
  }

  @Test
  void entryWithoutExternalId_failsTheStatement() {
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

    assertThatThrownBy(() -> processor.process(statementWith(entry), TUK75_ACCOUNT))
        .isInstanceOf(IllegalStateException.class);
  }

  @Test
  void ownAccountTransfer_isRecordedAgainstTheOwnTransferAccount() {
    var entry = entry(new BigDecimal("1633975.32"), "Ülekanne fondi teisele kontole");
    when(classifier.classify(entry))
        .thenReturn(new PensionFundEntryClassifier.OwnAccountTransfer());

    processor.process(statementWith(entry), TUK75_ACCOUNT);

    verify(fundBankLedger)
        .recordOwnAccountTransfer(
            eq(TUK75),
            eq(new BigDecimal("1633975.32")),
            any(UUID.class),
            eq(LocalDate.of(2025, 10, 1)),
            eq("Ülekanne fondi teisele kontole"));
  }

  @Test
  void zeroAmountTradeSettlement_recordsUnitsWithoutNegating() {
    var entry = entry(BigDecimal.ZERO, "DLA1/BDWTEIA/1450.25/34.477/Sell/");
    when(classifier.classify(entry))
        .thenReturn(
            new PensionFundEntryClassifier.TradeSettlement(
                new TradeSettlementInfo(
                    new TradeSettlementDetails(
                        "DLA1",
                        "IE00BFG1TM61",
                        "BDWTEIA",
                        "iShares Developed World Screened Index Fund",
                        new BigDecimal("34.477")),
                    new BigDecimal("1450.25"))));

    processor.process(statementWith(entry), TUK75_ACCOUNT);

    verify(fundBankLedger)
        .recordTradeSettlement(
            eq(TUK75),
            eq(BigDecimal.ZERO.setScale(2, java.math.RoundingMode.HALF_UP)),
            eq(new BigDecimal("1450.25000")),
            any(UUID.class),
            eq(FUND_INVESTMENT_CASH_CLEARING),
            eq(
                new TradeSettlementDetails(
                    "DLA1",
                    "IE00BFG1TM61",
                    "BDWTEIA",
                    "iShares Developed World Screened Index Fund",
                    new BigDecimal("34.477"))),
            eq(LocalDate.of(2025, 10, 1)));
  }

  @Test
  void openingBalance_isLocatedByTypeEvenWhenListedAfterOtherBalances() {
    var statement =
        new BankStatement(
            BankStatement.BankStatementType.HISTORIC_STATEMENT,
            new BankStatementAccount(
                TUK75_IBAN, "Tuleva Maailma Aktsiate Pensionifond", "14118923"),
            List.of(
                new BankStatementBalance(
                    BankStatementBalance.StatementBalanceType.CLOSE,
                    LocalDate.of(2026, 2, 10),
                    new BigDecimal("999999.99")),
                new BankStatementBalance(
                    BankStatementBalance.StatementBalanceType.OPEN,
                    LocalDate.of(2026, 2, 10),
                    new BigDecimal("123456.78"))),
            List.of(),
            STATEMENT_PERIOD);

    processor.process(statement, TUK75_ACCOUNT);

    verify(fundBankLedger)
        .seedOpeningBalanceIfFirstStatement(
            TUK75, new BigDecimal("123456.78"), LocalDate.of(2026, 2, 10));
  }

  @Test
  void openingBalance_isOfferedToTheLedgerForFirstStatementSeeding() {
    var statement =
        new BankStatement(
            BankStatement.BankStatementType.HISTORIC_STATEMENT,
            new BankStatementAccount(
                TUK75_IBAN, "Tuleva Maailma Aktsiate Pensionifond", "14118923"),
            List.of(
                new BankStatementBalance(
                    BankStatementBalance.StatementBalanceType.OPEN,
                    LocalDate.of(2026, 2, 10),
                    new BigDecimal("123456.78"))),
            List.of(),
            STATEMENT_PERIOD);

    processor.process(statement, TUK75_ACCOUNT);

    verify(fundBankLedger)
        .seedOpeningBalanceIfFirstStatement(
            TUK75, new BigDecimal("123456.78"), LocalDate.of(2026, 2, 10));
  }

  @Test
  void intradayReport_leavesAPendingEntryForTheEndOfDayStatement() {
    var pending = pendingEntry(new BigDecimal("1000000.00"), "osakute laekumine");
    given(fundBankLedger.hasBankEntries(TUK75)).willReturn(true);

    processor.process(intradayReportWith(pending), TUK75_ACCOUNT);

    verify(fundBankLedger).hasBankEntries(TUK75);
    verifyNoMoreInteractions(fundBankLedger);
    verifyNoInteractions(classifier);
  }

  @Test
  void intradayReport_onAnAccountTheLedgerHasNoEntriesForYet_booksNothing() {
    var entry = entry(new BigDecimal("2.00"), "intress");

    processor.process(intradayReportWith(entry), TUK75_ACCOUNT);

    verify(fundBankLedger).hasBankEntries(TUK75);
    verifyNoMoreInteractions(fundBankLedger);
    verifyNoInteractions(classifier);
  }

  @Test
  void intradayReport_recordsABookedEntryAsItArrives() {
    var entry = entry(new BigDecimal("2.00"), "intress");
    given(fundBankLedger.hasBankEntries(TUK75)).willReturn(true);
    given(classifier.classify(entry)).willReturn(new PensionFundEntryClassifier.InterestReceived());

    processor.process(intradayReportWith(entry), TUK75_ACCOUNT);

    verify(fundBankLedger)
        .recordInterestReceived(
            eq(TUK75),
            eq(new BigDecimal("2.00")),
            any(UUID.class),
            eq(FUND_INVESTMENT_CASH_CLEARING),
            eq(LocalDate.of(2025, 10, 1)),
            any());
  }

  @Test
  void intradayReport_neverSeedsTheOpeningBalanceSoTheEndOfDayStatementSetsIt() {
    var report =
        new BankStatement(
            BankStatementType.INTRA_DAY_REPORT,
            new BankStatementAccount(
                TUK75_IBAN, "Tuleva Maailma Aktsiate Pensionifond", "14118923"),
            List.of(
                new BankStatementBalance(
                    BankStatementBalance.StatementBalanceType.OPEN,
                    LocalDate.of(2026, 2, 10),
                    new BigDecimal("123456.78"))),
            List.of(),
            STATEMENT_PERIOD);
    given(fundBankLedger.hasBankEntries(TUK75)).willReturn(true);

    processor.process(report, TUK75_ACCOUNT);

    verify(fundBankLedger, never()).seedOpeningBalanceIfFirstStatement(any(), any(), any());
  }

  @Test
  void endOfDayStatement_recordsEveryEntryWhateverItsStatus() {
    var entry = pendingEntry(new BigDecimal("2.00"), "intress");
    given(classifier.classify(entry)).willReturn(new PensionFundEntryClassifier.InterestReceived());

    processor.process(statementWith(entry), TUK75_ACCOUNT);

    verify(fundBankLedger)
        .recordInterestReceived(
            eq(TUK75),
            eq(new BigDecimal("2.00")),
            any(UUID.class),
            eq(FUND_INVESTMENT_CASH_CLEARING),
            eq(LocalDate.of(2025, 10, 1)),
            any());
  }

  @Test
  void statementWithAZeroOpeningBalance_seedsNothing() {
    var statement =
        new BankStatement(
            BankStatementType.HISTORIC_STATEMENT,
            new BankStatementAccount(
                TUK75_IBAN, "Tuleva Maailma Aktsiate Pensionifond", "14118923"),
            List.of(
                new BankStatementBalance(
                    BankStatementBalance.StatementBalanceType.OPEN,
                    LocalDate.of(2026, 2, 10),
                    BigDecimal.ZERO)),
            List.of(),
            STATEMENT_PERIOD);

    processor.process(statement, TUK75_ACCOUNT);

    verify(fundBankLedger, never()).seedOpeningBalanceIfFirstStatement(any(), any(), any());
  }

  @Test
  void statementWithoutAnOpeningBalance_seedsNothing() {
    processor.process(statementWith(), TUK75_ACCOUNT);

    verify(fundBankLedger, never()).seedOpeningBalanceIfFirstStatement(any(), any(), any());
  }

  private BankStatement intradayReportWith(BankStatementEntry... entries) {
    return new BankStatement(
        BankStatementType.INTRA_DAY_REPORT,
        new BankStatementAccount(TUK75_IBAN, "Tuleva Maailma Aktsiate Pensionifond", "14118923"),
        List.of(),
        List.of(entries),
        STATEMENT_PERIOD);
  }

  private BankStatementEntry pendingEntry(BigDecimal amount, String remittanceInformation) {
    return new BankStatementEntry(
        null,
        amount,
        "EUR",
        amount.signum() >= 0 ? TransactionType.CREDIT : TransactionType.DEBIT,
        remittanceInformation,
        "entry-ref-1",
        null,
        null,
        Instant.parse("2025-10-01T20:59:59.999999Z"),
        false,
        ORIGINAL);
  }

  private BankStatement statementWith(BankStatementEntry... entries) {
    return new BankStatement(
        BankStatementType.HISTORIC_STATEMENT,
        new BankStatementAccount(TUK75_IBAN, "Tuleva Maailma Aktsiate Pensionifond", "14118923"),
        List.of(),
        List.of(entries),
        STATEMENT_PERIOD);
  }

  private BankStatementEntry entry(BigDecimal amount, String remittanceInformation) {
    return new BankStatementEntry(
        null,
        amount,
        "EUR",
        amount.signum() >= 0 ? TransactionType.CREDIT : TransactionType.DEBIT,
        remittanceInformation,
        "entry-ref-1",
        null,
        null,
        Instant.parse("2025-10-01T20:59:59.999999Z"),
        true,
        ORIGINAL);
  }

  private BankStatementEntry entryWithCounterparty(
      BigDecimal amount,
      String remittanceInformation,
      String counterpartyName,
      String counterpartyIban,
      String subFamilyCode) {
    return new BankStatementEntry(
        new BankStatementEntry.CounterPartyDetails(counterpartyName, counterpartyIban, null),
        amount,
        "EUR",
        amount.signum() >= 0 ? TransactionType.CREDIT : TransactionType.DEBIT,
        remittanceInformation,
        "entry-ref-1",
        null,
        subFamilyCode,
        Instant.parse("2025-10-01T20:59:59.999999Z"),
        true,
        ORIGINAL);
  }
}
