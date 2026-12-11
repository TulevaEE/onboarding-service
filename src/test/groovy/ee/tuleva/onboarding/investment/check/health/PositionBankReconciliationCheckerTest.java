package ee.tuleva.onboarding.investment.check.health;

import static ee.tuleva.onboarding.banking.BankAccountType.FUND_INVESTMENT_EUR;
import static ee.tuleva.onboarding.investment.check.health.HealthCheckSeverity.NOT_RUN;
import static ee.tuleva.onboarding.investment.check.health.HealthCheckSeverity.WARNING;
import static ee.tuleva.onboarding.investment.check.health.HealthCheckType.REGISTRAR_MONEY;
import static ee.tuleva.onboarding.investment.check.health.HealthCheckType.TRADE_SETTLEMENT;
import static ee.tuleva.onboarding.investment.check.health.OpenTradeChangesTest.trade;
import static ee.tuleva.onboarding.investment.check.health.OpenTradeChangesTest.trades;
import static ee.tuleva.onboarding.investment.config.InvestmentParameter.POSITION_BANK_RECONCILIATION_THRESHOLD;
import static ee.tuleva.onboarding.investment.position.AccountType.LIABILITY;
import static ee.tuleva.onboarding.investment.position.AccountType.NAV;
import static ee.tuleva.onboarding.investment.position.AccountType.RECEIVABLES;
import static ee.tuleva.onboarding.investment.position.AccountType.UNITS;
import static ee.tuleva.onboarding.investment.transaction.TransactionType.BUY;
import static ee.tuleva.onboarding.investment.transaction.TransactionType.SELL;
import static ee.tuleva.onboarding.ledger.RegistrarPayoutReason.FUND_PENSION;
import static ee.tuleva.onboarding.ledger.RegistrarPayoutReason.ONE_OFF_WITHDRAWAL;
import static ee.tuleva.onboarding.ledger.RegistrarPayoutReason.THIRD_PILLAR_REDEMPTION;
import static ee.tuleva.onboarding.ledger.RegistrarPayoutReason.THIRD_PILLAR_SWITCH;
import static ee.tuleva.onboarding.ledger.RegistrarPayoutReason.TRANSFER_TO_INSURANCE;
import static ee.tuleva.onboarding.tulevafund.TulevaFund.TKF100;
import static ee.tuleva.onboarding.tulevafund.TulevaFund.TUK75;
import static ee.tuleva.onboarding.tulevafund.TulevaFund.TUV100;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.verifyNoInteractions;

