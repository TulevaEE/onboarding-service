package ee.tuleva.onboarding.banking.seb;

import static ee.tuleva.onboarding.auth.AuthenticatedPersonFixture.authenticatedPersonFromUser;
import static ee.tuleva.onboarding.auth.UserFixture.sampleUser;
import static ee.tuleva.onboarding.currency.Currency.EUR;
import static ee.tuleva.onboarding.party.PartyId.Type.PERSON;
import static ee.tuleva.onboarding.savings.SavingsFundOnboardingStatus.COMPLETED;
import static ee.tuleva.onboarding.savings.fund.OnboardingStatusChangeReason.*;
import static ee.tuleva.onboarding.savings.fund.redemption.RedemptionRequest.Status.RESERVED;
import static ee.tuleva.onboarding.savings.fund.redemption.RedemptionRequest.Status.VERIFIED;
import static java.math.BigDecimal.ONE;
import static java.math.RoundingMode.HALF_UP;
import static java.time.ZoneOffset.UTC;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ee.tuleva.onboarding.banking.payment.OutgoingPaymentRepository;
import ee.tuleva.onboarding.ledger.SavingsFundLedger;
import ee.tuleva.onboarding.party.PartyId;
import ee.tuleva.onboarding.savings.FundNavProvider;
import ee.tuleva.onboarding.savings.SavingFundPayment;
import ee.tuleva.onboarding.savings.SavingFundPayment.Status;
import ee.tuleva.onboarding.savings.fund.LedgerRefs;
import ee.tuleva.onboarding.savings.fund.SavingFundPaymentRepository;
import ee.tuleva.onboarding.savings.fund.SavingsFundOnboardingRepository;
import ee.tuleva.onboarding.savings.fund.redemption.RedemptionBatchJob;
import ee.tuleva.onboarding.savings.fund.redemption.RedemptionService;
import ee.tuleva.onboarding.savings.fund.redemption.RedemptionStatusService;
import ee.tuleva.onboarding.time.ClockHolder;
import ee.tuleva.onboarding.user.User;
import ee.tuleva.onboarding.user.UserRepository;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.transaction.AfterTransaction;

@SebIntegrationTest
class SebRedemptionIntegrationTest {

  private static final String SEB_DEPOSIT_IBAN = "EE001234567890123456";
  private static final Instant FRIDAY = Instant.parse("2025-09-26T14:00:00Z");
  private static final Instant TUESDAY = Instant.parse("2025-09-30T15:00:00Z");

  @Autowired RedemptionService redemptionService;
  @Autowired RedemptionStatusService redemptionStatusService;
  @Autowired RedemptionBatchJob redemptionBatchJob;
  @Autowired SavingsFundLedger savingsFundLedger;
  @Autowired SavingsFundOnboardingRepository savingsFundOnboardingRepository;
  @Autowired UserRepository userRepository;
  @Autowired SavingFundPaymentRepository savingFundPaymentRepository;
  @Autowired OutgoingPaymentRepository outgoingPaymentRepository;

  @MockitoBean SebGatewayClient sebGatewayClient;
  @MockitoBean FundNavProvider navProvider;

  User testUser;
  PartyId testParty;

  @BeforeEach
  void setUp() {
    ClockHolder.setClock(Clock.fixed(FRIDAY, UTC));
    when(navProvider.getDisplayNav(any())).thenReturn(ONE);
    when(navProvider.getVerifiedNavForIssuingAndRedeeming(any(), any())).thenReturn(ONE);

    testUser =
        userRepository.save(sampleUser().id(null).member(null).personalCode("39901019992").build());
    testParty = new PartyId(PERSON, testUser.getPersonalCode());
    savingsFundOnboardingRepository.saveOnboardingStatus(
        testUser.getPersonalCode(), PERSON, COMPLETED, KYC_CHECK);
    setupUserWithFundUnits(new BigDecimal("1000.00"), new BigDecimal("100.00000"));
    setupUserDepositIban(SEB_DEPOSIT_IBAN);
  }

  @AfterEach
  void tearDown() {
    ClockHolder.setDefaultClock();
  }

  @AfterTransaction
  void deleteTheOutgoingPaymentsRecordedInTheirOwnTransactions() {
    outgoingPaymentRepository.deleteAll();
  }

  @Test
  void redemptionBatchJob_withSebIban_callsSebGatewayClient() {
    var redemptionAmount = new BigDecimal("25.00");

    ClockHolder.setClock(Clock.fixed(FRIDAY, UTC));
    var request =
        redemptionService.createRedemptionRequest(
            authenticatedPersonFromUser(testUser).build(), redemptionAmount, EUR, SEB_DEPOSIT_IBAN);

    assertThat(request.getStatus()).isEqualTo(RESERVED);

    redemptionStatusService.changeStatus(request.getId(), VERIFIED);

    ClockHolder.setClock(Clock.fixed(TUESDAY, ZoneId.of("UTC")));
    redemptionBatchJob.runJob();

    verify(sebGatewayClient, times(2)).submitPaymentFile(anyString(), anyString(), anyString());
  }

  private void setupUserWithFundUnits(BigDecimal cashAmount, BigDecimal fundUnits) {
    var navPerUnit = cashAmount.divide(fundUnits, 5, HALF_UP);
    var paymentId = UUID.randomUUID();
    var testPartyRef = LedgerRefs.from(testParty);
    savingsFundLedger.recordPaymentReceived(testPartyRef, cashAmount, paymentId);
    savingsFundLedger.reservePaymentForSubscription(testPartyRef, cashAmount, paymentId);
    savingsFundLedger.issueFundUnitsFromReserved(
        testPartyRef, cashAmount, fundUnits, navPerUnit, LocalDate.parse("2025-03-10"), paymentId);
    savingsFundLedger.transferToFundAccount(cashAmount, paymentId);
  }

  private void setupUserDepositIban(String iban) {
    var payment =
        SavingFundPayment.builder()
            .externalId("TEST-" + UUID.randomUUID())
            .amount(new BigDecimal("100.00"))
            .currency(EUR)
            .description("Test deposit")
            .remitterIban(iban)
            .remitterIdCode(testUser.getPersonalCode())
            .remitterName(testUser.getFullName())
            .beneficiaryIban("EE362200221234567897")
            .beneficiaryIdCode("12345678")
            .beneficiaryName("Tuleva")
            .status(Status.PROCESSED)
            .build();

    var paymentId = savingFundPaymentRepository.savePaymentData(payment);
    savingFundPaymentRepository.attachParty(
        paymentId, new PartyId(PERSON, testUser.getPersonalCode()));
    savingFundPaymentRepository.changeStatus(paymentId, Status.RECEIVED);
    savingFundPaymentRepository.changeStatus(paymentId, Status.VERIFIED);
    savingFundPaymentRepository.changeStatus(paymentId, Status.RESERVED);
    savingFundPaymentRepository.changeStatus(paymentId, Status.ISSUED);
    savingFundPaymentRepository.changeStatus(paymentId, Status.PROCESSED);
  }
}
