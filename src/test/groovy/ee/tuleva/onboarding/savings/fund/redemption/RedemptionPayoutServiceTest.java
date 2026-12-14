package ee.tuleva.onboarding.savings.fund.redemption;

import static ee.tuleva.onboarding.auth.UserFixture.sampleUser;
import static ee.tuleva.onboarding.banking.BankAccountType.WITHDRAWAL_EUR;
import static ee.tuleva.onboarding.banking.check.payment.PaymentCheckType.PAYOUT_BLOCKED;
import static ee.tuleva.onboarding.banking.payment.OutgoingPaymentType.PAYOUT;
import static ee.tuleva.onboarding.party.PartyId.Type.PERSON;
import static ee.tuleva.onboarding.savings.fund.redemption.RedemptionHoldReason.PEP;
import static ee.tuleva.onboarding.savings.fund.redemption.RedemptionRequest.Status.*;
import static ee.tuleva.onboarding.savings.fund.redemption.RedemptionRequestFixture.redemptionRequestFixture;
import static ee.tuleva.onboarding.tulevafund.TulevaFund.TKF100;
import static java.time.ZoneOffset.UTC;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.willThrow;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

import ee.tuleva.onboarding.banking.BankAccounts;
import ee.tuleva.onboarding.banking.check.payment.PaymentCheckService;
import ee.tuleva.onboarding.banking.payment.EndToEndIdConverter;
import ee.tuleva.onboarding.banking.payment.PaymentRequest;
import ee.tuleva.onboarding.banking.payment.RequestPaymentEvent;
import ee.tuleva.onboarding.company.CompanyRepository;
import ee.tuleva.onboarding.party.PartyId;
import ee.tuleva.onboarding.savings.fund.SavingFundPaymentRepository;
import ee.tuleva.onboarding.user.UserRepository;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.util.NoSuchElementException;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.transaction.support.TransactionCallback;
import org.springframework.transaction.support.TransactionTemplate;

@ExtendWith(MockitoExtension.class)
class RedemptionPayoutServiceTest {

  private static final Instant NOW = Instant.parse("2025-01-15T15:00:00Z");
  private static final String CUSTOMER_IBAN = "EE123456789012345678";

  private static final UUID FUNDING_BATCH = UUID.fromString("33333333-3333-3333-3333-333333333333");

  @Mock private RedemptionRequestRepository redemptionRequestRepository;
  @Mock private RedemptionStatusService redemptionStatusService;
  @Mock private ApplicationEventPublisher eventPublisher;
  @Mock private BankAccounts bankAccounts;
  @Mock private SavingFundPaymentRepository savingFundPaymentRepository;
  @Mock private CompanyRepository companyRepository;
  @Mock private UserRepository userRepository;
  @Mock private RedemptionPayoutValidator payoutValidator;
  @Mock private PaymentCheckService paymentCheckService;
  @Mock private TransactionTemplate transactionTemplate;

  private RedemptionPayoutService service;

  @BeforeEach
  void setUp() {
    service =
        new RedemptionPayoutService(
            Clock.fixed(NOW, UTC),
            redemptionRequestRepository,
            redemptionStatusService,
            eventPublisher,
            bankAccounts,
            savingFundPaymentRepository,
            new EndToEndIdConverter(),
            companyRepository,
            userRepository,
            payoutValidator,
            paymentCheckService,
            transactionTemplate);
  }

