package ee.tuleva.onboarding.investment.check.health;

import static ee.tuleva.onboarding.banking.BankAccountType.FUND_INVESTMENT_EUR;
import static ee.tuleva.onboarding.investment.check.health.HealthCheckSeverity.NOT_RUN;
import static ee.tuleva.onboarding.investment.check.health.HealthCheckSeverity.WARNING;
import static ee.tuleva.onboarding.investment.check.health.HealthCheckType.REGISTRAR_MONEY;
import static ee.tuleva.onboarding.investment.check.health.HealthCheckType.TRADE_SETTLEMENT;
import static ee.tuleva.onboarding.investment.check.health.OpenTradeChangesTest.trade;
import static ee.tuleva.onboarding.investment.check.health.OpenTradeChangesTest.trades;
import static ee.tuleva.onboarding.investment.position.AccountType.NAV;
import static ee.tuleva.onboarding.investment.position.AccountType.UNITS;
import static ee.tuleva.onboarding.investment.transaction.TransactionType.BUY;
import static ee.tuleva.onboarding.ledger.SystemAccount.FUND_INVESTMENT_CASH_CLEARING;
import static ee.tuleva.onboarding.tulevafund.TulevaFund.TUK75;
import static java.util.UUID.randomUUID;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.BDDMockito.given;

import ee.tuleva.onboarding.banking.BankAccount;
import ee.tuleva.onboarding.banking.BankAccounts;
import ee.tuleva.onboarding.fund.FundNavValues;
import ee.tuleva.onboarding.fund.FundNavValues.NavPoint;
import ee.tuleva.onboarding.investment.InvestmentStackConfiguration;
import ee.tuleva.onboarding.investment.position.FundPosition;
import ee.tuleva.onboarding.ledger.FundBankLedger;
import ee.tuleva.onboarding.ledger.TradeSettlementDetails;
import ee.tuleva.onboarding.ledger.UnclassifiedEntryDetails;
import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;

@DataJpaTest
@Import(InvestmentStackConfiguration.class)
class PositionBankReconciliationIntegrationTest {

  private static final LocalDate THURSDAY = LocalDate.of(2026, 11, 12);
  private static final LocalDate FRIDAY = LocalDate.of(2026, 11, 13);
  private static final LocalDate MONDAY = LocalDate.of(2026, 11, 16);
  private static final String TUK75_INVESTMENT_IBAN = "EE111111111111111111";
  private static final String MSCI_WORLD = "IE00BFG1TM61";
  private static final String NET_ASSETS = "20000000.00";

  @Autowired PositionBankReconciliationChecker checker;
  @Autowired FundBankLedger fundBankLedger;
  @Autowired JdbcClient jdbcClient;
  @Autowired BankAccounts bankAccounts;
  @Autowired FundNavValues fundNavValues;

  @BeforeEach
  void inputs() {
    given(bankAccounts.findAll(TUK75))
        .willReturn(
            List.of(new BankAccount(TUK75_INVESTMENT_IBAN, FUND_INVESTMENT_EUR, TUK75, "client")));
    given(fundNavValues.latestValueOnOrBefore(TUK75.getIsin(), THURSDAY))
        .willReturn(Optional.of(new NavPoint(THURSDAY, new BigDecimal("1.60000"))));
  }

  @Test
  void passesWhenTheDaysBookedRegistrarMoneyAndTradeSettlementsMatchTheReport() {
    storeStatement(FRIDAY);
    contribution("16000.00", THURSDAY);
    contribution("24000.00", FRIDAY);
    payout("8000.00", FRIDAY, "Fondipensioni maksete lunastamine");
    tradeSettlement("-50000.00", "100", FRIDAY);

    var findings =
        checker.check(
            TUK75,
            FRIDAY,
            report(FRIDAY, "1010000.000"),
            report(THURSDAY, "1000000.000"),
            OpenTradeChanges.between(
                TUK75,
                THURSDAY,
                trades(trade(TUK75, "DLA1", MSCI_WORLD, BUY, "100", "50000.00")),
                FRIDAY,
                trades()));

    assertThat(findings).isEmpty();
  }

