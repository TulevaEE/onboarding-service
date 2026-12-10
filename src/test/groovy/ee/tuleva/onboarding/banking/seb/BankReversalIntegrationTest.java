package ee.tuleva.onboarding.banking.seb;

import static ee.tuleva.onboarding.banking.BankAccountType.FUND_INVESTMENT_EUR;
import static ee.tuleva.onboarding.banking.BankType.SEB;
import static ee.tuleva.onboarding.ledger.SystemAccount.BANK_ADJUSTMENT;
import static ee.tuleva.onboarding.ledger.SystemAccount.BANK_FEE;
import static ee.tuleva.onboarding.ledger.SystemAccount.FUND_INVESTMENT_CASH_CLEARING;
import static ee.tuleva.onboarding.ledger.SystemAccount.INTEREST_INCOME;
import static ee.tuleva.onboarding.ledger.SystemAccount.OVERDRAFT_INTEREST;
import static ee.tuleva.onboarding.ledger.SystemAccount.UNPAIRED_BANK_REVERSAL;
import static ee.tuleva.onboarding.tulevafund.TulevaFund.TKF100;
import static org.assertj.core.api.Assertions.assertThat;

import ee.tuleva.onboarding.banking.BankAccounts;
import ee.tuleva.onboarding.banking.event.BankMessageEvents.ProcessBankMessagesRequested;
import ee.tuleva.onboarding.banking.message.BankingMessage;
import ee.tuleva.onboarding.banking.message.BankingMessageRepository;
import ee.tuleva.onboarding.ledger.BankCharges;
import ee.tuleva.onboarding.ledger.BankChargesRepository;
import ee.tuleva.onboarding.ledger.LedgerService;
import ee.tuleva.onboarding.ledger.SystemAccount;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationEventPublisher;

@SebIntegrationTest
class BankReversalIntegrationTest {

  private static final LocalDate JANUARY_FIRST = LocalDate.of(2026, 1, 1);
  private static final LocalDate JANUARY_LAST = LocalDate.of(2026, 1, 31);

  @Autowired private BankingMessageRepository bankingMessageRepository;
  @Autowired private ApplicationEventPublisher eventPublisher;
  @Autowired private LedgerService ledgerService;
  @Autowired private BankChargesRepository bankChargesRepository;
  @Autowired private BankAccounts bankAccounts;

  @Test
  void aServiceFeeTheBankRefundsNetsOutOfTheFundsChargesBesideItsOverdraftInterest() {
    persist(
        statement(
            "2026-01-21",
            "0.00",
            "8.69",
            entry(
                    "2026-01-21",
                    "FEE-1",
                    "0.06",
                    "DBIT",
                    "ICDT",
                    "FEES",
                    "Teenustasu RD313060795",
                    "")
                + entry("2026-01-21", "INT-1", "10.00", "CRDT", "MCOP", "INTR", "Intress", "")
                + entry(
                    "2026-01-21",
                    "INT-2",
                    "1.25",
                    "DBIT",
                    "MCOP",
                    "INTR",
                    "Arvelduskrediidi intress",
                    "")));
    persist(
        statement(
            "2026-01-23",
            "8.69",
            "8.75",
            entry(
                "2026-01-23",
                "RVSL-1",
                "0.06",
                "CRDT",
                "MCOP",
                "ADJT",
                "Teenustasu RD313060795 tagastus",
                "<RvslInd>true</RvslInd>")));

    eventPublisher.publishEvent(new ProcessBankMessagesRequested());

    assertThat(bankChargesRepository.chargedBetween(TKF100, JANUARY_FIRST, JANUARY_LAST))
        .usingRecursiveComparison()
        .withComparatorForType(BigDecimal::compareTo, BigDecimal.class)
        .isEqualTo(new BankCharges(BigDecimal.ZERO, new BigDecimal("1.25")));
    assertThat(
            bankChargesRepository.hasUnpairedReversalBetween(TKF100, JANUARY_FIRST, JANUARY_LAST))
        .isFalse();
    assertThat(balance(BANK_FEE)).isZero();
    assertThat(balance(OVERDRAFT_INTEREST)).isEqualByComparingTo("1.25");
    assertThat(balance(INTEREST_INCOME)).isEqualByComparingTo("-10.00");
    assertThat(balance(BANK_ADJUSTMENT)).isZero();
    assertThat(balance(UNPAIRED_BANK_REVERSAL)).isZero();
    assertThat(balance(FUND_INVESTMENT_CASH_CLEARING)).isEqualByComparingTo("8.75");
  }

