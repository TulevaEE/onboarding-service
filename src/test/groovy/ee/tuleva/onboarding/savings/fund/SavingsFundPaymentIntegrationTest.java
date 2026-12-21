package ee.tuleva.onboarding.savings.fund;

import static ee.tuleva.onboarding.aml.sanctions.ScreeningHit.SANCTIONED;
import static ee.tuleva.onboarding.banking.BankAccountType.FUND_INVESTMENT_EUR;
import static ee.tuleva.onboarding.banking.seb.Seb.SEB_GATEWAY_TIME_ZONE;
import static ee.tuleva.onboarding.ledger.LedgerParty.PartyType.*;
import static ee.tuleva.onboarding.ledger.LedgerTransaction.TransactionType.PAYMENT_BOUNCE_BACK;
import static ee.tuleva.onboarding.ledger.LedgerTransaction.TransactionType.PAYMENT_CANCELLED;
import static ee.tuleva.onboarding.ledger.LedgerTransaction.TransactionType.PAYMENT_RECEIVED;
import static ee.tuleva.onboarding.ledger.SystemAccount.*;
import static ee.tuleva.onboarding.ledger.UserAccount.*;
import static ee.tuleva.onboarding.party.ParentChildLinkStatus.PENDING_KYC;
import static ee.tuleva.onboarding.party.PartyId.Type.PERSON;
import static ee.tuleva.onboarding.party.RepresentationType.LEGAL_REPRESENTATIVE;
import static ee.tuleva.onboarding.savings.SavingFundPayment.Status.*;
import static ee.tuleva.onboarding.savings.SavingsFundOnboardingStatus.COMPLETED;
import static ee.tuleva.onboarding.savings.fund.OnboardingStatusChangeReason.*;
import static ee.tuleva.onboarding.tulevafund.TulevaFund.TKF100;
import static java.math.BigDecimal.ZERO;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anySet;
import static org.mockito.BDDMockito.given;

import ee.tuleva.onboarding.aml.sanctions.MatchResponse;
import ee.tuleva.onboarding.aml.sanctions.PepAndSanctionCheckService;
import ee.tuleva.onboarding.auth.principal.Person;
import ee.tuleva.onboarding.banking.BankAccounts;
import ee.tuleva.onboarding.banking.BankType;
import ee.tuleva.onboarding.banking.event.BankMessageEvents.ProcessBankMessagesRequested;
import ee.tuleva.onboarding.banking.message.BankingMessage;
import ee.tuleva.onboarding.banking.message.BankingMessageRepository;
import ee.tuleva.onboarding.comparisons.fundvalue.FundValue;
import ee.tuleva.onboarding.comparisons.fundvalue.persistence.FundValueRepository;
import ee.tuleva.onboarding.config.SharedIntegrationContext;
import ee.tuleva.onboarding.currency.Currency;
import ee.tuleva.onboarding.ledger.LedgerAccount;
import ee.tuleva.onboarding.ledger.LedgerEntry;
import ee.tuleva.onboarding.ledger.LedgerParty;
import ee.tuleva.onboarding.ledger.LedgerService;
import ee.tuleva.onboarding.ledger.SavingsFundLedger;
import ee.tuleva.onboarding.party.ParentChildLink;
import ee.tuleva.onboarding.party.ParentChildLinkRepository;
import ee.tuleva.onboarding.party.PartyId;
import ee.tuleva.onboarding.savings.SavingFundPayment;
import ee.tuleva.onboarding.savings.SavingsFundConfiguration;
import ee.tuleva.onboarding.savings.fund.issuing.FundAccountPaymentJob;
import ee.tuleva.onboarding.savings.fund.issuing.IssuingJob;
import ee.tuleva.onboarding.time.ClockHolder;
import ee.tuleva.onboarding.user.User;
import ee.tuleva.onboarding.user.UserRepository;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.HashSet;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.transaction.AfterTransaction;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.json.JsonMapper;

@SpringBootTest
@SharedIntegrationContext
@MockitoBean(types = PepAndSanctionCheckService.class)
@Transactional
class SavingsFundPaymentIntegrationTest {

  @Autowired private SavingFundPaymentRepository paymentRepository;
  @Autowired private BankingMessageRepository bankingMessageRepository;
  @Autowired private ApplicationEventPublisher eventPublisher;
  @Autowired private PaymentVerificationJob paymentVerificationJob;
  @Autowired private SavingsFundReservationJob savingsFundReservationJob;
  @Autowired private IssuingJob issuingJob;
  @Autowired private FundAccountPaymentJob fundAccountPaymentJob;
  @Autowired private UserRepository userRepository;
  @Autowired private LedgerService ledgerService;
  @Autowired private SavingsFundOnboardingRepository savingsFundOnboardingRepository;
  @Autowired private BankAccounts bankAccounts;
  @Autowired private FundValueRepository fundValueRepository;
  @Autowired private SavingsFundConfiguration savingsFundConfiguration;
  @Autowired private JdbcClient jdbcClient;
  @Autowired private SavingsFundLedger savingsFundLedger;
  @Autowired private UnattributedPaymentAttributionService attributionService;
  @Autowired private ParentChildLinkRepository parentChildLinkRepository;

  @Autowired private PepAndSanctionCheckService pepAndSanctionCheckService;

  private static final JsonMapper JSON = JsonMapper.builder().build();

  // Monday 2025-09-29 17:00 EET (15:00 UTC) - after 16:00 cutoff
  private static final Instant NOW = Instant.parse("2025-09-29T15:00:00Z");

  private User testUser;

  // Tests share one database with other Gradle forks, so every assertion is scoped to the payments
  // this test itself created
  private final Set<UUID> ownedPaymentIds = new HashSet<>();

  @BeforeEach
  void setUp() {
    ClockHolder.setClock(Clock.fixed(NOW, ZoneId.of("UTC")));
    given(pepAndSanctionCheckService.match(any(Person.class), anySet()))
        .willReturn(new MatchResponse(JSON.createArrayNode(), JSON.createObjectNode(), Set.of()));

    // Create user and complete savings fund onboarding
    testUser =
        userRepository.save(
            User.builder()
                .firstName("Jüri")
                .lastName("Tamm")
                .personalCode("39910273027")
                .email("juri.tamm@example.com")
                .phoneNumber("+372 5555 5555")
                .build());

    // Mark user as onboarded to savings fund
    savingsFundOnboardingRepository.saveOnboardingStatus(
        testUser.getPersonalCode(), PERSON, COMPLETED, KYC_CHECK);

    // Delete any existing NAV values for savings fund to ensure test isolation
    jdbcClient
        .sql("DELETE FROM index_values WHERE key = :isin")
        .param("isin", savingsFundConfiguration.getIsin())
        .update();

    // Insert NAV for savings fund (NAV = 1.0 for easy calculation in tests)
    // NAV date must be the previous working day (Friday 2025-09-26 for Monday 2025-09-29)
    fundValueRepository.save(
        new FundValue(
            savingsFundConfiguration.getIsin(),
            LocalDate.of(2025, 9, 26),
            BigDecimal.ONE,
            "MANUAL",
            NOW));
  }