  @Test
  void staysQuietOnARemainderOfAThousandthOfAPercentOfNetAssetsAndWarnsOnceMoneyTakesItAbove() {
    storeStatement(FRIDAY);
    contribution("16200.00", FRIDAY);
    var findingsAtTheThreshold =
        checker.check(
            TUK75,
            FRIDAY,
            report(FRIDAY, "1010000.000"),
            report(THURSDAY, "1000000.000"),
            OpenTradeChanges.between(TUK75, THURSDAY, trades(), FRIDAY, trades()));

    contribution("50.00", FRIDAY);
    var findingsAboveTheThreshold =
        checker.check(
            TUK75,
            FRIDAY,
            report(FRIDAY, "1010000.000"),
            report(THURSDAY, "1000000.000"),
            OpenTradeChanges.between(TUK75, THURSDAY, trades(), FRIDAY, trades()));

    assertThat(findingsAtTheThreshold).isEmpty();
    assertThat(findingsAboveTheThreshold)
        .containsExactly(
            new HealthCheckFinding(
                TUK75,
                REGISTRAR_MONEY,
                WARNING,
                "Unit change and registrar money differ by -250.00 (0.001% of net assets),"
                    + " NAV too high. Units 10000.000 × NAV 1.60000 of 2026-11-12 = 16000.00;"
                    + " registrar money on the bank: in 16250.00, out 0.00; change in unit"
                    + " receivables 0.00, in redemption payables 0.00. Ask SEB whether a payable"
                    + " of redeemed units, or units for money received, are missing from the"
                    + " report before the NAV"));
  }

  @Test
  void warnsWhenARavaPayoutLeftTheBankWithNoUnitsCancelledAndCountsTheEntriesStillInSuspense() {
    storeStatement(FRIDAY);
    payout("5928441.07", FRIDAY, "RAVA osakute lunastamine");
    fundBankLedger.recordUnclassifiedBankEntry(
        TUK75,
        new BigDecimal("-120.00"),
        randomUUID(),
        FUND_INVESTMENT_CASH_CLEARING,
        FRIDAY,
        new UnclassifiedEntryDetails(null, null, "Synthetic unknown debit", null));

    var findings =
        checker.check(
            TUK75,
            FRIDAY,
            report(FRIDAY, "1000000.000"),
            report(THURSDAY, "1000000.000"),
            OpenTradeChanges.between(TUK75, THURSDAY, trades(), FRIDAY, trades()));

    assertThat(findings)
        .containsExactly(
            new HealthCheckFinding(
                TUK75,
                REGISTRAR_MONEY,
                WARNING,
                "Unit change and registrar money differ by 5928441.07 (29.642% of net assets),"
                    + " NAV too low. Units 0.000 × NAV 1.60000 of 2026-11-12 = 0.00; registrar"
                    + " money on the bank: in 0.00, out 5928441.07 (SECOND_PILLAR_EXIT"
                    + " 5928441.07); change in unit receivables 0.00, in redemption payables"
                    + " 0.00. Bank entries of the fund booked after 2026-11-12 still"
                    + " unclassified: 1. Classify them first; if they don't explain the difference,"
                    + " ask SEB whether a unit receivable is missing, or money left the fund with"
                    + " no units cancelled, before the NAV"));
  }

