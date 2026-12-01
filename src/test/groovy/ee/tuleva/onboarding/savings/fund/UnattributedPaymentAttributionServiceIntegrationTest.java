package ee.tuleva.onboarding.savings.fund;

import static ee.tuleva.onboarding.banking.BankAccountType.WITHDRAWAL_EUR;
import static ee.tuleva.onboarding.banking.payment.OutgoingPaymentStatus.EXECUTED;
import static ee.tuleva.onboarding.banking.payment.OutgoingPaymentType.RETURN;
import static ee.tuleva.onboarding.ledger.LedgerParty.PartyType.PERSON;
import static ee.tuleva.onboarding.ledger.SystemAccount.INCOMING_PAYMENTS_CLEARING;
import static ee.tuleva.onboarding.ledger.SystemAccount.UNRECONCILED_BANK_RECEIPTS;
import static ee.tuleva.onboarding.ledger.UserAccount.CASH;
import static ee.tuleva.onboarding.savings.SavingFundPayment.Status.RECEIVED;
import static ee.tuleva.onboarding.savings.SavingFundPayment.Status.RETURNED;
import static ee.tuleva.onboarding.savings.SavingFundPayment.Status.TO_BE_RETURNED;
import static ee.tuleva.onboarding.savings.SavingFundPayment.Status.VERIFIED;
import static ee.tuleva.onboarding.savings.SavingsFundOnboardingStatus.COMPLETED;
import static ee.tuleva.onboarding.savings.fund.OnboardingStatusChangeReason.*;
import static ee.tuleva.onboarding.tulevafund.TulevaFund.TKF100;
import static java.math.BigDecimal.ZERO;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ee.tuleva.onboarding.banking.BankAccounts;
import ee.tuleva.onboarding.banking.payment.EndToEndIdConverter;
import ee.tuleva.onboarding.banking.payment.OutgoingPayment;
import ee.tuleva.onboarding.banking.payment.OutgoingPaymentRepository;
import ee.tuleva.onboarding.config.SharedIntegrationContext;
import ee.tuleva.onboarding.ledger.LedgerAccount;
import ee.tuleva.onboarding.ledger.LedgerService;
import ee.tuleva.onboarding.ledger.SavingsFundLedger;
import ee.tuleva.onboarding.party.PartyId;
import ee.tuleva.onboarding.savings.SavingFundPayment;
import ee.tuleva.onboarding.user.User;
import ee.tuleva.onboarding.user.UserRepository;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.transaction.annotation.Transactional;

@SpringBootTest
@SharedIntegrationContext
@Transactional
class UnattributedPaymentAttributionServiceIntegrationTest {

  @Autowired UnattributedPaymentAttributionService attributionService;
  @Autowired SavingFundPaymentRepository paymentRepository;
  @Autowired SavingsFundLedger savingsFundLedger;
  @Autowired LedgerService ledgerService;
  @Autowired UserRepository userRepository;
  @Autowired SavingsFundOnboardingRepository onboardingRepository;
  @Autowired OutgoingPaymentRepository outgoingPaymentRepository;
  @Autowired EndToEndIdConverter endToEndIdConverter;
  @Autowired BankAccounts bankAccounts;

  private static final String PERSONAL_CODE = "48806046007";
  private static final BigDecimal AMOUNT = new BigDecimal("1000.00");

  @Test
  void attribute_clearsParkingCreditsPartyAndVerifiesPayment() {
    var party = onboardedParty();
    var paymentId = createReturnedUnattributedPayment();

    var result = attributionService.attribute(paymentId, party, true);

    assertThat(result.getStatus()).isEqualTo(VERIFIED);
    assertThat(result.getPartyId()).isEqualTo(party);

    assertThat(unreconciledAccount().getBalance()).isEqualByComparingTo(ZERO);
    assertThat(incomingPaymentsAccount().getBalance()).isEqualByComparingTo(AMOUNT);
    assertThat(userCashAccount().getBalance()).isEqualByComparingTo(AMOUNT.negate());
  }

  @Test
  void attribute_rejectsAPaymentThatLandedOnThePayoutAccount() {
    var party = onboardedParty();
    var paymentId =
        createUnattributedPaymentAwaitingReturn(bankAccounts.getIban(TKF100, WITHDRAWAL_EUR));

    assertThatThrownBy(() -> attributionService.attribute(paymentId, party, true))
        .isInstanceOf(IllegalStateException.class);

    assertThat(userCashAccount().getBalance()).isEqualByComparingTo(ZERO);
    assertThat(paymentRepository.findById(paymentId).orElseThrow().getStatus())
        .isEqualTo(TO_BE_RETURNED);
  }

  @Test
  void attribute_rejectsPartyWithoutCompletedOnboarding() {
    var party = new PartyId(PartyId.Type.PERSON, PERSONAL_CODE);
    var paymentId = createReturnedUnattributedPayment();

    assertThatThrownBy(() -> attributionService.attribute(paymentId, party, true))
        .isInstanceOf(IllegalStateException.class);

    assertThat(unreconciledAccount().getBalance()).isEqualByComparingTo(AMOUNT.negate());
    assertThat(paymentRepository.findById(paymentId).orElseThrow().getStatus()).isEqualTo(RETURNED);
  }