  @AfterEach
  void tearDown() {
    ClockHolder.setDefaultClock();
  }

  @AfterTransaction
  void deleteTheOutgoingPaymentsRecordedInTheirOwnTransactions() {
    jdbcClient.sql("DELETE FROM outgoing_payment").update();
  }

  @Test
  @DisplayName("End-to-end happy path: XML → RECEIVED → VERIFIED → RESERVED → ISSUED → PROCESSED")
  void endToEndHappyPath() {
    // Given - XML message with payment from 3 working days ago
    var xml = createHappyPathXml();
    persistXmlMessage(xml, NOW);

    // Step 1: Process XML message → Payment should be RECEIVED
    eventPublisher.publishEvent(new ProcessBankMessagesRequested());

    // Build expected payment
    var expectedPayment =
        SavingFundPayment.builder()
            .amount(new BigDecimal("100.50"))
            .currency(Currency.EUR)
            .status(RECEIVED)
            .remitterName("Jüri Tamm")
            .remitterIdCode("39910273027")
            .remitterIban("EE157700771001802057")
            .beneficiaryIban("EE442200221092874625")
            .description("Test payment 39910273027")
            .externalId("2025092412345-1")
            .build();

    var payment = paymentRepository.findByExternalId("2025092412345-1").orElseThrow();

    assertThat(payment)
        .usingRecursiveComparison()
        .comparingOnlyFields(
            "amount",
            "currency",
            "status",
            "remitterName",
            "remitterIdCode",
            "remitterIban",
            "beneficiaryIban",
            "description",
            "externalId")
        .isEqualTo(expectedPayment);

    assertThat(payment.getPartyId()).as("Payment should not be attached to any party yet").isNull();
    var paymentId = payment.getId();
    ownedPaymentIds.add(paymentId);

    // Step 2: Run verification job → Payment should be VERIFIED and attached to user
    paymentVerificationJob.runJob();

    payment = paymentRepository.findById(paymentId).orElseThrow();
    assertThat(payment.getStatus()).isEqualTo(VERIFIED);
    assertThat(payment.getPartyId()).isEqualTo(new PartyId(PERSON, testUser.getPersonalCode()));

    // Assert ledger: user cash liability increased, incoming payments clearing increased
    var paymentAmount = new BigDecimal("100.50");
    assertThat(scopedBalance(getUserCashAccount())).isEqualByComparingTo(paymentAmount.negate());
    assertThat(scopedBalance(getIncomingPaymentsClearingAccount()))
        .isEqualByComparingTo(paymentAmount);

    // Step 3: Run reservation job → Payment should be RESERVED
    savingsFundReservationJob.runJob();

    payment = paymentRepository.findById(paymentId).orElseThrow();
    assertThat(payment.getStatus()).isEqualTo(RESERVED);

    // Assert ledger: cash moved to cash_reserved
    assertThat(scopedBalance(getUserCashAccount())).isEqualByComparingTo(ZERO);
    assertThat(scopedBalance(getUserCashReservedAccount()))
        .isEqualByComparingTo(paymentAmount.negate());
    assertThat(scopedBalance(getIncomingPaymentsClearingAccount()))
        .isEqualByComparingTo(paymentAmount);

    // Step 4: Run issuing job → Payment should be ISSUED
    issuingJob.runJob();

    payment = paymentRepository.findById(paymentId).orElseThrow();
    assertThat(payment.getStatus()).isEqualTo(ISSUED);

    // Assert ledger: fund units issued from reserved cash
    var fundUnits = new BigDecimal("100.50000"); // NAV = 1.0, so units = amount
    assertThat(scopedBalance(getUserCashAccount())).isEqualByComparingTo(ZERO);
    assertThat(scopedBalance(getUserCashReservedAccount())).isEqualByComparingTo(ZERO);
    assertThat(scopedBalance(getUserUnitsAccount())).isEqualByComparingTo(fundUnits.negate());
    assertThat(scopedBalance(getUserSubscriptionsAccount()))
        .isEqualByComparingTo(paymentAmount.negate());
    assertThat(scopedBalance(getFundUnitsOutstandingAccount())).isEqualByComparingTo(fundUnits);
    assertThat(scopedBalance(getIncomingPaymentsClearingAccount()))
        .isEqualByComparingTo(paymentAmount);

    // Step 5: Run fund account payment job → Payment should be PROCESSED
    fundAccountPaymentJob.runJob();

    payment = paymentRepository.findById(paymentId).orElseThrow();
    assertThat(payment.getStatus()).isEqualTo(PROCESSED);

    var investmentIban = bankAccounts.getIban(TKF100, FUND_INVESTMENT_EUR);

    var outgoingToInvestmentXml =
        createOutgoingToInvestmentAccountXml(investmentIban, paymentAmount);
    persistXmlMessage(outgoingToInvestmentXml, NOW);
    eventPublisher.publishEvent(new ProcessBankMessagesRequested());

    // Verify outgoing payment was created and processed
    var outgoingPayment = paymentRepository.findByExternalId("2025092915000-1").orElseThrow();
    ownedPaymentIds.add(outgoingPayment.getId());
    assertThat(outgoingPayment.getAmount()).isEqualByComparingTo(paymentAmount.negate());
    assertThat(outgoingPayment.getStatus()).isEqualTo(PROCESSED);
    assertThat(outgoingPayment.getBeneficiaryIban()).isEqualTo(investmentIban);

    // Assert final ledger: funds transferred from INCOMING_PAYMENTS_CLEARING to
    // FUND_INVESTMENT_CASH_CLEARING
    assertThat(scopedBalance(getIncomingPaymentsClearingAccount())).isEqualByComparingTo(ZERO);
    assertThat(scopedBalance(getFundInvestmentCashClearingAccount()))
        .isEqualByComparingTo(paymentAmount);
  }