  @Test
  void warnsWhenATradeLeftTheListWithNoSettlementOnTheBankAndPassesOnceTheSettlementIsBooked() {
    storeStatement(FRIDAY);
    var tradeChanges =
        OpenTradeChanges.between(
            TUK75,
            THURSDAY,
            trades(trade(TUK75, "DLA1", MSCI_WORLD, BUY, "100", "50000.00")),
            FRIDAY,
            trades());
    var findingsBefore =
        checker.check(
            TUK75,
            FRIDAY,
            report(FRIDAY, "1000000.000"),
            report(THURSDAY, "1000000.000"),
            tradeChanges);

    tradeSettlement("-50000.00", "100", FRIDAY);
    var findingsAfter =
        checker.check(
            TUK75,
            FRIDAY,
            report(FRIDAY, "1000000.000"),
            report(THURSDAY, "1000000.000"),
            tradeChanges);

    assertThat(findingsBefore)
        .containsExactly(
            new HealthCheckFinding(
                TUK75,
                TRADE_SETTLEMENT,
                WARNING,
                "Trade settlements on the bank 0.00, trades that left SEB's trade list since"
                    + " 2026-11-12 -50000.00 (sells 0.00, buys 50000.00), difference 50000.00. A"
                    + " trade left the list with no settlement on the bank (cancelled?). Check it"
                    + " with SEB before the NAV"));
    assertThat(findingsAfter).isEmpty();
  }

  @Test
  void cannotRunUntilTheDaysBankStatementArrivesAndPassesOnceItHas() {
    contribution("16000.00", FRIDAY);
    var findingsBefore =
        checker.check(
            TUK75,
            FRIDAY,
            report(FRIDAY, "1010000.000"),
            report(THURSDAY, "1000000.000"),
            OpenTradeChanges.between(TUK75, THURSDAY, trades(), FRIDAY, trades()));

    storeStatement(FRIDAY);
    var findingsAfter =
        checker.check(
            TUK75,
            FRIDAY,
            report(FRIDAY, "1010000.000"),
            report(THURSDAY, "1000000.000"),
            OpenTradeChanges.between(TUK75, THURSDAY, trades(), FRIDAY, trades()));

    assertThat(findingsBefore)
        .containsExactly(
            new HealthCheckFinding(
                TUK75, REGISTRAR_MONEY, NOT_RUN, "No bank statement for 2026-11-13"),
            new HealthCheckFinding(
                TUK75, TRADE_SETTLEMENT, NOT_RUN, "No bank statement for 2026-11-13"));
    assertThat(findingsAfter).isEmpty();
  }

  @Test
  void cannotRunOnAMondayWhileAWeekendStatementIsMissingAndWarnsOnceItRevealsMoneyWithNoUnits() {
    var saturday = LocalDate.of(2026, 11, 14);
    given(fundNavValues.latestValueOnOrBefore(TUK75.getIsin(), FRIDAY))
        .willReturn(Optional.of(new NavPoint(FRIDAY, new BigDecimal("1.60000"))));
    contribution("16000.00", saturday);
    storeStatement(MONDAY);
    var findingsWithoutTheWeekend =
        checker.check(
            TUK75,
            MONDAY,
            report(MONDAY, "1000000.000"),
            report(FRIDAY, "1000000.000"),
            OpenTradeChanges.between(TUK75, FRIDAY, trades(), MONDAY, trades()));

    storeStatement(saturday);
    storeStatement(saturday.plusDays(1));
    var findingsWithTheWeekend =
        checker.check(
            TUK75,
            MONDAY,
            report(MONDAY, "1000000.000"),
            report(FRIDAY, "1000000.000"),
            OpenTradeChanges.between(TUK75, FRIDAY, trades(), MONDAY, trades()));

    assertThat(findingsWithoutTheWeekend)
        .containsExactly(
            new HealthCheckFinding(
                TUK75,
                REGISTRAR_MONEY,
                NOT_RUN,
                "No complete bank statement for every day from 2026-11-14 to 2026-11-16"),
            new HealthCheckFinding(
                TUK75,
                TRADE_SETTLEMENT,
                NOT_RUN,
                "No complete bank statement for every day from 2026-11-14 to 2026-11-16"));
    assertThat(findingsWithTheWeekend)
        .containsExactly(
            new HealthCheckFinding(
                TUK75,
                REGISTRAR_MONEY,
                WARNING,
                "Unit change and registrar money differ by -16000.00 (0.080% of net assets),"
                    + " NAV too high. Units 0.000 × NAV 1.60000 of 2026-11-13 = 0.00; registrar"
                    + " money on the bank: in 16000.00, out 0.00; change in unit receivables"
                    + " 0.00, in redemption payables 0.00. Ask SEB whether a payable of redeemed"
                    + " units, or units for money received, are missing from the report before"
                    + " the NAV"));
  }