  @Test
  void
      claimReleasedPayout_marksItRedeemedThenTrySendReleasedPayoutSendsItUnderTheBatchThatFundedIt() {
    var user = sampleUser().build();
    var party = new PartyId(PERSON, user.getPersonalCode());
    var requestId = UUID.fromString("2db696b5-00ee-4937-87b4-8192c675e4b5");
    var request = heldRequest(requestId, user.getId());
    given(redemptionRequestRepository.findById(requestId)).willReturn(Optional.of(request));
    given(bankAccounts.getIban(TKF100, WITHDRAWAL_EUR)).willReturn("withdrawal-IBAN");
    given(savingFundPaymentRepository.findRemitterNameByIban(party, CUSTOMER_IBAN))
        .willReturn(Optional.of("John Smith"));

    assertThat(service.claimReleasedPayout(request)).isTrue();
    assertThat(service.trySendReleasedPayout(request)).isTrue();

    var expectedPayment =
        PaymentRequest.tulevaPaymentBuilder("2db696b500ee493787b48192c675e4b5")
            .remitterIban("withdrawal-IBAN")
            .beneficiaryName("John Smith")
            .beneficiaryIban(CUSTOMER_IBAN)
            .amount(new BigDecimal("25.00"))
            .description("Fondi tagasivõtmine")
            .build();
    var inOrder = inOrder(redemptionStatusService, eventPublisher);
    inOrder.verify(redemptionStatusService).changeStatus(requestId, REDEEMED);
    inOrder
        .verify(eventPublisher)
        .publishEvent(new RequestPaymentEvent(expectedPayment, requestId, PAYOUT, FUNDING_BATCH));
    assertThat(request.getProcessedAt()).isEqualTo(NOW);
  }

  @Test
  void sendReleasedPayout_marksTheRequestFailedAndReportsItWhenTheBeneficiaryCannotBeResolved() {
    var user = sampleUser().build();
    var party = new PartyId(PERSON, user.getPersonalCode());
    var requestId = UUID.randomUUID();
    var request = heldRequest(requestId, user.getId());
    given(redemptionRequestRepository.findById(requestId)).willReturn(Optional.of(request));
    given(savingFundPaymentRepository.findRemitterNameByIban(party, CUSTOMER_IBAN))
        .willReturn(Optional.empty());
    given(userRepository.findByPersonalCode(user.getPersonalCode())).willReturn(Optional.empty());
    var claimed = service.claimHeldPayout(request);

    assertThatThrownBy(() -> service.sendReleasedPayout(claimed))
        .isInstanceOf(IllegalStateException.class);

    verify(eventPublisher, never()).publishEvent(any(RequestPaymentEvent.class));
    verify(redemptionStatusService).changeStatus(requestId, REDEEMED);
    verify(redemptionStatusService).changeStatus(requestId, FAILED);
    verify(redemptionRequestRepository)
        .markErrorReason(eq(requestId), contains("Beneficiary name not resolvable"));
  }

  @Test
  void trySendReleasedPayout_isFalseAndTheRequestFailedWhenThePayoutCannotBeSent() {
    var user = sampleUser().build();
    var party = new PartyId(PERSON, user.getPersonalCode());
    var requestId = UUID.randomUUID();
    var request = heldRequest(requestId, user.getId());
    given(redemptionRequestRepository.findById(requestId)).willReturn(Optional.of(request));
    given(savingFundPaymentRepository.findRemitterNameByIban(party, CUSTOMER_IBAN))
        .willReturn(Optional.empty());
    given(userRepository.findByPersonalCode(user.getPersonalCode())).willReturn(Optional.empty());

    assertThat(service.trySendReleasedPayout(request)).isFalse();

    verify(eventPublisher, never()).publishEvent(any(RequestPaymentEvent.class));
    verify(redemptionStatusService).changeStatus(requestId, FAILED);
  }

  @Test
  void claimReleasedPayout_claimsNothingForARequestWhosePayoutWasNotHeld() {
    var request =
        redemptionRequestFixture()
            .id(UUID.randomUUID())
            .status(VERIFIED)
            .cashAmount(new BigDecimal("25.00"))
            .build();

    assertThat(service.claimReleasedPayout(request)).isFalse();

    verify(redemptionStatusService, never()).changeStatus(any(), any());
  }