  @Test
  @DisplayName(
      "Manual attribution of an unattributed payment -> RESERVED -> ISSUED with a balanced ledger")
  void manualAttribution_endToEnd_issuesUnitsAndBalancesLedger() {
    var amount = new BigDecimal("100.50");
    var party = new PartyId(PERSON, testUser.getPersonalCode());
    var bookingDate = LocalDate.of(2025, 9, 24);

    // Given: an unattributed RETURNED payment (no identifiable code) parked as unreconciled,
    // received before the cutoff so the reservation/issuing jobs will process it
    var paymentId =
        paymentRepository.savePaymentData(
            SavingFundPayment.builder()
                .amount(amount)
                .description("Wise transfer, no isikukood")
                .remitterName("Wise")
                .remitterIdCode("")
                .remitterIban("BE48967056780227")
                .beneficiaryName("TULEVA TÄIENDAV KOGUMISFOND")
                .beneficiaryIdCode("14118923")
                .beneficiaryIban("EE442200221092874625")
                .externalId("attr-e2e-1")
                .receivedBefore(
                    bookingDate.atTime(9, 0).atZone(ZoneId.of("Europe/Tallinn")).toInstant())
                .build());
    ownedPaymentIds.add(paymentId);
    paymentRepository.changeStatus(paymentId, RECEIVED);
    paymentRepository.changeStatus(paymentId, TO_BE_RETURNED);
    paymentRepository.changeStatus(paymentId, RETURNED);
    savingsFundLedger.recordUnattributedPayment(amount, paymentId, bookingDate);

    assertThat(scopedBalance(getUnreconciledBankReceiptsAccount()))
        .isEqualByComparingTo(amount.negate());

    // When: ops attributes it to the member (outbound return cancelled in the bank)
    attributionService.attribute(paymentId, party, true);

    // Then: it looks like a freshly verified payment
    var payment = paymentRepository.findById(paymentId).orElseThrow();
    assertThat(payment.getStatus()).isEqualTo(VERIFIED);
    assertThat(payment.getPartyId()).isEqualTo(party);
    assertThat(scopedBalance(getUnreconciledBankReceiptsAccount())).isEqualByComparingTo(ZERO);
    assertThat(scopedBalance(getUserCashAccount())).isEqualByComparingTo(amount.negate());
    assertThat(scopedBalance(getIncomingPaymentsClearingAccount())).isEqualByComparingTo(amount);

    // Reservation job -> RESERVED
    savingsFundReservationJob.runJob();
    payment = paymentRepository.findById(paymentId).orElseThrow();
    assertThat(payment.getStatus()).isEqualTo(RESERVED);
    assertThat(scopedBalance(getUserCashAccount())).isEqualByComparingTo(ZERO);
    assertThat(scopedBalance(getUserCashReservedAccount())).isEqualByComparingTo(amount.negate());

    // Issuing job -> ISSUED, units issued at NAV 1.0
    issuingJob.runJob();
    payment = paymentRepository.findById(paymentId).orElseThrow();
    assertThat(payment.getStatus()).isEqualTo(ISSUED);

    var fundUnits = new BigDecimal("100.50000");
    assertThat(scopedBalance(getUserCashAccount())).isEqualByComparingTo(ZERO);
    assertThat(scopedBalance(getUserCashReservedAccount())).isEqualByComparingTo(ZERO);
    assertThat(scopedBalance(getUserUnitsAccount())).isEqualByComparingTo(fundUnits.negate());
    assertThat(scopedBalance(getUserSubscriptionsAccount())).isEqualByComparingTo(amount.negate());
    assertThat(scopedBalance(getFundUnitsOutstandingAccount())).isEqualByComparingTo(fundUnits);
    assertThat(scopedBalance(getIncomingPaymentsClearingAccount())).isEqualByComparingTo(amount);
  }

  // XML template with a single CREDIT transaction from 3 working days ago (Wed 2025-09-24)
  private String createHappyPathXml() {
    return "<?xml version=\"1.0\" encoding=\"UTF-8\"?> "
        + "<Document xmlns=\"urn:iso:std:iso:20022:tech:xsd:camt.052.001.02\"> "
        + "<BkToCstmrAcctRpt> "
        + "<GrpHdr> <MsgId>test</MsgId> <CreDtTm>2025-09-24T09:00:00</CreDtTm> </GrpHdr> "
        + "<Rpt> "
        + "<Id>test-1</Id> "
        + "<CreDtTm>2025-09-24T09:00:00</CreDtTm> "
        + "<FrToDt> "
        + "<FrDtTm>2025-09-24T00:00:00</FrDtTm> "
        + "<ToDtTm>2025-09-24T09:00:00</ToDtTm> "
        + "</FrToDt> "
        + "<Acct> "
        + "<Id> <IBAN>EE442200221092874625</IBAN> </Id> "
        + "<Ownr> <Nm>TULEVA FONDID AS</Nm> "
        + "<Id> <OrgId> <Othr> <Id>14118923</Id> </Othr> </OrgId> </Id> "
        + "</Ownr> "
        + "</Acct> "
        + "<Ntry> "
        + "<NtryRef>2025092412345-1</NtryRef>"
        + "<Amt Ccy=\"EUR\">100.50</Amt> "
        + "<CdtDbtInd>CRDT</CdtDbtInd> "
        + "<Sts>BOOK</Sts> "
        + "<BookgDt> <Dt>2025-09-24</Dt> </BookgDt> "
        + "<NtryDtls> <TxDtls> "
        + "<Refs> <AcctSvcrRef>2025092412345-1</AcctSvcrRef> </Refs> "
        + "<AmtDtls> <TxAmt> <Amt Ccy=\"EUR\">100.50</Amt> </TxAmt> </AmtDtls> "
        + "<RltdPties> "
        + "<Dbtr> <Nm>Jüri Tamm</Nm> "
        + "<Id> <PrvtId> <Othr> <Id>39910273027</Id> </Othr> </PrvtId> </Id> "
        + "</Dbtr> "
        + "<DbtrAcct> <Id> <IBAN>EE157700771001802057</IBAN> </Id> </DbtrAcct> "
        + "</RltdPties> "
        + "<RmtInf> <Ustrd>Test payment 39910273027</Ustrd> </RmtInf> "
        + "</TxDtls> </NtryDtls> "
        + "</Ntry> "
        + "</Rpt> "
        + "</BkToCstmrAcctRpt> "
        + "</Document>";
  }