  @Test
  void cannotRunOnADayInsideACatchUpStatementWhileOnlyItsFirstPageIsInAndPassesOnceItIsComplete() {
    contribution("16000.00", FRIDAY);
    storeCatchUpStatement(
        "<MsgPgntn><PgNb>1</PgNb><LastPgInd>false</LastPgInd></MsgPgntn>",
        "",
        Instant.parse("2026-11-17T02:00:00Z"));
    var findingsOnTheFirstPage =
        checker.check(
            TUK75,
            FRIDAY,
            report(FRIDAY, "1010000.000"),
            report(THURSDAY, "1000000.000"),
            OpenTradeChanges.between(TUK75, THURSDAY, trades(), FRIDAY, trades()));

    storeCatchUpStatement("", contributionBookedOn(FRIDAY), Instant.parse("2026-11-17T03:00:00Z"));
    var findingsOnceComplete =
        checker.check(
            TUK75,
            FRIDAY,
            report(FRIDAY, "1010000.000"),
            report(THURSDAY, "1000000.000"),
            OpenTradeChanges.between(TUK75, THURSDAY, trades(), FRIDAY, trades()));

    assertThat(findingsOnTheFirstPage)
        .containsExactly(
            new HealthCheckFinding(
                TUK75,
                REGISTRAR_MONEY,
                NOT_RUN,
                "2026-11-13 is inside a catch-up bank statement that is not complete or whose"
                    + " bookings do not add up day by day"),
            new HealthCheckFinding(
                TUK75,
                TRADE_SETTLEMENT,
                NOT_RUN,
                "2026-11-13 is inside a catch-up bank statement that is not complete or whose"
                    + " bookings do not add up day by day"));
    assertThat(findingsOnceComplete).isEmpty();
  }

  @Test
  void
      cannotRunOnAMondayWhileTheWeekendCatchUpStatementHasOnlyItsFirstPageInAndPassesOnceComplete() {
    var saturday = LocalDate.of(2026, 11, 14);
    var sunday = LocalDate.of(2026, 11, 15);
    given(fundNavValues.latestValueOnOrBefore(TUK75.getIsin(), FRIDAY))
        .willReturn(Optional.of(new NavPoint(FRIDAY, new BigDecimal("1.60000"))));
    storeStatement(MONDAY);
    store(
        saturday,
        sunday,
        catchUpStatement(
            saturday,
            sunday,
            "<MsgPgntn><PgNb>1</PgNb><LastPgInd>false</LastPgInd></MsgPgntn>",
            ""),
        Instant.parse("2026-11-17T02:00:00Z"));
    var findingsOnTheFirstPage =
        checker.check(
            TUK75,
            MONDAY,
            report(MONDAY, "1010000.000"),
            report(FRIDAY, "1000000.000"),
            OpenTradeChanges.between(TUK75, FRIDAY, trades(), MONDAY, trades()));

    contribution("16000.00", saturday);
    store(
        saturday,
        sunday,
        catchUpStatement(saturday, sunday, "", contributionBookedOn(saturday)),
        Instant.parse("2026-11-17T03:00:00Z"));
    var findingsOnceComplete =
        checker.check(
            TUK75,
            MONDAY,
            report(MONDAY, "1010000.000"),
            report(FRIDAY, "1000000.000"),
            OpenTradeChanges.between(TUK75, FRIDAY, trades(), MONDAY, trades()));

    assertThat(findingsOnTheFirstPage)
        .containsExactly(
            new HealthCheckFinding(
                TUK75,
                REGISTRAR_MONEY,
                NOT_RUN,
                "No complete bank statement for every day from 2026-11-14 to 2026-11-16"),
            new HealthCheckFinding(
                TUK75,
                TRADE_SETTLEMENT,
                NOT_RUN,
                "No complete bank statement for every day from 2026-11-14 to 2026-11-16"));
    assertThat(findingsOnceComplete).isEmpty();
  }