  @Test
  void claimReleasedPayout_claimsNothingWhenTheReleasedPayoutCannotBeClaimed() {
    var request =
        redemptionRequestFixture()
            .id(UUID.randomUUID())
            .status(PAYOUT_HELD)
            .holdReasons(Set.of(PEP))
            .holdReleasedAt(NOW)
            .build();

    assertThat(service.claimReleasedPayout(request)).isFalse();

    verify(redemptionStatusService, never()).changeStatus(any(), any());
  }

  @Test
  void claimReleasedPayout_claimsNothingAndRecordsTheStopWhenTheValidatorBlocksThePayout() {
    var requestId = UUID.randomUUID();
    var request = heldRequest(requestId, 1L);
    given(payoutValidator.findBlockingReason(request))
        .willReturn(Optional.of("Beneficiary IBAN no longer belongs to the party"));

    assertThat(service.claimReleasedPayout(request)).isFalse();

    verify(paymentCheckService)
        .recordStoppedPayment(
            PAYOUT_BLOCKED,
            requestId.toString(),
            "Beneficiary IBAN no longer belongs to the party");
    verify(redemptionStatusService, never()).changeStatus(any(), any());
  }

  @Test
  void claimReleasedPayout_letsAnUnexpectedFailureOfTheClaimThrough() {
    var requestId = UUID.randomUUID();
    var request = heldRequest(requestId, 1L);
    var failure = new IllegalStateException("status change failed");
    willThrow(failure).given(redemptionStatusService).changeStatus(requestId, REDEEMED);

    assertThatThrownBy(() -> service.claimReleasedPayout(request)).isSameAs(failure);
  }

  @Test
  void claimHeldPayout_rejectsRequestWhosePayoutIsNotHeld() {
    var requestId = UUID.randomUUID();
    var request =
        redemptionRequestFixture()
            .id(requestId)
            .status(VERIFIED)
            .cashAmount(new BigDecimal("25.00"))
            .build();

    assertThatThrownBy(() -> service.claimHeldPayout(request))
        .isInstanceOf(RedemptionPayoutRefusedException.class);

    verify(redemptionStatusService, never()).changeStatus(any(), any());
    verify(eventPublisher, never()).publishEvent(any());
  }

  @Test
  void claimHeldPayout_refusesAPayoutWhoseHoldIsStillInForce() {
    var requestId = UUID.randomUUID();
    var request = heldRequest(requestId, 1L);
    request.setHoldReleasedAt(null);

    assertThatThrownBy(() -> service.claimHeldPayout(request))
        .isInstanceOf(RedemptionPayoutRefusedException.class);

    verify(redemptionStatusService, never()).changeStatus(any(), any());
    verify(eventPublisher, never()).publishEvent(any());
  }

  @Test
  void claimHeldPayout_rejectsRequestThatWasNeverPriced() {
    var requestId = UUID.randomUUID();
    var request =
        redemptionRequestFixture()
            .id(requestId)
            .status(PAYOUT_HELD)
            .holdReasons(Set.of(PEP))
            .holdReleasedAt(NOW)
            .build();

    assertThatThrownBy(() -> service.claimHeldPayout(request))
        .isInstanceOf(RedemptionPayoutRefusedException.class)
        .hasMessage("Cannot pay out, not priced: id=" + requestId);

    verify(redemptionStatusService, never()).changeStatus(any(), any());
  }

  @Test
  void payOut_holdsThePayoutWhenAHoldLandedAfterTheBatchSelectedTheRequest() {
    runTransactionsInline();
    var requestId = UUID.randomUUID();
    var request =
        redemptionRequestFixture()
            .id(requestId)
            .status(VERIFIED)
            .customerIban(CUSTOMER_IBAN)
            .cashAmount(new BigDecimal("25.00"))
            .holdReasons(Set.of(PEP))
            .build();
    given(redemptionRequestRepository.findByIdForUpdate(requestId))
        .willReturn(Optional.of(request));

    assertThat(service.payOut(requestId, UUID.randomUUID()))
        .isEqualTo(RedemptionPayoutService.Outcome.HELD);

    verify(redemptionStatusService).changeStatus(requestId, PAYOUT_HELD);
    verify(redemptionStatusService, never()).changeStatus(requestId, REDEEMED);
    verify(eventPublisher, never()).publishEvent(any(RequestPaymentEvent.class));
  }