  private String createOutgoingToInvestmentAccountXml(String investmentIban, BigDecimal amount) {
    return "<?xml version=\"1.0\" encoding=\"UTF-8\"?> "
        + "<Document xmlns=\"urn:iso:std:iso:20022:tech:xsd:camt.052.001.02\"> "
        + "<BkToCstmrAcctRpt> "
        + "<GrpHdr> <MsgId>test-outgoing</MsgId> <CreDtTm>2025-09-29T15:00:00</CreDtTm> </GrpHdr> "
        + "<Rpt> "
        + "<Id>test-outgoing-1</Id> "
        + "<CreDtTm>2025-09-29T15:00:00</CreDtTm> "
        + "<FrToDt> "
        + "<FrDtTm>2025-09-29T00:00:00</FrDtTm> "
        + "<ToDtTm>2025-09-29T15:00:00</ToDtTm> "
        + "</FrToDt> "
        + "<Acct> "
        + "<Id> <IBAN>EE442200221092874625</IBAN> </Id> "
        + "<Ownr> <Nm>TULEVA FONDID AS</Nm> "
        + "<Id> <OrgId> <Othr> <Id>14118923</Id> </Othr> </OrgId> </Id> "
        + "</Ownr> "
        + "</Acct> "
        + "<Ntry> "
        + "<NtryRef>2025092915000-1</NtryRef>"
        + "<Amt Ccy=\"EUR\">"
        + amount
        + "</Amt> "
        + "<CdtDbtInd>DBIT</CdtDbtInd> "
        + "<Sts>BOOK</Sts> "
        + "<BookgDt> <Dt>2025-09-29</Dt> </BookgDt> "
        + "<NtryDtls> <TxDtls> "
        + "<Refs> <AcctSvcrRef>2025092915000-1</AcctSvcrRef> </Refs> "
        + "<AmtDtls> <TxAmt> <Amt Ccy=\"EUR\">"
        + amount
        + "</Amt> </TxAmt> </AmtDtls> "
        + "<RltdPties> "
        + "<Cdtr> <Nm>Tuleva Fondid AS</Nm> </Cdtr> "
        + "<CdtrAcct> <Id> <IBAN>"
        + investmentIban
        + "</IBAN> </Id> </CdtrAcct> "
        + "</RltdPties> "
        + "<RmtInf> <Ustrd>Transfer to investment account</Ustrd> </RmtInf> "
        + "</TxDtls> </NtryDtls> "
        + "</Ntry> "
        + "</Rpt> "
        + "</BkToCstmrAcctRpt> "
        + "</Document>";
  }

  private void persistXmlMessage(String xml, Instant receivedAt) {
    var message =
        BankingMessage.builder()
            .bankType(BankType.SEB)
            .requestId("test-e2e")
            .trackingId("test-e2e")
            .rawResponse(xml)
            .timezone(SEB_GATEWAY_TIME_ZONE.getId())
            .receivedAt(receivedAt)
            .build();
    bankingMessageRepository.save(message);
  }

  // Ledger helper methods - following pattern from SavingsFundLedgerTest
  private LedgerAccount getUserCashAccount() {
    return ledgerService.getPartyAccount(
        testUser.getPersonalCode(), LedgerParty.PartyType.PERSON, CASH);
  }

  private LedgerAccount getCashAccount(String personalCode) {
    return ledgerService.getPartyAccount(personalCode, LedgerParty.PartyType.PERSON, CASH);
  }

  private LedgerAccount getUserCashReservedAccount() {
    return ledgerService.getPartyAccount(
        testUser.getPersonalCode(), LedgerParty.PartyType.PERSON, CASH_RESERVED);
  }

  private LedgerAccount getUserUnitsAccount() {
    return ledgerService.getPartyAccount(
        testUser.getPersonalCode(), LedgerParty.PartyType.PERSON, FUND_UNITS);
  }

  private LedgerAccount getUserSubscriptionsAccount() {
    return ledgerService.getPartyAccount(
        testUser.getPersonalCode(), LedgerParty.PartyType.PERSON, SUBSCRIPTIONS);
  }

  private LedgerAccount getIncomingPaymentsClearingAccount() {
    return ledgerService.getSystemAccount(INCOMING_PAYMENTS_CLEARING, TKF100);
  }

  private LedgerAccount getFundInvestmentCashClearingAccount() {
    return ledgerService.getSystemAccount(FUND_INVESTMENT_CASH_CLEARING, TKF100);
  }

  private LedgerAccount getFundUnitsOutstandingAccount() {
    return ledgerService.getSystemAccount(FUND_UNITS_OUTSTANDING, TKF100);
  }

  private LedgerAccount getUnreconciledBankReceiptsAccount() {
    return ledgerService.getSystemAccount(UNRECONCILED_BANK_RECEIPTS, TKF100);
  }

  // Balance of only the entries booked for this test's own payments
  private BigDecimal scopedBalance(LedgerAccount account) {
    return account.getEntries().stream()
        .filter(this::isOwnEntry)
        .map(LedgerEntry::getAmount)
        .reduce(ZERO, BigDecimal::add);
  }

  private boolean isOwnEntry(LedgerEntry entry) {
    return ownedPaymentIds.contains(entry.getTransaction().getExternalReference());
  }

  @Test
  void sanctionedUnitHoldersPayment_isFrozenAndNoUnitsAreIssued() {
    var hit = JSON.createObjectNode().put("id", "sanction-match").put("match", true);
    hit.set(
        "properties",
        JSON.createObjectNode().set("topics", JSON.createArrayNode().add("sanction")));
    given(pepAndSanctionCheckService.match(any(Person.class), anySet()))
        .willReturn(
            new MatchResponse(
                JSON.createArrayNode().add(hit), JSON.createObjectNode(), Set.of(SANCTIONED)));
    persistXmlMessage(
        createPaymentFromJuriTammXml(
            "test-sanctioned", "2025092909000-9", "Payment " + testUser.getPersonalCode()),
        NOW);
    eventPublisher.publishEvent(new ProcessBankMessagesRequested());
    var paymentId = paymentRepository.findByExternalId("2025092909000-9").orElseThrow().getId();
    ownedPaymentIds.add(paymentId);

    paymentVerificationJob.runJob();
    savingsFundReservationJob.runJob();
    issuingJob.runJob();

    var payment = paymentRepository.findById(paymentId).orElseThrow();
    assertThat(payment.getStatus()).isEqualTo(FROZEN);
    assertThat(payment.getPartyId()).isEqualTo(new PartyId(PERSON, testUser.getPersonalCode()));
    var paymentAmount = new BigDecimal("50.00");
    assertThat(scopedBalance(getUnreconciledBankReceiptsAccount()))
        .isEqualByComparingTo(paymentAmount.negate());
    assertThat(scopedBalance(getIncomingPaymentsClearingAccount()))
        .isEqualByComparingTo(paymentAmount);
    assertThat(scopedBalance(getUserCashAccount())).isEqualByComparingTo(ZERO);
    assertThat(scopedBalance(getUserUnitsAccount())).isEqualByComparingTo(ZERO);
  }