  @Test
  void attribute_rejectsAlreadyBouncedBackPayment() {
    var party = onboardedParty();
    var paymentId = createReturnedUnattributedPayment();
    savingsFundLedger.bounceBackUnattributedPayment(AMOUNT, paymentId);

    assertThatThrownBy(() -> attributionService.attribute(paymentId, party, true))
        .isInstanceOf(IllegalStateException.class);

    assertThat(unreconciledAccount().getBalance()).isEqualByComparingTo(ZERO);
    assertThat(userCashAccount().getBalance()).isEqualByComparingTo(ZERO);
  }

  @Test
  void attribute_rejectsReturnedPaymentWhenOutboundReturnNotConfirmedCancelled() {
    var party = onboardedParty();
    var paymentId = createReturnedUnattributedPayment();

    assertThatThrownBy(() -> attributionService.attribute(paymentId, party, false))
        .isInstanceOf(IllegalStateException.class);

    assertThat(unreconciledAccount().getBalance()).isEqualByComparingTo(AMOUNT.negate());
    assertThat(paymentRepository.findById(paymentId).orElseThrow().getStatus()).isEqualTo(RETURNED);
  }

  @Test
  void attribute_rejectsReturnedPaymentWhoseReturnTheBankAlreadyExecuted() {
    var party = onboardedParty();
    var paymentId = createReturnedUnattributedPayment();
    recordExecutedReturnOrder(paymentId);

    assertThatThrownBy(() -> attributionService.attribute(paymentId, party, true))
        .isInstanceOf(IllegalStateException.class);

    assertThat(unreconciledAccount().getBalance()).isEqualByComparingTo(AMOUNT.negate());
    assertThat(paymentRepository.findById(paymentId).orElseThrow().getStatus()).isEqualTo(RETURNED);
  }

  @Test
  void attribute_rejectsPaymentAwaitingReturnWhoseReturnTheBankAlreadyExecuted() {
    var party = onboardedParty();
    var paymentId = createUnattributedPaymentAwaitingReturn();
    recordExecutedReturnOrder(paymentId);

    assertThatThrownBy(() -> attributionService.attribute(paymentId, party, true))
        .isInstanceOf(IllegalStateException.class);

    assertThat(unreconciledAccount().getBalance()).isEqualByComparingTo(AMOUNT.negate());
    assertThat(paymentRepository.findById(paymentId).orElseThrow().getStatus())
        .isEqualTo(TO_BE_RETURNED);
  }

  @Test
  void attribute_allowsPaymentAwaitingReturnWithNoReturnOrderRecorded() {
    var party = onboardedParty();
    var paymentId = createUnattributedPaymentAwaitingReturn();

    var result = attributionService.attribute(paymentId, party, false);

    assertThat(result.getStatus()).isEqualTo(VERIFIED);
    assertThat(result.getPartyId()).isEqualTo(party);
    assertThat(unreconciledAccount().getBalance()).isEqualByComparingTo(ZERO);
  }

  private PartyId onboardedParty() {
    userRepository.save(
        User.builder().firstName("Annika").lastName("Tamm").personalCode(PERSONAL_CODE).build());
    onboardingRepository.saveOnboardingStatus(
        PERSONAL_CODE, PartyId.Type.PERSON, COMPLETED, KYC_CHECK);
    return new PartyId(PartyId.Type.PERSON, PERSONAL_CODE);
  }

  private UUID createReturnedUnattributedPayment() {
    var paymentId = createUnattributedPaymentAwaitingReturn();
    paymentRepository.changeStatus(paymentId, RETURNED);
    return paymentId;
  }

  private UUID createUnattributedPaymentAwaitingReturn() {
    return createUnattributedPaymentAwaitingReturn("EE861010220306591229");
  }

  private UUID createUnattributedPaymentAwaitingReturn(String receivingIban) {
    var paymentId =
        paymentRepository.savePaymentData(
            SavingFundPayment.builder()
                .amount(AMOUNT)
                .description("Wise bounce")
                .remitterName("Wise")
                .remitterIdCode("")
                .remitterIban("EE442200221092874625")
                .beneficiaryName("TULEVA TÄIENDAV KOGUMISFOND")
                .beneficiaryIdCode("1162")
                .beneficiaryIban(receivingIban)
                .externalId("RMI-test-" + UUID.randomUUID())
                .receivedBefore(Instant.parse("2026-06-12T13:35:00Z"))
                .build());
    paymentRepository.changeStatus(paymentId, RECEIVED);
    paymentRepository.changeStatus(paymentId, TO_BE_RETURNED);
    savingsFundLedger.recordUnattributedPayment(AMOUNT, paymentId);
    return paymentId;
  }

  private void recordExecutedReturnOrder(UUID paymentId) {
    outgoingPaymentRepository.save(
        OutgoingPayment.builder()
            .endToEndId(endToEndIdConverter.toEndToEndId(paymentId))
            .paymentType(RETURN)
            .sourceId(paymentId)
            .remitterIban("EE861010220306591229")
            .beneficiaryIban("EE442200221092874625")
            .amount(AMOUNT)
            .currency("EUR")
            .bodyHash("hash")
            .status(EXECUTED)
            .attemptedAt(Instant.parse("2026-06-13T09:00:00Z"))
            .build());
  }

  private LedgerAccount unreconciledAccount() {
    return ledgerService.getSystemAccount(UNRECONCILED_BANK_RECEIPTS, TKF100);
  }

  private LedgerAccount incomingPaymentsAccount() {
    return ledgerService.getSystemAccount(INCOMING_PAYMENTS_CLEARING, TKF100);
  }

  private LedgerAccount userCashAccount() {
    return ledgerService.getPartyAccount(PERSONAL_CODE, PERSON, CASH);
  }
}