  @Test
  void payOut_reportsAFailureWhenTheRequestIsNotFound() {
    runTransactionsInline();
    var requestId = UUID.randomUUID();
    given(redemptionRequestRepository.findByIdForUpdate(requestId)).willReturn(Optional.empty());

    assertThat(service.payOut(requestId, UUID.randomUUID()))
        .isEqualTo(RedemptionPayoutService.Outcome.FAILED_TO_SEND);

    verify(redemptionRequestRepository)
        .markErrorReason(eq(requestId), contains(NoSuchElementException.class.getName()));
    verify(eventPublisher, never()).publishEvent(any(RequestPaymentEvent.class));
  }

  @Test
  void payOut_skipsARequestAnotherRunAlreadyClaimed() {
    runTransactionsInline();
    var requestId = UUID.randomUUID();
    var request =
        redemptionRequestFixture()
            .id(requestId)
            .status(REDEEMED)
            .cashAmount(new BigDecimal("25.00"))
            .build();
    given(redemptionRequestRepository.findByIdForUpdate(requestId))
        .willReturn(Optional.of(request));

    assertThat(service.payOut(requestId, UUID.randomUUID()))
        .isEqualTo(RedemptionPayoutService.Outcome.SKIPPED);

    verify(redemptionStatusService, never()).changeStatus(any(), any());
    verify(eventPublisher, never()).publishEvent(any(RequestPaymentEvent.class));
  }

  @Test
  void payOut_stopsThePaymentWhenTheBeneficiaryIbanNoLongerBelongsToTheParty() {
    runTransactionsInline();
    var requestId = UUID.randomUUID();
    var request =
        redemptionRequestFixture()
            .id(requestId)
            .status(VERIFIED)
            .customerIban(CUSTOMER_IBAN)
            .cashAmount(new BigDecimal("25.00"))
            .build();
    given(redemptionRequestRepository.findByIdForUpdate(requestId))
        .willReturn(Optional.of(request));
    given(redemptionRequestRepository.findById(requestId)).willReturn(Optional.of(request));
    given(payoutValidator.findBlockingReason(request))
        .willReturn(Optional.of("Beneficiary IBAN no longer belongs to the party"));

    assertThat(service.payOut(requestId, UUID.randomUUID()))
        .isEqualTo(RedemptionPayoutService.Outcome.FAILED_TO_SEND);

    verify(paymentCheckService)
        .recordStoppedPayment(
            PAYOUT_BLOCKED,
            requestId.toString(),
            "Beneficiary IBAN no longer belongs to the party");
    verify(eventPublisher, never()).publishEvent(any(RequestPaymentEvent.class));
    verify(redemptionStatusService, never()).changeStatus(requestId, REDEEMED);
  }

  private static RedemptionRequest heldRequest(UUID requestId, Long userId) {
    return redemptionRequestFixture()
        .id(requestId)
        .userId(userId)
        .status(PAYOUT_HELD)
        .customerIban(CUSTOMER_IBAN)
        .cashAmount(new BigDecimal("25.00"))
        .holdReasons(Set.of(PEP))
        .holdReleasedAt(NOW)
        .reviewedAt(NOW)
        .batchId(FUNDING_BATCH)
        .build();
  }

  private void runTransactionsInline() {
    doAnswer(
            invocation -> {
              TransactionCallback<?> callback = invocation.getArgument(0);
              return callback.doInTransaction(null);
            })
        .when(transactionTemplate)
        .execute(any());
  }
}