  @Test
  void sanctionedPayersPaymentThatWouldBeReturned_isFrozenWithoutAPartyInsteadOfReturned() {
    givenEveryScreeningHitsASanction();
    persistXmlMessage(
        createPaymentFromJuriTammXml(
            "test-sanctioned-payer", "2025092909000-10", "Payment for 48806046007"),
        NOW);
    eventPublisher.publishEvent(new ProcessBankMessagesRequested());
    var paymentId = paymentRepository.findByExternalId("2025092909000-10").orElseThrow().getId();
    ownedPaymentIds.add(paymentId);

    paymentVerificationJob.runJob();
    savingsFundReservationJob.runJob();
    issuingJob.runJob();

    var payment = paymentRepository.findById(paymentId).orElseThrow();
    assertThat(payment.getStatus()).isEqualTo(FROZEN);
    assertThat(payment.getPartyId()).isNull();
    assertThat(payment.getReturnReason()).isNull();
    var paymentAmount = new BigDecimal("50.00");
    assertThat(scopedBalance(getUnreconciledBankReceiptsAccount()))
        .isEqualByComparingTo(paymentAmount.negate());
    assertThat(scopedBalance(getIncomingPaymentsClearingAccount()))
        .isEqualByComparingTo(paymentAmount);
    assertThat(scopedBalance(getUserCashAccount())).isEqualByComparingTo(ZERO);
  }

  @Test
  void sanctionedPayerWithoutACode_isScreenedByNameAndFrozenInsteadOfReturned() {
    var hit = JSON.createObjectNode().put("id", "sanction-match").put("match", true);
    hit.set(
        "properties",
        JSON.createObjectNode().set("topics", JSON.createArrayNode().add("sanction")));
    given(pepAndSanctionCheckService.matchName("Peeter Meeter"))
        .willReturn(
            new MatchResponse(
                JSON.createArrayNode().add(hit), JSON.createObjectNode(), Set.of(SANCTIONED)));
    persistXmlMessage(
        createPaymentFromJuriTammXml(
                "test-sanctioned-payer-without-code", "2025092909000-11", "Payment for 48806046007")
            .replaceFirst(
                "<Nm>Jüri Tamm</Nm> <Id> <PrvtId>.*?</PrvtId> </Id> ", "<Nm>Peeter Meeter</Nm> "),
        NOW);
    eventPublisher.publishEvent(new ProcessBankMessagesRequested());
    var paymentId = paymentRepository.findByExternalId("2025092909000-11").orElseThrow().getId();
    ownedPaymentIds.add(paymentId);

    paymentVerificationJob.runJob();

    var payment = paymentRepository.findById(paymentId).orElseThrow();
    assertThat(payment.getRemitterIdCode()).isNull();
    assertThat(payment.getStatus()).isEqualTo(FROZEN);
    assertThat(payment.getPartyId()).isNull();
    assertThat(payment.getReturnReason()).isNull();
    assertThat(
            jdbcClient
                .sql("select payer_name_screening from saving_fund_payment where id = :id")
                .param("id", paymentId)
                .query(String.class)
                .single())
        .isEqualTo("SANCTION_HIT");
  }

  private void givenEveryScreeningHitsASanction() {
    var hit = JSON.createObjectNode().put("id", "sanction-match").put("match", true);
    hit.set(
        "properties",
        JSON.createObjectNode().set("topics", JSON.createArrayNode().add("sanction")));
    given(pepAndSanctionCheckService.match(any(Person.class), anySet()))
        .willReturn(
            new MatchResponse(
                JSON.createArrayNode().add(hit), JSON.createObjectNode(), Set.of(SANCTIONED)));
  }

  @Test
  void deferredReturnMatcher_createsBounceback_whenUnattributedPaymentExists() {
    var differentUser =
        userRepository.save(
            User.builder()
                .firstName("Maria")
                .lastName("Mets")
                .personalCode("48806046007")
                .email("maria.mets@example.com")
                .phoneNumber("+372 5555 6666")
                .build());

    savingsFundOnboardingRepository.saveOnboardingStatus(
        differentUser.getPersonalCode(), PERSON, COMPLETED, KYC_CHECK);

    // Step 1: Process incoming payment with mismatched personal code
    var xml = createUnverifiablePaymentXml();
    persistXmlMessage(xml, NOW);
    eventPublisher.publishEvent(new ProcessBankMessagesRequested());

    var payment = paymentRepository.findByExternalId("2025092909000-1").orElseThrow();
    var paymentId = payment.getId();
    ownedPaymentIds.add(paymentId);

    // Step 2: Verification → UNATTRIBUTED_PAYMENT + TO_BE_RETURNED
    paymentVerificationJob.runJob();

    payment = paymentRepository.findById(paymentId).orElseThrow();
    assertThat(payment.getStatus()).isEqualTo(TO_BE_RETURNED);

    // At this point, UNATTRIBUTED_PAYMENT ledger entry exists but no PAYMENT_BOUNCE_BACK
    var paymentAmount = new BigDecimal("50.00");
    assertThat(scopedBalance(getUnreconciledBankReceiptsAccount()))
        .isEqualByComparingTo(paymentAmount.negate());
    assertThat(scopedBalance(getIncomingPaymentsClearingAccount()))
        .isEqualByComparingTo(paymentAmount);

    // Step 3: Process return payment XML in a SEPARATE batch (deferred scenario)
    // The bounce back is booked against the original payment, so nothing new to own here
    var returnXml = createReturnPaymentXml(paymentId);
    persistXmlMessage(returnXml, NOW);
    eventPublisher.publishEvent(new ProcessBankMessagesRequested());

    // The DeferredReturnMatcher should fire and create PAYMENT_BOUNCE_BACK
    assertThat(scopedBalance(getUnreconciledBankReceiptsAccount())).isEqualByComparingTo(ZERO);
    assertThat(scopedBalance(getIncomingPaymentsClearingAccount())).isEqualByComparingTo(ZERO);
  }