import ee.tuleva.onboarding.banking.BankAccount;
import ee.tuleva.onboarding.banking.BankAccounts;
import ee.tuleva.onboarding.banking.BankStatementBalances;
import ee.tuleva.onboarding.deadline.PublicHolidays;
import ee.tuleva.onboarding.fund.FundNavValues;
import ee.tuleva.onboarding.fund.FundNavValues.NavPoint;
import ee.tuleva.onboarding.investment.config.InvestmentParameterRepository;
import ee.tuleva.onboarding.investment.position.FundPosition;
import ee.tuleva.onboarding.investment.transaction.OpenTrade;
import ee.tuleva.onboarding.investment.transaction.OpenTrades;
import ee.tuleva.onboarding.ledger.RegistrarCashFlowRepository;
import ee.tuleva.onboarding.ledger.RegistrarContribution;
import ee.tuleva.onboarding.ledger.RegistrarPayout;
import ee.tuleva.onboarding.ledger.TradeSettlementBooking;
import ee.tuleva.onboarding.ledger.TradeSettlementBookings;
import ee.tuleva.onboarding.tulevafund.TulevaFund;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class PositionBankReconciliationCheckerTest {

  private static final LocalDate THURSDAY = LocalDate.of(2026, 11, 12);
  private static final LocalDate FRIDAY = LocalDate.of(2026, 11, 13);
  private static final BigDecimal SHARE_OF_NET_ASSETS = new BigDecimal("0.00005");

  @Mock RegistrarCashFlowRepository registrarCashFlows;
  @Mock TradeSettlementBookings tradeSettlements;
  @Mock FundNavValues fundNavValues;
  @Mock InvestmentParameterRepository investmentParameters;
  @Mock BankAccounts bankAccounts;
  @Mock BankStatementBalances bankStatementBalances;

  PositionBankReconciliationChecker checker;

  @BeforeEach
  void checker() {
    checker =
        new PositionBankReconciliationChecker(
            registrarCashFlows,
            tradeSettlements,
            fundNavValues,
            investmentParameters,
            new PublicHolidays(),
            bankAccounts,
            bankStatementBalances);
  }

  @Test
  void passesWhenTheUnitChangeAtThePrecedingNavEqualsTheRegistrarMoneyAndNoTradeSettled() {
    inputsInPlace(TUK75, THURSDAY, FRIDAY, "1.60000");
    contributions(TUK75, FRIDAY, "16000.00");

    var findings =
        checker.check(
            TUK75,
            FRIDAY,
            report(TUK75, FRIDAY, "1010000.000", "20000000.00"),
            report(TUK75, THURSDAY, "1000000.000", "20000000.00"),
            noTradeChanges(TUK75));

    assertThat(findings).isEmpty();
  }

  @Test
  void passesOnTheFifteenthWhenTheIssuedUnitsAreStillAUnitReceivableAndWhenTheMoneyClearsIt() {
    var fifteenth = LocalDate.of(2026, 9, 15);
    var sixteenth = LocalDate.of(2026, 9, 16);
    var fourteenth = LocalDate.of(2026, 9, 14);
    inputsInPlace(TUK75, fourteenth, fifteenth, "1.60000");
    var issuedButUnpaid = report(TUK75, fifteenth, "1010000.000", "20000000.00");
    issuedButUnpaid.add(unitReceivable(TUK75, fifteenth, "16000.00"));

    var issueDay =
        checker.check(
            TUK75,
            fifteenth,
            issuedButUnpaid,
            report(TUK75, fourteenth, "1000000.000", "20000000.00"),
            noTradeChanges(TUK75));

    inputsInPlace(TUK75, fifteenth, sixteenth, "1.60000");
    contributions(TUK75, sixteenth, "16000.00");
    var clearingDay =
        checker.check(
            TUK75,
            sixteenth,
            report(TUK75, sixteenth, "1010000.000", "20000000.00"),
            issuedButUnpaid,
            noTradeChanges(TUK75));

    assertThat(issueDay).isEmpty();
    assertThat(clearingDay).isEmpty();
  }

  @Test
  void warnsWhenUnitsWereCancelledWithNoPayoutAndNoPayableAsIfTheSeptemberRavaPayoutCameADayLate() {
    var lastDayOfAugust = LocalDate.of(2026, 8, 31);
    var firstOfSeptember = LocalDate.of(2026, 9, 1);
    inputsInPlace(TUK75, lastDayOfAugust, firstOfSeptember, "1.59789");
    contributions(TUK75, firstOfSeptember, "17607646.07");
    var lastAugustReport = report(TUK75, lastDayOfAugust, "700000000.000", "1140000000.00");
    lastAugustReport.add(unitReceivable(TUK75, lastDayOfAugust, "3637.24"));

    var findings =
        checker.check(
            TUK75,
            firstOfSeptember,
            report(TUK75, firstOfSeptember, "707306865.780", "1140000000.00"),
            lastAugustReport,
            noTradeChanges(TUK75));

    assertThat(findings)
        .containsExactly(
            new HealthCheckFinding(
                TUK75,
                REGISTRAR_MONEY,
                WARNING,
                "Unit change and registrar money differ by -5928441.07 (0.520% of net assets),"
                    + " NAV too high. Units 7306865.780 × NAV 1.59789 of 2026-08-31 ="
                    + " 11675567.76; registrar money on the bank: in 17607646.07, out 0.00;"
                    + " change in unit receivables -3637.24, in redemption payables 0.00."
                    + " Ask SEB whether a payable of redeemed units, or units for money"
                    + " received, are missing from the report before the NAV"));
  }

  @Test
  void warnsWhenAPayableOfRedeemedUnitsIsBookedButTheUnitsAreNotCancelled() {
    inputsInPlace(TUK75, THURSDAY, FRIDAY, "1.60000");
    var payableWithUnitsStillOut = report(TUK75, FRIDAY, "1000000.000", "20000000.00");
    payableWithUnitsStillOut.add(redemptionPayable(TUK75, FRIDAY, "-80000.00"));

    var findings =
        checker.check(
            TUK75,
            FRIDAY,
            payableWithUnitsStillOut,
            report(TUK75, THURSDAY, "1000000.000", "20000000.00"),
            noTradeChanges(TUK75));

    assertThat(findings)
        .containsExactly(
            new HealthCheckFinding(
                TUK75,
                REGISTRAR_MONEY,
                WARNING,
                "Unit change and registrar money differ by 80000.00 (0.400% of net assets), NAV"
                    + " too low. Units 0.000 × NAV 1.60000 of 2026-11-12 = 0.00; registrar"
                    + " money on the bank: in 0.00, out 0.00; change in unit receivables 0.00,"
                    + " in redemption payables -80000.00. Ask SEB whether a unit receivable is"
                    + " missing, or money left the fund with no units cancelled, before the"
                    + " NAV"));
  }

  @Test
  void namesThePayoutsByReasonAndTheBankEntriesStillUnclassifiedWhenItWarns() {
    inputsInPlace(TUK75, THURSDAY, FRIDAY, "1.60000");
    given(registrarCashFlows.findPayouts(TUK75, FRIDAY, FRIDAY))
        .willReturn(
            List.of(
                new RegistrarPayout(FRIDAY, new BigDecimal("12825.32"), FUND_PENSION),
                new RegistrarPayout(FRIDAY, new BigDecimal("54103.45"), ONE_OFF_WITHDRAWAL)));
    given(registrarCashFlows.countEntriesStillInSuspense(TUK75, FRIDAY, FRIDAY)).willReturn(2);

    var findings =
        checker.check(
            TUK75,
            FRIDAY,
            report(TUK75, FRIDAY, "1000000.000", "20000000.00"),
            report(TUK75, THURSDAY, "1000000.000", "20000000.00"),
            noTradeChanges(TUK75));

    assertThat(findings)
        .containsExactly(
            new HealthCheckFinding(
                TUK75,
                REGISTRAR_MONEY,
                WARNING,
                "Unit change and registrar money differ by 66928.77 (0.335% of net assets), NAV"
                    + " too low. Units 0.000 × NAV 1.60000 of 2026-11-12 = 0.00; registrar"
                    + " money on the bank: in 0.00, out 66928.77 (FUND_PENSION 12825.32,"
                    + " ONE_OFF_WITHDRAWAL 54103.45); change in unit receivables 0.00, in"
                    + " redemption payables 0.00. Bank entries of the fund booked after"
                    + " 2026-11-12 still unclassified: 2. Classify them first; if they don't"
                    + " explain the difference, ask SEB whether a unit receivable is missing, or"
                    + " money left the fund with no units cancelled, before the NAV"));
  }

  @Test
  void cannotReconcileUnitsWhenAUnitReceivableInTheReportHasNoAmount() {
    inputsInPlace(TUK75, THURSDAY, FRIDAY, "1.60000");
    var receivableWithoutAmount = report(TUK75, FRIDAY, "1000000.000", "20000000.00");
    receivableWithoutAmount.add(
        FundPosition.builder()
            .navDate(FRIDAY)
            .fund(TUK75)
            .accountType(RECEIVABLES)
            .accountName("Receivables of outstanding units")
            .accountId(TUK75.getIsin())
            .build());

    var findings =
        checker.check(
            TUK75,
            FRIDAY,
            receivableWithoutAmount,
            report(TUK75, THURSDAY, "1000000.000", "20000000.00"),
            noTradeChanges(TUK75));

    assertThat(findings)
        .containsExactly(
            notRun(
                TUK75,
                REGISTRAR_MONEY,
                "No amount in a unit receivable or redemption payable row of the report of"
                    + " 2026-11-12 or 2026-11-13"));
  }

  @Test
  void cannotRunOnADayInsideACatchUpStatementUntilItsDayClosingBalanceCanBeWorkedOut() {
    given(bankAccounts.findAll(TUK75)).willReturn(List.of(investmentAccount(TUK75)));
    given(bankStatementBalances.closingBalance(investmentAccount(TUK75), FRIDAY))
        .willReturn(Optional.empty());
    given(bankStatementBalances.isInsideAStatementClosingLater(investmentAccount(TUK75), FRIDAY))
        .willReturn(true);

    var findings =
        checker.check(
            TUK75,
            FRIDAY,
            report(TUK75, FRIDAY, "1000000.000", "20000000.00"),
            report(TUK75, THURSDAY, "1000000.000", "20000000.00"),
            noTradeChanges(TUK75));

    assertThat(findings)
        .containsExactly(
            notRun(
                TUK75,
                REGISTRAR_MONEY,
                "2026-11-13 is inside a catch-up bank statement that is not complete or whose"
                    + " bookings do not add up day by day"),
            notRun(
                TUK75,
                TRADE_SETTLEMENT,
                "2026-11-13 is inside a catch-up bank statement that is not complete or whose"
                    + " bookings do not add up day by day"));
  }

  @Test
  void neverRunsForAFundWithNoInvestmentBankAccountToCompareWith() {
    given(bankAccounts.findAll(TUK75)).willReturn(List.of());

    var findings =
        checker.check(
            TUK75,
            FRIDAY,
            report(TUK75, FRIDAY, "1010000.000", "20000000.00"),
            report(TUK75, THURSDAY, "1000000.000", "20000000.00"),
            noTradeChanges(TUK75));

    assertThat(findings).isEmpty();
  }

  @Test
  void keepsTheRegistrarMoneyWarningWhenTheTradeSettlementsCannotBeRead() {
    inputsInPlace(TUK75, THURSDAY, FRIDAY, "1.60000");
    var payableWithUnitsStillOut = report(TUK75, FRIDAY, "1000000.000", "20000000.00");
    payableWithUnitsStillOut.add(redemptionPayable(TUK75, FRIDAY, "-80000.00"));
    given(tradeSettlements.bookedFor(TUK75, FRIDAY, FRIDAY))
        .willThrow(new IllegalStateException("account name does not parse"));

    var findings =
        checker.check(
            TUK75,
            FRIDAY,
            payableWithUnitsStillOut,
            report(TUK75, THURSDAY, "1000000.000", "20000000.00"),
            noTradeChanges(TUK75));

    assertThat(findings)
        .extracting(HealthCheckFinding::checkType, HealthCheckFinding::severity)
        .containsExactly(tuple(REGISTRAR_MONEY, WARNING), tuple(TRADE_SETTLEMENT, NOT_RUN));
    assertThat(findings.getLast())
        .isEqualTo(notRun(TUK75, TRADE_SETTLEMENT, "Inputs for 2026-11-13 could not be read"));
  }

  @Test
  void keepsTheTradeSettlementWarningWhenTheRegistrarMoneyCannotBeRead() {
    inputsInPlace(TUK75, THURSDAY, FRIDAY, "1.60000");
    given(registrarCashFlows.findContributions(TUK75, FRIDAY, FRIDAY))
        .willThrow(new IllegalStateException("database down"));

    var findings =
        checker.check(
            TUK75,
            FRIDAY,
            report(TUK75, FRIDAY, "1000000.000", "20000000.00"),
            report(TUK75, THURSDAY, "1000000.000", "20000000.00"),
            tradesLeft(TUK75, trade(TUK75, "DLA1", "IE0005032192", BUY, "100", "50000.00")));

    assertThat(findings)
        .extracting(HealthCheckFinding::checkType, HealthCheckFinding::severity)
        .containsExactly(tuple(REGISTRAR_MONEY, NOT_RUN), tuple(TRADE_SETTLEMENT, WARNING));
    assertThat(findings.getFirst())
        .isEqualTo(notRun(TUK75, REGISTRAR_MONEY, "Inputs for 2026-11-13 could not be read"));
  }

  @Test
  void asksToClassifyTheBankEntriesStillUnclassifiedBeforeCheckingAMissingSettlementWithSeb() {
    inputsInPlace(TUK75, THURSDAY, FRIDAY, "1.60000");
    given(registrarCashFlows.countEntriesStillInSuspense(TUK75, FRIDAY, FRIDAY)).willReturn(1);

    var findings =
        checker.check(
            TUK75,
            FRIDAY,
            report(TUK75, FRIDAY, "1000000.000", "20000000.00"),
            report(TUK75, THURSDAY, "1000000.000", "20000000.00"),
            tradesLeft(TUK75, trade(TUK75, "DLA2", "IE00BFG1TM61", SELL, "10", "50000.00")));

    assertThat(findings)
        .containsExactly(
            new HealthCheckFinding(
                TUK75,
                TRADE_SETTLEMENT,
                WARNING,
                "Trade settlements on the bank 0.00, trades that left SEB's trade list since"
                    + " 2026-11-12 50000.00 (sells 50000.00, buys 0.00), difference -50000.00."
                    + " A trade left the list with no settlement on the bank (cancelled?). Bank"
                    + " entries of the fund booked after 2026-11-12 still unclassified: 1."
                    + " Classify them first; if they don't explain the difference, check it with"
                    + " SEB before the NAV"));
  }

  @Test
  void staysQuietWhenRedemptionsPricedTwoNavDaysEarlierLeaveALeftoverBelowTheThreshold() {
    var tuesday = LocalDate.of(2026, 11, 24);
    var wednesday = LocalDate.of(2026, 11, 25);
    inputsInPlace(TUV100, tuesday, wednesday, "1.38630");
    contributions(TUV100, wednesday, "569214.98");
    given(registrarCashFlows.findPayouts(TUV100, wednesday, wednesday))
        .willReturn(
            List.of(
                new RegistrarPayout(wednesday, new BigDecimal("289.66"), TRANSFER_TO_INSURANCE),
                new RegistrarPayout(
                    wednesday, new BigDecimal("174757.31"), THIRD_PILLAR_REDEMPTION),
                new RegistrarPayout(wednesday, new BigDecimal("235.15"), THIRD_PILLAR_SWITCH)));
    var tuesdayReport = report(TUV100, tuesday, "300000000.000", "400000000.00");
    tuesdayReport.add(unitReceivable(TUV100, tuesday, "378230.11"));

    var findings =
        checker.check(
            TUV100,
            wednesday,
            report(TUV100, wednesday, "300009629.298", "400000000.00"),
            tuesdayReport,
            noTradeChanges(TUV100));

    assertThat(findings).isEmpty();
  }

  @Test
  void comparesAMondayAfterHolidaysWithTheLastNavDayBeforeThem() {
    var lastDayBeforeChristmas = LocalDate.of(2026, 12, 23);
    var mondayAfter = LocalDate.of(2026, 12, 28);
    inputsInPlace(TUK75, lastDayBeforeChristmas, mondayAfter, "1.60000");
    given(registrarCashFlows.findContributions(TUK75, LocalDate.of(2026, 12, 24), mondayAfter))
        .willReturn(List.of(new RegistrarContribution(mondayAfter, new BigDecimal("16000.00"))));

    var findings =
        checker.check(
            TUK75,
            mondayAfter,
            report(TUK75, mondayAfter, "1010000.000", "20000000.00"),
            report(TUK75, lastDayBeforeChristmas, "1000000.000", "20000000.00"),
            noTradeChanges(TUK75));

    assertThat(findings).isEmpty();
  }

  @Test
  void cannotRunWhenTheReportBeforeIsNotForThePrecedingNavDay() {
    given(bankAccounts.findAll(TUK75)).willReturn(List.of(investmentAccount(TUK75)));

    var findings =
        checker.check(
            TUK75,
            FRIDAY,
            report(TUK75, FRIDAY, "1010000.000", "20000000.00"),
            report(TUK75, LocalDate.of(2026, 11, 11), "1000000.000", "20000000.00"),
            noTradeChanges(TUK75));

    assertThat(findings)
        .containsExactly(
            notRun(
                TUK75,
                REGISTRAR_MONEY,
                "No position report for the preceding NAV day 2026-11-12 (the report before is"
                    + " for 2026-11-11)"),
            notRun(
                TUK75,
                TRADE_SETTLEMENT,
                "No position report for the preceding NAV day 2026-11-12 (the report before is"
                    + " for 2026-11-11)"));
  }

  @Test
  void cannotRunWithoutAnEarlierReport() {
    given(bankAccounts.findAll(TUK75)).willReturn(List.of(investmentAccount(TUK75)));

    var findings =
        checker.check(
            TUK75,
            FRIDAY,
            report(TUK75, FRIDAY, "1010000.000", "20000000.00"),
            List.of(),
            OpenTradeChanges.unavailable("no position report before 2026-11-13"));

    assertThat(findings)
        .containsExactly(
            notRun(
                TUK75, REGISTRAR_MONEY, "No position report for the preceding NAV day 2026-11-12"),
            notRun(
                TUK75,
                TRADE_SETTLEMENT,
                "No position report for the preceding NAV day 2026-11-12"));
  }

  @Test
  void cannotRunUntilTheDaysBankStatementArrives() {
    given(bankAccounts.findAll(TUK75)).willReturn(List.of(investmentAccount(TUK75)));
    given(bankStatementBalances.closingBalance(investmentAccount(TUK75), FRIDAY))
        .willReturn(Optional.empty());

    var findings =
        checker.check(
            TUK75,
            FRIDAY,
            report(TUK75, FRIDAY, "1010000.000", "20000000.00"),
            report(TUK75, THURSDAY, "1000000.000", "20000000.00"),
            noTradeChanges(TUK75));

    assertThat(findings)
        .containsExactly(
            notRun(TUK75, REGISTRAR_MONEY, "No bank statement for 2026-11-13"),
            notRun(TUK75, TRADE_SETTLEMENT, "No bank statement for 2026-11-13"));
  }

  @Test
  void cannotRunOnAMondayUntilTheWeekendsBankStatementsAreProcessedToo() {
    var friday = LocalDate.of(2026, 11, 13);
    var monday = LocalDate.of(2026, 11, 16);
    inputsInPlace(TUK75, friday, monday, "1.60000");
    given(
            bankStatementBalances.hasAProcessedStatementForEveryDay(
                investmentAccount(TUK75), LocalDate.of(2026, 11, 14), monday))
        .willReturn(false);

    var findings =
        checker.check(
            TUK75,
            monday,
            report(TUK75, monday, "1000000.000", "20000000.00"),
            report(TUK75, friday, "1000000.000", "20000000.00"),
            noTradeChanges(TUK75));

    assertThat(findings)
        .containsExactly(
            notRun(
                TUK75,
                REGISTRAR_MONEY,
                "No processed bank statement for every day from 2026-11-14 to 2026-11-16"),
            notRun(
                TUK75,
                TRADE_SETTLEMENT,
                "No processed bank statement for every day from 2026-11-14 to 2026-11-16"));
  }

  @Test
  void cannotRunWithoutAThresholdInForce() {
    given(bankAccounts.findAll(TUK75)).willReturn(List.of(investmentAccount(TUK75)));
    given(bankStatementBalances.closingBalance(investmentAccount(TUK75), FRIDAY))
        .willReturn(Optional.of(new BigDecimal("1000000.00")));
    given(
            bankStatementBalances.hasAProcessedStatementForEveryDay(
                investmentAccount(TUK75), FRIDAY, FRIDAY))
        .willReturn(true);
    given(
            investmentParameters.findLatestValueIfPresent(
                POSITION_BANK_RECONCILIATION_THRESHOLD, FRIDAY))
        .willReturn(Optional.empty());

    var findings =
        checker.check(
            TUK75,
            FRIDAY,
            report(TUK75, FRIDAY, "1010000.000", "20000000.00"),
            report(TUK75, THURSDAY, "1000000.000", "20000000.00"),
            noTradeChanges(TUK75));

    assertThat(findings)
        .containsExactly(
            notRun(TUK75, REGISTRAR_MONEY, "No reconciliation threshold in force on 2026-11-13"),
            notRun(TUK75, TRADE_SETTLEMENT, "No reconciliation threshold in force on 2026-11-13"));
  }

  @Test
  void cannotReconcileUnitsWithoutThePublishedNavOfThePrecedingNavDay() {
    inputsInPlace(TUK75, THURSDAY, FRIDAY, "1.60000");
    given(fundNavValues.latestValueOnOrBefore(TUK75.getIsin(), THURSDAY))
        .willReturn(Optional.of(new NavPoint(LocalDate.of(2026, 11, 11), new BigDecimal("1.6"))));

    var findings =
        checker.check(
            TUK75,
            FRIDAY,
            report(TUK75, FRIDAY, "1010000.000", "20000000.00"),
            report(TUK75, THURSDAY, "1000000.000", "20000000.00"),
            noTradeChanges(TUK75));

    assertThat(findings)
        .containsExactly(notRun(TUK75, REGISTRAR_MONEY, "No published NAV for 2026-11-12"));
  }

  @Test
  void passesWhenTheBankSettledExactlyTheTradesThatLeftTheTradeList() {
    inputsInPlace(TUK75, THURSDAY, FRIDAY, "1.60000");
    settlements(TUK75, FRIDAY, "-11062558.30", "5000.00");

    var findings =
        checker.check(
            TUK75,
            FRIDAY,
            report(TUK75, FRIDAY, "1000000.000", "20000000.00"),
            report(TUK75, THURSDAY, "1000000.000", "20000000.00"),
            tradesLeft(
                TUK75,
                trade(TUK75, "DLA1", "IE0005032192", BUY, "100", "11062558.30"),
                trade(TUK75, "DLA2", "IE00BFG1TM61", SELL, "10", "5000.00")));

    assertThat(findings).isEmpty();
  }

  @Test
  void warnsWhenATradeLeftTheListWithNoSettlementOnTheBank() {
    inputsInPlace(TUK75, THURSDAY, FRIDAY, "1.60000");

    var findings =
        checker.check(
            TUK75,
            FRIDAY,
            report(TUK75, FRIDAY, "1000000.000", "20000000.00"),
            report(TUK75, THURSDAY, "1000000.000", "20000000.00"),
            tradesLeft(TUK75, trade(TUK75, "DLA1", "IE0005032192", BUY, "100", "50000.00")));

    assertThat(findings)
        .containsExactly(
            new HealthCheckFinding(
                TUK75,
                TRADE_SETTLEMENT,
                WARNING,
                "Trade settlements on the bank 0.00, trades that left SEB's trade list since"
                    + " 2026-11-12 -50000.00 (sells 0.00, buys 50000.00), difference 50000.00."
                    + " A trade left the list with no settlement on the bank (cancelled?)."
                    + " Check it with SEB before the NAV"));
  }

  @Test
  void warnsWhenTheBankSettledATradeThatNeverLeftTheList() {
    inputsInPlace(TUK75, THURSDAY, FRIDAY, "1.60000");
    settlements(TUK75, FRIDAY, "-50000.00");

    var findings =
        checker.check(
            TUK75,
            FRIDAY,
            report(TUK75, FRIDAY, "1000000.000", "20000000.00"),
            report(TUK75, THURSDAY, "1000000.000", "20000000.00"),
            noTradeChanges(TUK75));

    assertThat(findings)
        .containsExactly(
            new HealthCheckFinding(
                TUK75,
                TRADE_SETTLEMENT,
                WARNING,
                "Trade settlements on the bank -50000.00, trades that left SEB's trade list since"
                    + " 2026-11-12 0.00 (sells 0.00, buys 0.00), difference -50000.00. A"
                    + " settlement on the bank with no trade leaving the list. Check it with"
                    + " SEB before the NAV"));
  }

  @Test
  void warnsWhenASettledAmountDiffersFromItsTrade() {
    inputsInPlace(TUK75, THURSDAY, FRIDAY, "1.60000");
    settlements(TUK75, FRIDAY, "-48000.00");

    var findings =
        checker.check(
            TUK75,
            FRIDAY,
            report(TUK75, FRIDAY, "1000000.000", "20000000.00"),
            report(TUK75, THURSDAY, "1000000.000", "20000000.00"),
            tradesLeft(TUK75, trade(TUK75, "DLA1", "IE0005032192", BUY, "100", "50000.00")));

    assertThat(findings)
        .containsExactly(
            new HealthCheckFinding(
                TUK75,
                TRADE_SETTLEMENT,
                WARNING,
                "Trade settlements on the bank -48000.00, trades that left SEB's trade list since"
                    + " 2026-11-12 -50000.00 (sells 0.00, buys 50000.00), difference 2000.00."
                    + " The settled amounts differ from the trades. Check it with SEB before"
                    + " the NAV"));
  }

  @Test
  void cannotReconcileTradesWithoutBothTradeLists() {
    inputsInPlace(TUK75, THURSDAY, FRIDAY, "1.60000");

    var findings =
        checker.check(
            TUK75,
            FRIDAY,
            report(TUK75, FRIDAY, "1000000.000", "20000000.00"),
            report(TUK75, THURSDAY, "1000000.000", "20000000.00"),
            OpenTradeChanges.unavailable("no SEB trade list for 2026-11-13"));

    assertThat(findings)
        .containsExactly(
            notRun(
                TUK75,
                TRADE_SETTLEMENT,
                "Trades not reconciled: no SEB trade list for 2026-11-13"));
  }

  @Test
  void cannotReconcileTradesWhenTheTradeListHasRowsOfNoKnownFund() {
    inputsInPlace(TUK75, THURSDAY, FRIDAY, "1.60000");

    var findings =
        checker.check(
            TUK75,
            FRIDAY,
            report(TUK75, FRIDAY, "1000000.000", "20000000.00"),
            report(TUK75, THURSDAY, "1000000.000", "20000000.00"),
            OpenTradeChanges.between(
                TUK75,
                THURSDAY,
                trades(),
                FRIDAY,
                new OpenTrades(List.of(), Set.of(), List.of("Unknown client"))));

    assertThat(findings)
        .containsExactly(
            notRun(
                TUK75,
                TRADE_SETTLEMENT,
                "Trades not reconciled: SEB's trade list has rows not attributed to a fund"));
  }

  @Test
  void cannotReconcileUnitsWhenAReportHasNoUnitsRow() {
    inputsInPlace(TUK75, THURSDAY, FRIDAY, "1.60000");
    var withoutUnits = new ArrayList<>(report(TUK75, FRIDAY, "1000000.000", "20000000.00"));
    withoutUnits.removeIf(position -> position.getAccountType() == UNITS);

    var findings =
        checker.check(
            TUK75,
            FRIDAY,
            withoutUnits,
            report(TUK75, THURSDAY, "1000000.000", "20000000.00"),
            noTradeChanges(TUK75));

    assertThat(findings)
        .containsExactly(
            notRun(
                TUK75,
                REGISTRAR_MONEY,
                "No units in the position report of 2026-11-12 or 2026-11-13"));
  }

  @Test
  void cannotRunWithoutNetAssetsInTheReport() {
    given(bankAccounts.findAll(TUK75)).willReturn(List.of(investmentAccount(TUK75)));

    var findings =
        checker.check(
            TUK75,
            FRIDAY,
            report(TUK75, FRIDAY, "1000000.000", "0.00"),
            report(TUK75, THURSDAY, "1000000.000", "20000000.00"),
            noTradeChanges(TUK75));

    assertThat(findings)
        .containsExactly(
            notRun(TUK75, REGISTRAR_MONEY, "No net assets in the position report for 2026-11-13"),
            notRun(TUK75, TRADE_SETTLEMENT, "No net assets in the position report for 2026-11-13"));
  }

  @Test
  void neverRunsForTheSavingsFundWhoseUnitsDoNotGoThroughThePensionRegistrar() {
    var findings =
        checker.check(
            TKF100,
            FRIDAY,
            report(TKF100, FRIDAY, "1010000.000", "20000000.00"),
            report(TKF100, THURSDAY, "1000000.000", "20000000.00"),
            noTradeChanges(TKF100));

    assertThat(findings).isEmpty();
    verifyNoInteractions(registrarCashFlows, tradeSettlements, bankStatementBalances);
  }

  @Test
  void saysItCouldNotRunWhenAnInputCannotBeRead() {
    given(bankAccounts.findAll(TUK75)).willThrow(new IllegalStateException("database down"));

    var findings =
        checker.check(
            TUK75,
            FRIDAY,
            report(TUK75, FRIDAY, "1010000.000", "20000000.00"),
            report(TUK75, THURSDAY, "1000000.000", "20000000.00"),
            noTradeChanges(TUK75));

    assertThat(findings)
        .containsExactly(
            notRun(TUK75, REGISTRAR_MONEY, "Inputs for 2026-11-13 could not be read"),
            notRun(TUK75, TRADE_SETTLEMENT, "Inputs for 2026-11-13 could not be read"));
  }

  private void inputsInPlace(
      TulevaFund fund, LocalDate precedingNavDay, LocalDate navDate, String nav) {
    lenient().when(bankAccounts.findAll(fund)).thenReturn(List.of(investmentAccount(fund)));
    lenient()
        .when(bankStatementBalances.closingBalance(investmentAccount(fund), navDate))
        .thenReturn(Optional.of(new BigDecimal("1000000.00")));
    lenient()
        .when(
            bankStatementBalances.hasAProcessedStatementForEveryDay(
                investmentAccount(fund), precedingNavDay.plusDays(1), navDate))
        .thenReturn(true);
    lenient()
        .when(
            investmentParameters.findLatestValueIfPresent(
                POSITION_BANK_RECONCILIATION_THRESHOLD, navDate))
        .thenReturn(Optional.of(SHARE_OF_NET_ASSETS));
    lenient()
        .when(fundNavValues.latestValueOnOrBefore(fund.getIsin(), precedingNavDay))
        .thenReturn(Optional.of(new NavPoint(precedingNavDay, new BigDecimal(nav))));
  }

  private void contributions(TulevaFund fund, LocalDate bookingDay, String amount) {
    given(registrarCashFlows.findContributions(fund, bookingDay, bookingDay))
        .willReturn(List.of(new RegistrarContribution(bookingDay, new BigDecimal(amount))));
  }

  private void settlements(TulevaFund fund, LocalDate bookingDay, String... cashAmounts) {
    given(tradeSettlements.bookedFor(fund, bookingDay, bookingDay))
        .willReturn(
            List.of(cashAmounts).stream()
                .map(
                    amount ->
                        new TradeSettlementBooking(
                            fund, null, null, null, bookingDay, new BigDecimal(amount), null))
                .toList());
  }

  private static BankAccount investmentAccount(TulevaFund fund) {
    return new BankAccount("EE111111111111111111", FUND_INVESTMENT_EUR, fund, "client");
  }

  private static OpenTradeChanges noTradeChanges(TulevaFund fund) {
    return OpenTradeChanges.between(fund, THURSDAY, trades(), FRIDAY, trades());
  }

  private static OpenTradeChanges tradesLeft(TulevaFund fund, OpenTrade... settled) {
    return OpenTradeChanges.between(fund, THURSDAY, trades(settled), FRIDAY, trades());
  }

  private static HealthCheckFinding notRun(TulevaFund fund, HealthCheckType type, String message) {
    return new HealthCheckFinding(fund, type, NOT_RUN, message);
  }

  private static ArrayList<FundPosition> report(
      TulevaFund fund, LocalDate date, String units, String netAssets) {
    var positions = new ArrayList<FundPosition>();
    positions.add(
        FundPosition.builder()
            .navDate(date)
            .fund(fund)
            .accountType(NAV)
            .accountName("Total")
            .marketValue(new BigDecimal(netAssets))
            .build());
    positions.add(
        FundPosition.builder()
            .navDate(date)
            .fund(fund)
            .accountType(UNITS)
            .accountName("Total outstanding units:")
            .accountId(fund.getIsin())
            .quantity(new BigDecimal(units))
            .build());
    return positions;
  }

  private static FundPosition unitReceivable(TulevaFund fund, LocalDate date, String amount) {
    return FundPosition.builder()
        .navDate(date)
        .fund(fund)
        .accountType(RECEIVABLES)
        .accountName("Receivables of outstanding units")
        .accountId(fund.getIsin())
        .marketValue(new BigDecimal(amount))
        .build();
  }

  private static FundPosition redemptionPayable(TulevaFund fund, LocalDate date, String amount) {
    return FundPosition.builder()
        .navDate(date)
        .fund(fund)
        .accountType(LIABILITY)
        .accountName("Payables of redeemed units")
        .accountId(fund.getIsin())
        .marketValue(new BigDecimal(amount))
        .build();
  }
}