  private void contribution(String amount, LocalDate bookingDate) {
    fundBankLedger.recordRegistrarContribution(
        TUK75, new BigDecimal(amount), randomUUID(), bookingDate, "Tasud fondile - TUK75");
  }

  private void payout(String amount, LocalDate bookingDate, String remittance) {
    fundBankLedger.recordRegistrarPayout(
        TUK75, new BigDecimal(amount).negate(), randomUUID(), bookingDate, remittance);
  }

  private void tradeSettlement(String cash, String units, LocalDate bookingDate) {
    fundBankLedger.recordTradeSettlement(
        TUK75,
        new BigDecimal(cash),
        new BigDecimal(units),
        randomUUID(),
        FUND_INVESTMENT_CASH_CLEARING,
        new TradeSettlementDetails(
            "DLA1", MSCI_WORLD, "SPPW", "Synthetic MSCI World ETF", new BigDecimal("500.00")),
        bookingDate);
  }

  private static List<FundPosition> report(LocalDate date, String units) {
    return List.of(
        FundPosition.builder()
            .navDate(date)
            .fund(TUK75)
            .accountType(NAV)
            .accountName("Total")
            .marketValue(new BigDecimal(NET_ASSETS))
            .build(),
        FundPosition.builder()
            .navDate(date)
            .fund(TUK75)
            .accountType(UNITS)
            .accountName("Total outstanding units:")
            .accountId(TUK75.getIsin())
            .quantity(new BigDecimal(units))
            .build());
  }

  private void storeStatement(LocalDate statementDate) {
    store(
        statementDate,
        statementDate,
        statement(statementDate),
        Instant.parse("2026-11-14T02:00:00Z"));
  }

  private void storeCatchUpStatement(String pagination, String bookings, Instant received) {
    store(THURSDAY, MONDAY, catchUpStatement(THURSDAY, MONDAY, pagination, bookings), received);
  }

  private void store(
      LocalDate statementFrom, LocalDate statementTo, String rawResponse, Instant received) {
    jdbcClient
        .sql(
            """
            insert into banking_message (id, bank_type, request_id, tracking_id, raw_response,
              timezone, message_type, account_iban, statement_from, statement_to, processed_at,
              received_at)
            values (:id, 'SEB', 'request', 'tracking', :rawResponse, 'Europe/Tallinn',
              'HISTORIC_STATEMENT', :iban, :statementFrom, :statementTo, :receivedAt,
              :receivedAt)
            """)
        .param("id", UUID.randomUUID())
        .param("rawResponse", rawResponse)
        .param("iban", TUK75_INVESTMENT_IBAN)
        .param("statementFrom", statementFrom)
        .param("statementTo", statementTo)
        .param("receivedAt", Timestamp.from(received))
        .update();
  }