  @Test
  @DisplayName(
      "DeferredReturnMatcher skips a manually attributed payment instead of clawing it back")
  void deferredReturnMatcher_skipsManuallyAttributedPayment() {
    var party = new PartyId(PERSON, testUser.getPersonalCode());

    // Step 1: incoming payment that fails automatic identification
    persistXmlMessage(createUnverifiablePaymentXml(), NOW);
    eventPublisher.publishEvent(new ProcessBankMessagesRequested());
    var paymentId = paymentRepository.findByExternalId("2025092909000-1").orElseThrow().getId();
    ownedPaymentIds.add(paymentId);

    // Step 2: verification parks it as unattributed and flags it for return
    paymentVerificationJob.runJob();
    assertThat(paymentRepository.findById(paymentId).orElseThrow().getStatus())
        .isEqualTo(TO_BE_RETURNED);

    // Step 3: ops manually attributes it to the member (outbound return cancelled in the bank)
    attributionService.attribute(paymentId, party, true);

    var paymentAmount = new BigDecimal("50.00");
    var payment = paymentRepository.findById(paymentId).orElseThrow();
    assertThat(payment.getStatus()).isEqualTo(VERIFIED);
    assertThat(payment.getPartyId()).isEqualTo(party);
    assertThat(scopedBalance(getUserCashAccount())).isEqualByComparingTo(paymentAmount.negate());
    assertThat(scopedBalance(getUnreconciledBankReceiptsAccount())).isEqualByComparingTo(ZERO);
    assertThat(scopedBalance(getIncomingPaymentsClearingAccount()))
        .isEqualByComparingTo(paymentAmount);

    // Step 4: the outbound return executes anyway and is matched in a later batch
    persistXmlMessage(createReturnPaymentXml(paymentId), NOW);
    eventPublisher.publishEvent(new ProcessBankMessagesRequested());

    // Then: the matcher skips it -- no bounce-back, no clawback, the member's credit is intact
    payment = paymentRepository.findById(paymentId).orElseThrow();
    assertThat(payment.getStatus()).isEqualTo(VERIFIED);
    assertThat(savingsFundLedger.hasLedgerEntry(paymentId, PAYMENT_BOUNCE_BACK)).isFalse();
    assertThat(savingsFundLedger.hasLedgerEntry(paymentId, PAYMENT_CANCELLED)).isFalse();
    assertThat(scopedBalance(getUserCashAccount())).isEqualByComparingTo(paymentAmount.negate());
    assertThat(scopedBalance(getUnreconciledBankReceiptsAccount())).isEqualByComparingTo(ZERO);
    assertThat(scopedBalance(getIncomingPaymentsClearingAccount()))
        .isEqualByComparingTo(paymentAmount);
  }

  @Test
  @DisplayName(
      "Unverified payment flow: XML → RECEIVED → TO_BE_RETURNED with bounce back ledger entries")
  void unverifiedPaymentWithBounceBack() {
    // Create a user with different personal code (for mismatch scenario)
    var differentUser =
        userRepository.save(
            User.builder()
                .firstName("Maria")
                .lastName("Mets")
                .personalCode("48806046007")
                .email("maria.mets@example.com")
                .phoneNumber("+372 5555 6666")
                .build());

    // Mark this user as onboarded to savings fund
    savingsFundOnboardingRepository.saveOnboardingStatus(
        differentUser.getPersonalCode(), PERSON, COMPLETED, KYC_CHECK);

    // Given - XML message with payment that cannot be verified (wrong personal code)
    var xml = createUnverifiablePaymentXml();
    persistXmlMessage(xml, NOW);

    // Step 1: Process XML message → Payment should be RECEIVED
    eventPublisher.publishEvent(new ProcessBankMessagesRequested());

    // Build expected payment
    var expectedPayment =
        SavingFundPayment.builder()
            .amount(new BigDecimal("50.00"))
            .currency(Currency.EUR)
            .status(RECEIVED)
            .remitterName("Jüri Tamm")
            .remitterIdCode("39910273027")
            .remitterIban("EE982200221234567890")
            .beneficiaryIban("EE442200221092874625")
            .description("Payment for 48806046007")
            .externalId("2025092909000-1")
            .build();

    var payment = paymentRepository.findByExternalId("2025092909000-1").orElseThrow();

    // Compare the actual fields we care about (ID and timestamps will be generated)
    assertThat(payment)
        .usingRecursiveComparison()
        .comparingOnlyFields(
            "amount",
            "currency",
            "status",
            "remitterName",
            "remitterIdCode",
            "remitterIban",
            "beneficiaryIban",
            "description",
            "externalId")
        .isEqualTo(expectedPayment);

    var paymentId = payment.getId();
    ownedPaymentIds.add(paymentId);

    // Step 2: Run verification job → Payment should be TO_BE_RETURNED
    paymentVerificationJob.runJob();

    payment = paymentRepository.findById(paymentId).orElseThrow();
    assertThat(payment.getStatus()).isEqualTo(TO_BE_RETURNED);
    assertThat(payment.getPartyId()).isNull(); // Not attached to any party
    assertThat(payment.getReturnReason())
        .isEqualTo("selgituses olev isikukood ei klapi maksja isikukoodiga");
    assertThat(payment.getThirdPartyDeposit()).isNull();

    // Assert ledger: payment recorded as unattributed
    var paymentAmount = new BigDecimal("50.00");
    assertThat(scopedBalance(getUnreconciledBankReceiptsAccount()))
        .isEqualByComparingTo(paymentAmount.negate());
    assertThat(scopedBalance(getIncomingPaymentsClearingAccount()))
        .isEqualByComparingTo(paymentAmount);

    // Step 3: Process outgoing return XML → Ledger should record bounce back
    var returnXml = createReturnPaymentXml(paymentId);
    persistXmlMessage(returnXml, NOW);
    eventPublisher.publishEvent(new ProcessBankMessagesRequested());

    // Verify return payment was created
    // The bounce back is booked against the original payment, so nothing new to own here
    var returnPayment = paymentRepository.findByExternalId("2025092914000-1").orElseThrow();
    assertThat(returnPayment.getAmount()).isEqualByComparingTo(paymentAmount.negate());
    assertThat(returnPayment.getStatus()).isEqualTo(PROCESSED);

    // Assert final ledger: bounce back recorded, clearing accounts balanced
    assertThat(scopedBalance(getUnreconciledBankReceiptsAccount())).isEqualByComparingTo(ZERO);
    assertThat(scopedBalance(getIncomingPaymentsClearingAccount())).isEqualByComparingTo(ZERO);
  }