  @Test
  void aRefundWhoseFeeIsNotInTheLedgerIsAnUnpairedReversalOfTheFundsWindow() {
    persist(
        statement(
            "2026-01-23",
            "0.00",
            "0.06",
            entry(
                "2026-01-23",
                "RVSL-1",
                "0.06",
                "CRDT",
                "MCOP",
                "ADJT",
                "Teenustasu RD313060795 tagastus",
                "<RvslInd>true</RvslInd>")));

    eventPublisher.publishEvent(new ProcessBankMessagesRequested());

    assertThat(
            bankChargesRepository.hasUnpairedReversalBetween(TKF100, JANUARY_FIRST, JANUARY_LAST))
        .isTrue();
    assertThat(balance(UNPAIRED_BANK_REVERSAL)).isEqualByComparingTo("-0.06");
    assertThat(balance(BANK_FEE)).isZero();
  }

  private BigDecimal balance(SystemAccount account) {
    return ledgerService.getSystemAccount(account, TKF100).getBalance();
  }

  private void persist(String xml) {
    var messageId = UUID.randomUUID().toString();
    bankingMessageRepository.save(
        BankingMessage.builder()
            .bankType(SEB)
            .requestId(messageId)
            .trackingId(messageId)
            .rawResponse(xml)
            .timezone("Europe/Tallinn")
            .build());
  }

  private static String entry(
      String day,
      String reference,
      String amount,
      String direction,
      String family,
      String subFamily,
      String remittance,
      String reversalIndicator) {
    return """
        <Ntry>
          <NtryRef>%1$s</NtryRef>
          <Amt Ccy="EUR">%2$s</Amt>
          <CdtDbtInd>%3$s</CdtDbtInd>
          %7$s
          <Sts>BOOK</Sts>
          <BookgDt><Dt>%8$s</Dt></BookgDt>
          <ValDt><Dt>%8$s</Dt></ValDt>
          <BkTxCd>
            <Domn>
              <Cd>PMNT</Cd>
              <Fmly>
                <Cd>%4$s</Cd>
                <SubFmlyCd>%5$s</SubFmlyCd>
              </Fmly>
            </Domn>
          </BkTxCd>
          <NtryDtls>
            <TxDtls>
              <Refs><AcctSvcrRef>%1$s</AcctSvcrRef></Refs>
              <RltdPties><Cdtr><Nm>SEB Pank</Nm></Cdtr></RltdPties>
              <RmtInf><Ustrd>%6$s</Ustrd></RmtInf>
            </TxDtls>
          </NtryDtls>
        </Ntry>
        """
        .formatted(
            reference, amount, direction, family, subFamily, remittance, reversalIndicator, day);
  }

  private String statement(String day, String opening, String closing, String entries) {
    return """
        <?xml version="1.0" encoding="UTF-8"?>
        <Document xmlns="urn:iso:std:iso:20022:tech:xsd:camt.053.001.02">
          <BkToCstmrStmt>
            <GrpHdr>
              <MsgId>test-reversal-%1$s</MsgId>
              <CreDtTm>%1$sT23:00:00</CreDtTm>
            </GrpHdr>
            <Stmt>
              <Id>test-stmt-reversal-%1$s</Id>
              <CreDtTm>%1$sT23:00:00</CreDtTm>
              <FrToDt>
                <FrDtTm>%1$sT00:00:00</FrDtTm>
                <ToDtTm>%1$sT23:59:59</ToDtTm>
              </FrToDt>
              <Acct>
                <Id><IBAN>%2$s</IBAN></Id>
                <Ccy>EUR</Ccy>
                <Ownr>
                  <Nm>TULEVA TAIENDAV KOGUMISFOND</Nm>
                  <Id><OrgId><Othr><Id>14118923</Id></Othr></OrgId></Id>
                </Ownr>
              </Acct>
              <Bal>
                <Tp><CdOrPrtry><Cd>OPBD</Cd></CdOrPrtry></Tp>
                <Amt Ccy="EUR">%3$s</Amt>
                <CdtDbtInd>CRDT</CdtDbtInd>
                <Dt><Dt>%1$s</Dt></Dt>
              </Bal>
              <Bal>
                <Tp><CdOrPrtry><Cd>CLBD</Cd></CdOrPrtry></Tp>
                <Amt Ccy="EUR">%4$s</Amt>
                <CdtDbtInd>CRDT</CdtDbtInd>
                <Dt><Dt>%1$s</Dt></Dt>
              </Bal>
              %5$s
            </Stmt>
          </BkToCstmrStmt>
        </Document>
        """
        .formatted(
            day, bankAccounts.getIban(TKF100, FUND_INVESTMENT_EUR), opening, closing, entries);
  }
}