  private static String catchUpStatement(
      LocalDate from, LocalDate to, String pagination, String bookings) {
    return """
        <?xml version="1.0" encoding="UTF-8"?>
        <Document xmlns="urn:iso:std:iso:20022:tech:xsd:camt.053.001.02">
          <BkToCstmrStmt>
            <GrpHdr><MsgId>statement</MsgId><CreDtTm>%1$sT04:00:33+02:00</CreDtTm>%5$s</GrpHdr>
            <Stmt>
              <Id>statement</Id>
              <CreDtTm>%1$sT04:00:33+02:00</CreDtTm>
              <FrToDt><FrDtTm>%2$sT00:00:00+02:00</FrDtTm><ToDtTm>%3$sT23:59:59+02:00</ToDtTm></FrToDt>
              <Acct>
                <Id><IBAN>%4$s</IBAN></Id>
                <Ownr><Nm>BGW TESTCLIENT1</Nm><Id><OrgId><Othr><Id>22255887</Id></Othr></OrgId></Id></Ownr>
              </Acct>
              <Bal>
                <Tp><CdOrPrtry><Cd>OPBD</Cd></CdOrPrtry></Tp>
                <Amt Ccy="EUR">1000000.00</Amt>
                <CdtDbtInd>CRDT</CdtDbtInd>
                <Dt><Dt>%2$s</Dt></Dt>
              </Bal>
              <Bal>
                <Tp><CdOrPrtry><Cd>CLBD</Cd></CdOrPrtry></Tp>
                <Amt Ccy="EUR">1016000.00</Amt>
                <CdtDbtInd>CRDT</CdtDbtInd>
                <Dt><Dt>%3$s</Dt></Dt>
              </Bal>
              %6$s
            </Stmt>
          </BkToCstmrStmt>
        </Document>
        """
        .formatted(to.plusDays(1), from, to, TUK75_INVESTMENT_IBAN, pagination, bookings);
  }

  private static String contributionBookedOn(LocalDate day) {
    return """
        <Ntry>
          <NtryRef>contribution</NtryRef>
          <Amt Ccy="EUR">16000.00</Amt>
          <CdtDbtInd>CRDT</CdtDbtInd>
          <Sts>BOOK</Sts>
          <BookgDt><Dt>%1$s</Dt></BookgDt>
          <NtryDtls><TxDtls>
            <Refs><AcctSvcrRef>contribution</AcctSvcrRef></Refs>
            <AmtDtls><TxAmt><Amt Ccy="EUR">16000.00</Amt></TxAmt></AmtDtls>
            <RmtInf><Ustrd>contribution</Ustrd></RmtInf>
          </TxDtls></NtryDtls>
        </Ntry>
        """
        .formatted(day);
  }

  private static String statement(LocalDate statementDate) {
    return """
        <?xml version="1.0" encoding="UTF-8"?>
        <Document xmlns="urn:iso:std:iso:20022:tech:xsd:camt.053.001.02">
          <BkToCstmrStmt>
            <GrpHdr><MsgId>statement</MsgId><CreDtTm>%1$sT04:00:33+02:00</CreDtTm></GrpHdr>
            <Stmt>
              <Id>statement</Id>
              <CreDtTm>%1$sT04:00:33+02:00</CreDtTm>
              <FrToDt><FrDtTm>%2$sT00:00:00+02:00</FrDtTm><ToDtTm>%2$sT23:59:59+02:00</ToDtTm></FrToDt>
              <Acct>
                <Id><IBAN>%3$s</IBAN></Id>
                <Ownr><Nm>BGW TESTCLIENT1</Nm><Id><OrgId><Othr><Id>22255887</Id></Othr></OrgId></Id></Ownr>
              </Acct>
              <Bal>
                <Tp><CdOrPrtry><Cd>OPBD</Cd></CdOrPrtry></Tp>
                <Amt Ccy="EUR">1000000.00</Amt>
                <CdtDbtInd>CRDT</CdtDbtInd>
                <Dt><Dt>%2$s</Dt></Dt>
              </Bal>
              <Bal>
                <Tp><CdOrPrtry><Cd>CLBD</Cd></CdOrPrtry></Tp>
                <Amt Ccy="EUR">1000000.00</Amt>
                <CdtDbtInd>CRDT</CdtDbtInd>
                <Dt><Dt>%2$s</Dt></Dt>
              </Bal>
            </Stmt>
          </BkToCstmrStmt>
        </Document>
        """
        .formatted(statementDate.plusDays(1), statementDate, TUK75_INVESTMENT_IBAN);
  }
}