  @Test
  @DisplayName(
      "A legal representative who has not cleared KYC can still fund the child: XML → RECEIVED → VERIFIED for the child")
  void paymentFromPendingRepresentativeIsVerifiedForTheChild() {
    var childCode = "61506150006";
    userRepository.save(
        User.builder()
            .firstName("Mari")
            .lastName("Tamm")
            .personalCode(childCode)
            .email("mari.tamm@example.com")
            .phoneNumber("+372 5555 7777")
            .build());
    savingsFundOnboardingRepository.saveOnboardingStatus(childCode, PERSON, COMPLETED, KYC_CHECK);
    parentChildLinkRepository.save(
        ParentChildLink.builder()
            .parentPersonalCode(testUser.getPersonalCode())
            .childPersonalCode(childCode)
            .relationshipType(LEGAL_REPRESENTATIVE)
            .validUntil(LocalDate.of(2033, 6, 15))
            .status(PENDING_KYC)
            .build());

    persistXmlMessage(createPaymentForChildXml(childCode), NOW);

    // Step 1: Process XML message → Payment should be RECEIVED
    eventPublisher.publishEvent(new ProcessBankMessagesRequested());

    var payment = paymentRepository.findByExternalId("2025092909000-2").orElseThrow();
    assertThat(payment.getStatus()).isEqualTo(RECEIVED);
    var paymentId = payment.getId();
    ownedPaymentIds.add(paymentId);

    // Step 2: Run verification job → Payment should be VERIFIED and attached to the child
    paymentVerificationJob.runJob();

    payment = paymentRepository.findById(paymentId).orElseThrow();
    assertThat(payment.getStatus()).isEqualTo(VERIFIED);
    assertThat(payment.getPartyId()).isEqualTo(new PartyId(PERSON, childCode));
    assertThat(payment.getReturnReason()).isNull();

    // Assert ledger: the cash liability lands on the child, not on the paying parent
    var paymentAmount = new BigDecimal("50.00");
    assertThat(scopedBalance(getCashAccount(childCode)))
        .isEqualByComparingTo(paymentAmount.negate());
    assertThat(scopedBalance(getUserCashAccount())).isEqualByComparingTo(ZERO);
    assertThat(scopedBalance(getIncomingPaymentsClearingAccount()))
        .isEqualByComparingTo(paymentAmount);
  }

  @Test
  void depositFromAnUnrelatedAdultIsVerifiedForTheMinorAndRecordedAsAThirdPartyDeposit() {
    var minorCode = "61506150006";
    userRepository.save(
        User.builder()
            .firstName("Mari")
            .lastName("Maasikas")
            .personalCode(minorCode)
            .email("mari.maasikas@example.com")
            .phoneNumber("+372 5555 8888")
            .build());
    savingsFundOnboardingRepository.saveOnboardingStatus(minorCode, PERSON, COMPLETED, KYC_CHECK);

    persistXmlMessage(
        createPaymentFromJuriTammXml("test-gift", "2025092909000-3", "Kingitus " + minorCode), NOW);

    // Step 1: Process XML message → Payment should be RECEIVED
    eventPublisher.publishEvent(new ProcessBankMessagesRequested());

    var payment = paymentRepository.findByExternalId("2025092909000-3").orElseThrow();
    assertThat(payment.getStatus()).isEqualTo(RECEIVED);
    assertThat(payment.getThirdPartyDeposit()).isNull();
    var paymentId = payment.getId();
    ownedPaymentIds.add(paymentId);

    // Step 2: Run verification job → VERIFIED for the minor, flagged as a third party deposit
    paymentVerificationJob.runJob();

    payment = paymentRepository.findById(paymentId).orElseThrow();
    assertThat(payment.getStatus()).isEqualTo(VERIFIED);
    assertThat(payment.getPartyId()).isEqualTo(new PartyId(PERSON, minorCode));
    assertThat(payment.getThirdPartyDeposit()).isTrue();
    assertThat(payment.getReturnReason()).isNull();

    // Assert ledger: the cash liability lands on the minor, not on the unrelated payer
    var paymentAmount = new BigDecimal("50.00");
    assertThat(savingsFundLedger.hasLedgerEntry(paymentId, PAYMENT_RECEIVED)).isTrue();
    assertThat(scopedBalance(getCashAccount(minorCode)))
        .isEqualByComparingTo(paymentAmount.negate());
    assertThat(scopedBalance(getUserCashAccount())).isEqualByComparingTo(ZERO);
    assertThat(scopedBalance(getIncomingPaymentsClearingAccount()))
        .isEqualByComparingTo(paymentAmount);
  }

  private String createPaymentForChildXml(String childCode) {
    return createPaymentFromJuriTammXml(
        "test-for-child", "2025092909000-2", "Payment for " + childCode);
  }

  private String createPaymentFromJuriTammXml(
      String messageId, String externalId, String description) {
    return "<?xml version=\"1.0\" encoding=\"UTF-8\"?> "
        + "<Document xmlns=\"urn:iso:std:iso:20022:tech:xsd:camt.052.001.02\"> "
        + "<BkToCstmrAcctRpt> "
        + "<GrpHdr> <MsgId>"
        + messageId
        + "</MsgId> <CreDtTm>2025-09-29T09:00:00</CreDtTm> </GrpHdr> "
        + "<Rpt> "
        + "<Id>"
        + messageId
        + "-1</Id> "
        + "<CreDtTm>2025-09-29T09:00:00</CreDtTm> "
        + "<FrToDt> "
        + "<FrDtTm>2025-09-29T00:00:00</FrDtTm> "
        + "<ToDtTm>2025-09-29T09:00:00</ToDtTm> "
        + "</FrToDt> "
        + "<Acct> "
        + "<Id> <IBAN>EE442200221092874625</IBAN> </Id> "
        + "<Ownr> <Nm>TULEVA FONDID AS</Nm> "
        + "<Id> <OrgId> <Othr> <Id>14118923</Id> </Othr> </OrgId> </Id> "
        + "</Ownr> "
        + "</Acct> "
        + "<Ntry> "
        + "<NtryRef>"
        + externalId
        + "</NtryRef>"
        + "<Amt Ccy=\"EUR\">50.00</Amt> "
        + "<CdtDbtInd>CRDT</CdtDbtInd> "
        + "<Sts>BOOK</Sts> "
        + "<BookgDt> <Dt>2025-09-29</Dt> </BookgDt> "
        + "<NtryDtls> <TxDtls> "
        + "<Refs> <AcctSvcrRef>"
        + externalId
        + "</AcctSvcrRef> </Refs> "
        + "<AmtDtls> <TxAmt> <Amt Ccy=\"EUR\">50.00</Amt> </TxAmt> </AmtDtls> "
        + "<RltdPties> "
        + "<Dbtr> <Nm>Jüri Tamm</Nm> "
        + "<Id> <PrvtId> <Othr> <Id>39910273027</Id> </Othr> </PrvtId> </Id> "
        + "</Dbtr> "
        + "<DbtrAcct> <Id> <IBAN>EE982200221234567890</IBAN> </Id> </DbtrAcct> "
        + "</RltdPties> "
        + "<RmtInf> <Ustrd>"
        + description
        + "</Ustrd> </RmtInf> "
        + "</TxDtls> </NtryDtls> "
        + "</Ntry> "
        + "</Rpt> "
        + "</BkToCstmrAcctRpt> "
        + "</Document>";
  }

  private String createUnverifiablePaymentXml() {
    return "<?xml version=\"1.0\" encoding=\"UTF-8\"?> "
        + "<Document xmlns=\"urn:iso:std:iso:20022:tech:xsd:camt.052.001.02\"> "
        + "<BkToCstmrAcctRpt> "
        + "<GrpHdr> <MsgId>test-unverifiable</MsgId> <CreDtTm>2025-09-29T09:00:00</CreDtTm> </GrpHdr> "
        + "<Rpt> "
        + "<Id>test-unverifiable-1</Id> "
        + "<CreDtTm>2025-09-29T09:00:00</CreDtTm> "
        + "<FrToDt> "
        + "<FrDtTm>2025-09-29T00:00:00</FrDtTm> "
        + "<ToDtTm>2025-09-29T09:00:00</ToDtTm> "
        + "</FrToDt> "
        + "<Acct> "
        + "<Id> <IBAN>EE442200221092874625</IBAN> </Id> "
        + "<Ownr> <Nm>TULEVA FONDID AS</Nm> "
        + "<Id> <OrgId> <Othr> <Id>14118923</Id> </Othr> </OrgId> </Id> "
        + "</Ownr> "
        + "</Acct> "
        + "<Ntry> "
        + "<NtryRef>2025092909000-1</NtryRef>"
        + "<Amt Ccy=\"EUR\">50.00</Amt> "
        + "<CdtDbtInd>CRDT</CdtDbtInd> "
        + "<Sts>BOOK</Sts> "
        + "<BookgDt> <Dt>2025-09-29</Dt> </BookgDt> "
        + "<NtryDtls> <TxDtls> "
        + "<Refs> <AcctSvcrRef>2025092909000-1</AcctSvcrRef> </Refs> "
        + "<AmtDtls> <TxAmt> <Amt Ccy=\"EUR\">50.00</Amt> </TxAmt> </AmtDtls> "
        + "<RltdPties> "
        + "<Dbtr> <Nm>Jüri Tamm</Nm> "
        + "<Id> <PrvtId> <Othr> <Id>39910273027</Id> </Othr> </PrvtId> </Id> "
        + "</Dbtr> "
        + "<DbtrAcct> <Id> <IBAN>EE982200221234567890</IBAN> </Id> </DbtrAcct> "
        + "</RltdPties> "
        + "<RmtInf> <Ustrd>Payment for 48806046007</Ustrd> </RmtInf> "
        + "</TxDtls> </NtryDtls> "
        + "</Ntry> "
        + "</Rpt> "
        + "</BkToCstmrAcctRpt> "
        + "</Document>";
  }

  private String createReturnPaymentXml(UUID originalPaymentId) {
    var endToEndId = originalPaymentId.toString().replace("-", "");
    return "<?xml version=\"1.0\" encoding=\"UTF-8\"?> "
        + "<Document xmlns=\"urn:iso:std:iso:20022:tech:xsd:camt.052.001.02\"> "
        + "<BkToCstmrAcctRpt> "
        + "<GrpHdr> <MsgId>test-return</MsgId> <CreDtTm>2025-09-29T14:00:00</CreDtTm> </GrpHdr> "
        + "<Rpt> "
        + "<Id>test-return-1</Id> "
        + "<CreDtTm>2025-09-29T14:00:00</CreDtTm> "
        + "<FrToDt> "
        + "<FrDtTm>2025-09-29T00:00:00</FrDtTm> "
        + "<ToDtTm>2025-09-29T14:00:00</ToDtTm> "
        + "</FrToDt> "
        + "<Acct> "
        + "<Id> <IBAN>EE442200221092874625</IBAN> </Id> "
        + "<Ownr> <Nm>TULEVA FONDID AS</Nm> "
        + "<Id> <OrgId> <Othr> <Id>14118923</Id> </Othr> </OrgId> </Id> "
        + "</Ownr> "
        + "</Acct> "
        + "<Ntry> "
        + "<NtryRef>2025092914000-1</NtryRef>"
        + "<Amt Ccy=\"EUR\">50.00</Amt> "
        + "<CdtDbtInd>DBIT</CdtDbtInd> "
        + "<Sts>BOOK</Sts> "
        + "<BookgDt> <Dt>2025-09-29</Dt> </BookgDt> "
        + "<NtryDtls> <TxDtls> "
        + "<Refs> <AcctSvcrRef>2025092914000-1</AcctSvcrRef> <EndToEndId>"
        + endToEndId
        + "</EndToEndId> </Refs> "
        + "<AmtDtls> <TxAmt> <Amt Ccy=\"EUR\">50.00</Amt> </TxAmt> </AmtDtls> "
        + "<RltdPties> "
        + "<Cdtr> <Nm>Jüri Tamm</Nm> </Cdtr> "
        + "<CdtrAcct> <Id> <IBAN>EE982200221234567890</IBAN> </Id> </CdtrAcct> "
        + "</RltdPties> "
        + "<RmtInf> <Ustrd>Tagastus: selgituses olev isikukood ei klapi maksja isikukoodiga</Ustrd> </RmtInf> "
        + "</TxDtls> </NtryDtls> "
        + "</Ntry> "
        + "</Rpt> "
        + "</BkToCstmrAcctRpt> "
        + "</Document>";
  }
}
