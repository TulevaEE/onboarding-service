package ee.tuleva.onboarding.savings.fund.redemption;

import static ee.tuleva.onboarding.auth.UserFixture.sampleUser;
import static ee.tuleva.onboarding.banking.BankAccountType.FUND_INVESTMENT_EUR;
import static ee.tuleva.onboarding.banking.BankAccountType.WITHDRAWAL_EUR;
import static ee.tuleva.onboarding.banking.check.payment.PaymentCheckType.PAYOUT_BLOCKED;
import static ee.tuleva.onboarding.banking.payment.OutgoingPaymentType.PAYOUT;
import static ee.tuleva.onboarding.banking.payment.OutgoingPaymentType.REDEMPTION_TRANSFER;
import static ee.tuleva.onboarding.savings.fund.redemption.RedemptionHoldReason.PEP;
import static ee.tuleva.onboarding.savings.fund.redemption.RedemptionRequest.Status.*;
import static ee.tuleva.onboarding.savings.fund.redemption.RedemptionRequestFixture.redemptionRequestFixture;
import static ee.tuleva.onboarding.tulevafund.TulevaFund.TKF100;
import static java.time.ZoneOffset.UTC;
import static java.time.temporal.ChronoUnit.DAYS;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.*;

import ee.tuleva.onboarding.banking.BankAccounts;
import ee.tuleva.onboarding.banking.check.payment.PaymentCheckService;
import ee.tuleva.onboarding.banking.payment.BatchId;
import ee.tuleva.onboarding.banking.payment.EndToEndIdConverter;
import ee.tuleva.onboarding.banking.payment.PaymentRequest;
import ee.tuleva.onboarding.banking.payment.RequestPaymentEvent;
import ee.tuleva.onboarding.company.Company;
import ee.tuleva.onboarding.company.CompanyRepository;
import ee.tuleva.onboarding.deadline.PublicHolidays;
import ee.tuleva.onboarding.ledger.SavingsFundLedger;
import ee.tuleva.onboarding.party.PartyId;
import ee.tuleva.onboarding.savings.FundNavProvider;
import ee.tuleva.onboarding.savings.fund.LedgerRefs;
import ee.tuleva.onboarding.savings.fund.SavingFundPaymentRepository;
import ee.tuleva.onboarding.savings.fund.notification.RedemptionBatchCompletedEvent;
import ee.tuleva.onboarding.user.UserRepository;
import java.math.BigDecimal;
import java.time.*;
import java.util.List;
import java.util.NoSuchElementException;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.transaction.support.TransactionCallback;
import org.springframework.transaction.support.TransactionTemplate;

@ExtendWith(MockitoExtension.class)
class RedemptionBatchJobTest {

  @Mock private RedemptionRequestRepository redemptionRequestRepository;
  @Mock private RedemptionStatusService redemptionStatusService;
  @Mock private SavingsFundLedger savingsFundLedger;
  @Mock private ApplicationEventPublisher eventPublisher;
  @Mock private BankAccounts bankAccounts;
  @Mock private TransactionTemplate transactionTemplate;
  @Mock private FundNavProvider navProvider;
  @Mock private SavingFundPaymentRepository savingFundPaymentRepository;
  @Mock private CompanyRepository companyRepository;
  @Mock private UserRepository userRepository;
  @Mock private RedemptionHoldNotifier holdNotifier;
  @Mock private RedemptionPayoutValidator payoutValidator;
  @Mock private PaymentCheckService paymentCheckService;

  @BeforeEach
  void setUp() {
    lenient()
        .when(navProvider.getVerifiedNavForIssuingAndRedeeming(any(), any()))
        .thenReturn(BigDecimal.ONE);
    lenient().when(payoutValidator.findBlockingReason(any())).thenReturn(Optional.empty());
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

  private RedemptionBatchJob createBatchJob(Instant now) {
    var clock = Clock.fixed(now, UTC);
    var payoutService =
        new RedemptionPayoutService(
            clock,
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
    return new RedemptionBatchJob(
        clock,
        new PublicHolidays(),
        redemptionRequestRepository,
        redemptionStatusService,
        savingsFundLedger,
        eventPublisher,
        bankAccounts,
        transactionTemplate,
        navProvider,
        new EndToEndIdConverter(),
        payoutValidator,
        paymentCheckService,
        payoutService,
        holdNotifier,
        new RedemptionsReadyToProcess(redemptionRequestRepository, navProvider));
  }

  @Test
  void runJob_noRequests() {
    var now = Instant.parse("2025-01-15T15:00:00Z");
    var batchJob = createBatchJob(now);

    when(redemptionRequestRepository.findAcceptedBefore(eq(VERIFIED), any())).thenReturn(List.of());

    batchJob.runJob();

    verify(redemptionRequestRepository).findAcceptedBefore(eq(VERIFIED), any());
    verify(eventPublisher, never()).publishEvent(any(RequestPaymentEvent.class));
  }

  @Test
  void runJob_whileARequestsOwnDealingDayNavIsHeldForReview_pricesAndPaysNothingAndThrowsNothing() {
    var now = Instant.parse("2025-01-15T15:00:00Z");
    var request =
        redemptionRequestFixture()
            .id(UUID.randomUUID())
            .status(VERIFIED)
            .requestedAt(Instant.parse("2025-01-13T12:00:00Z"))
            .build();
    given(redemptionRequestRepository.findAcceptedBefore(eq(VERIFIED), any()))
        .willReturn(List.of(request));
    given(
            navProvider.findDealingDayWaitingForTheRelease(
                TKF100, LocalDate.of(2025, 1, 14), List.of(request.getRequestedAt())))
        .willReturn(Optional.of(LocalDate.of(2025, 1, 13)));

    createBatchJob(now).runJob();

    verify(navProvider, never()).getVerifiedNavForIssuingAndRedeeming(any(), any());
    verifyNoInteractions(payoutValidator, transactionTemplate, eventPublisher);
  }

  @Test
  void runJob_beforeCutoff_pricesAtTheNavOfTheSecondToLastWorkingDay() {
    var now = Instant.parse("2025-01-15T12:00:00Z"); // 14:00 Tallinn time (before cutoff)

    runJobWithSinglePendingRequest(now);

    verify(navProvider).getVerifiedNavForIssuingAndRedeeming(TKF100, LocalDate.of(2025, 1, 13));
  }

  @Test
  void runJob_afterCutoff_pricesAtTheNavOfTheLastWorkingDay() {
    var now = Instant.parse("2025-01-15T15:00:00Z"); // 17:00 Tallinn time (after cutoff)

    runJobWithSinglePendingRequest(now);

    verify(navProvider).getVerifiedNavForIssuingAndRedeeming(TKF100, LocalDate.of(2025, 1, 14));
  }

  private void runJobWithSinglePendingRequest(Instant now) {
    var requestId = UUID.randomUUID();
    var request = redemptionRequestFixture().id(requestId).status(VERIFIED).build();

    when(redemptionRequestRepository.findAcceptedBefore(eq(VERIFIED), any()))
        .thenReturn(List.of(request));
    when(redemptionRequestRepository.findByIdForUpdate(requestId)).thenReturn(Optional.of(request));
    when(savingsFundLedger.hasPricingEntry(requestId)).thenReturn(true);
    doAnswer(
            invocation -> {
              TransactionCallback<?> callback = invocation.getArgument(0);
              return callback.doInTransaction(null);
            })
        .when(transactionTemplate)
        .execute(any());

    createBatchJob(now).runJob();
  }

  @Test
  void runJob_afterCutoff_processesRequestsFromLastWorkingDay() {
    var now = Instant.parse("2025-01-15T15:00:00Z"); // 17:00 Tallinn time (after cutoff)
    var batchJob = createBatchJob(now);

    var user = sampleUser().build();
    var requestId = UUID.randomUUID();
    var customerIban = "EE123456789012345678";
    var beneficiaryName = "John Smith";
    var request =
        redemptionRequestFixture()
            .id(requestId)
            .userId(user.getId())
            .status(VERIFIED)
            .customerIban(customerIban)
            .requestedAt(now.minus(1, DAYS)) // yesterday
            .build();

    when(redemptionRequestRepository.findAcceptedBefore(eq(VERIFIED), any()))
        .thenReturn(List.of(request));
    when(redemptionRequestRepository.findById(requestId)).thenReturn(Optional.of(request));
    when(redemptionRequestRepository.findByIdForUpdate(requestId)).thenReturn(Optional.of(request));
    when(bankAccounts.getIban(TKF100, FUND_INVESTMENT_EUR)).thenReturn("EE111111111111111111");
    when(bankAccounts.getIban(TKF100, WITHDRAWAL_EUR)).thenReturn("EE222222222222222222");
    when(savingFundPaymentRepository.findRemitterNameByIban(
            eq(new PartyId(PartyId.Type.PERSON, user.getPersonalCode())), eq(customerIban)))
        .thenReturn(Optional.of(beneficiaryName));

    doAnswer(
            invocation -> {
              TransactionCallback<?> callback = invocation.getArgument(0);
              return callback.doInTransaction(null);
            })
        .when(transactionTemplate)
        .execute(any());

    batchJob.runJob();

    verify(savingsFundLedger)
        .redeemFundUnitsFromReserved(
            eq(LedgerRefs.from(new PartyId(PartyId.Type.PERSON, user.getPersonalCode()))),
            eq(new BigDecimal("10.00000")),
            any(BigDecimal.class),
            eq(BigDecimal.ONE),
            any(LocalDate.class),
            eq(requestId));
    verify(eventPublisher, times(2)).publishEvent(any(RequestPaymentEvent.class));
    verify(redemptionStatusService).changeStatus(requestId, REDEEMED);

    var savedRequestCaptor = ArgumentCaptor.forClass(RedemptionRequest.class);
    verify(redemptionRequestRepository, atLeast(2)).save(savedRequestCaptor.capture());
    var lastSaved = savedRequestCaptor.getAllValues().getLast();
    assertThat(lastSaved.getProcessedAt()).isNotNull();
  }

  @Test
  void runJob_anUnpayableRequestIsFailedBeforeItsUnitsAreRedeemed() {
    var now = Instant.parse("2025-01-15T15:00:00Z");
    var requestId = UUID.randomUUID();
    var request = redemptionRequestFixture().id(requestId).status(VERIFIED).build();

    when(redemptionRequestRepository.findAcceptedBefore(eq(VERIFIED), any()))
        .thenReturn(List.of(request));
    when(redemptionRequestRepository.findById(requestId)).thenReturn(Optional.of(request));
    when(payoutValidator.findBlockingReason(request))
        .thenReturn(Optional.of("Beneficiary IBAN no longer belongs to the party"));

    createBatchJob(now).runJob();

    // The whole point of validating first: nothing is priced, no units leave the party's account,
    // and no cash is moved to the withdrawal account for a payout that cannot happen.
    verify(savingsFundLedger, never())
        .redeemFundUnitsFromReserved(any(), any(), any(), any(), any(), any());
    verify(eventPublisher, never()).publishEvent(any(RequestPaymentEvent.class));
    verify(redemptionStatusService).changeStatus(requestId, FAILED);
  }

  // A payout stopped here never gets an outgoing_payment row either, so the check event is the only
  // record that it was ever attempted. Without it the brief shows one fewer payout than expected,
  // which is indistinguishable from someone having cancelled it.
  @Test
  void runJob_anUnpayableRequestIsHeldSoTheApprovalBriefCanNameIt() {
    var now = Instant.parse("2025-01-15T15:00:00Z");
    var requestId = UUID.randomUUID();
    var request = redemptionRequestFixture().id(requestId).status(VERIFIED).build();

    when(redemptionRequestRepository.findAcceptedBefore(eq(VERIFIED), any()))
        .thenReturn(List.of(request));
    when(redemptionRequestRepository.findById(requestId)).thenReturn(Optional.of(request));
    when(payoutValidator.findBlockingReason(request))
        .thenReturn(Optional.of("Beneficiary IBAN no longer belongs to the party"));

    createBatchJob(now).runJob();

    verify(paymentCheckService)
        .recordStoppedPayment(
            PAYOUT_BLOCKED,
            requestId.toString(),
            "Beneficiary IBAN no longer belongs to the party");
  }

  // The hold reaches Slack, so it names the check and nothing else. The thrown message carries the
  // request's own amounts, which is exactly what the brief is not allowed to publish.
  @Test
  void runJob_aRequestThatCannotBePricedIsHeldWithoutPublishingItsAmounts() {
    var now = Instant.parse("2025-01-15T15:00:00Z");
    var requestId = UUID.randomUUID();
    var request = redemptionRequestFixture().id(requestId).status(VERIFIED).build();

    when(redemptionRequestRepository.findAcceptedBefore(eq(VERIFIED), any()))
        .thenReturn(List.of(request));
    when(redemptionRequestRepository.findById(requestId)).thenReturn(Optional.of(request));
    when(transactionTemplate.execute(any()))
        .thenThrow(new IllegalStateException("Priced amount does not reconcile: expected=9.99"));

    createBatchJob(now).runJob();

    verify(paymentCheckService)
        .recordStoppedPayment(
            PAYOUT_BLOCKED, requestId.toString(), "Pricing failed, so nothing was paid");
    verify(eventPublisher, never()).publishEvent(any(RequestPaymentEvent.class));
  }

  @Test
  void runJob_transfersOnlyWhatThePricedPayoutsNeed() {
    var now = Instant.parse("2025-01-15T15:00:00Z");
    var payable = redemptionRequestFixture().id(UUID.randomUUID()).status(VERIFIED).build();
    var blocked = redemptionRequestFixture().id(UUID.randomUUID()).status(VERIFIED).build();

    when(redemptionRequestRepository.findAcceptedBefore(eq(VERIFIED), any()))
        .thenReturn(List.of(payable, blocked));
    when(redemptionRequestRepository.findById(payable.getId())).thenReturn(Optional.of(payable));
    when(redemptionRequestRepository.findByIdForUpdate(payable.getId()))
        .thenReturn(Optional.of(payable));
    when(redemptionRequestRepository.findById(blocked.getId())).thenReturn(Optional.of(blocked));
    when(payoutValidator.findBlockingReason(payable)).thenReturn(Optional.empty());
    when(payoutValidator.findBlockingReason(blocked))
        .thenReturn(Optional.of("Redemption already has a payout entry in the ledger"));
    when(bankAccounts.getIban(TKF100, FUND_INVESTMENT_EUR)).thenReturn("EE111111111111111111");
    when(bankAccounts.getIban(TKF100, WITHDRAWAL_EUR)).thenReturn("EE222222222222222222");
    when(savingFundPaymentRepository.findRemitterNameByIban(any(), any()))
        .thenReturn(Optional.of("Mari Maasikas"));
    doAnswer(
            invocation -> {
              TransactionCallback<?> callback = invocation.getArgument(0);
              return callback.doInTransaction(null);
            })
        .when(transactionTemplate)
        .execute(any());

    createBatchJob(now).runJob();

    var eventCaptor = ArgumentCaptor.forClass(RequestPaymentEvent.class);
    verify(eventPublisher, times(2)).publishEvent(eventCaptor.capture());
    var transfer =
        eventCaptor.getAllValues().stream()
            .filter(e -> e.paymentType() == REDEMPTION_TRANSFER)
            .findFirst()
            .orElseThrow();
    // 10 units at a NAV of 1 -> 10.00, the payable one only. The blocked one never contributed.
    assertThat(transfer.paymentRequest().amount()).isEqualByComparingTo(new BigDecimal("10.00"));
  }

  @Test
  void runJob_aTransferAndThePayoutsItFundsShareABatchId() {
    var now = Instant.parse("2025-01-15T15:00:00Z");
    var requestId = UUID.randomUUID();
    var request = redemptionRequestFixture().id(requestId).status(VERIFIED).build();

    when(redemptionRequestRepository.findAcceptedBefore(eq(VERIFIED), any()))
        .thenReturn(List.of(request));
    when(redemptionRequestRepository.findById(requestId)).thenReturn(Optional.of(request));
    when(redemptionRequestRepository.findByIdForUpdate(requestId)).thenReturn(Optional.of(request));
    when(bankAccounts.getIban(TKF100, FUND_INVESTMENT_EUR)).thenReturn("EE111111111111111111");
    when(bankAccounts.getIban(TKF100, WITHDRAWAL_EUR)).thenReturn("EE222222222222222222");
    when(savingFundPaymentRepository.findRemitterNameByIban(any(), any()))
        .thenReturn(Optional.of("Mari Maasikas"));
    doAnswer(
            invocation -> {
              TransactionCallback<?> callback = invocation.getArgument(0);
              return callback.doInTransaction(null);
            })
        .when(transactionTemplate)
        .execute(any());

    createBatchJob(now).runJob();

    var eventCaptor = ArgumentCaptor.forClass(RequestPaymentEvent.class);
    verify(eventPublisher, times(2)).publishEvent(eventCaptor.capture());
    var batchIds = eventCaptor.getAllValues().stream().map(RequestPaymentEvent::batchId).toList();
    // Without this the fund-to-withdrawal transfer cannot be tied to the payouts it funds, and
    // "transfer == sum of payouts" is not computable from the outgoing payment log.
    assertThat(batchIds).doesNotContainNull().containsOnly(batchIds.getFirst());
  }

  @Test
  void runJob_beforeCutoff_processesRequestsFromSecondToLastWorkingDay() {
    var now = Instant.parse("2025-01-15T12:00:00Z"); // 14:00 Tallinn time (before cutoff)
    var batchJob = createBatchJob(now);

    var cutoffCaptor = ArgumentCaptor.forClass(Instant.class);
    when(redemptionRequestRepository.findAcceptedBefore(eq(VERIFIED), cutoffCaptor.capture()))
        .thenReturn(List.of());

    batchJob.runJob();

    // Before 16:00, cutoff should be second-to-last working day's 16:00
    // January 15 before cutoff means we use January 13 (Monday) 16:00 Tallinn as cutoff
    var capturedCutoff = cutoffCaptor.getValue();
    var cutoffDateTime = capturedCutoff.atZone(ZoneId.of("Europe/Tallinn"));
    assertThat(cutoffDateTime.getHour()).isEqualTo(16);
    assertThat(cutoffDateTime.getMinute()).isEqualTo(0);
  }

  @Test
  void runJob_onWeekend_processesOlderRequests() {
    var now = Instant.parse("2025-01-18T14:00:00Z"); // Saturday
    var batchJob = createBatchJob(now);

    var cutoffCaptor = ArgumentCaptor.forClass(Instant.class);
    when(redemptionRequestRepository.findAcceptedBefore(eq(VERIFIED), cutoffCaptor.capture()))
        .thenReturn(List.of());

    batchJob.runJob();

    // On weekend, cutoff should be second-to-last working day's 16:00
    // Saturday Jan 18 -> last working day is Friday Jan 17 -> second-to-last is Thursday Jan 16
    var capturedCutoff = cutoffCaptor.getValue();
    var cutoffDate = capturedCutoff.atZone(ZoneId.of("Europe/Tallinn")).toLocalDate();
    assertThat(cutoffDate).isEqualTo(LocalDate.of(2025, 1, 16));
  }

  @Test
  void atMidnightTallinnOnMonday_usesBeforeCutoffBranch() {
    var sundayNightUtc = Instant.parse("2025-01-12T22:00:00Z"); // Mon 00:00 Tallinn
    var batchJob = createBatchJob(sundayNightUtc);

    var cutoffCaptor = ArgumentCaptor.forClass(Instant.class);
    when(redemptionRequestRepository.findAcceptedBefore(eq(VERIFIED), cutoffCaptor.capture()))
        .thenReturn(List.of());

    batchJob.runJob();

    var capturedCutoff = cutoffCaptor.getValue();
    var cutoffDate = capturedCutoff.atZone(ZoneId.of("Europe/Tallinn")).toLocalDate();
    assertThat(cutoffDate).isEqualTo(LocalDate.of(2025, 1, 9));
  }

  @Test
  void atMidnightTallinnOnMondayDuringSummerDst_usesBeforeCutoffBranch() {
    var sundayNightUtc = Instant.parse("2025-07-13T21:00:00Z"); // Mon 00:00 Tallinn (UTC+3)
    var batchJob = createBatchJob(sundayNightUtc);

    var cutoffCaptor = ArgumentCaptor.forClass(Instant.class);
    when(redemptionRequestRepository.findAcceptedBefore(eq(VERIFIED), cutoffCaptor.capture()))
        .thenReturn(List.of());

    batchJob.runJob();

    var capturedCutoff = cutoffCaptor.getValue();
    var cutoffDate = capturedCutoff.atZone(ZoneId.of("Europe/Tallinn")).toLocalDate();
    assertThat(cutoffDate).isEqualTo(LocalDate.of(2025, 7, 10));
  }

  @Test
  void fridayNightInTallinn_usesSameCutoffAsFridayAfterCutoff() {
    var fridayNightUtc = Instant.parse("2025-01-10T22:00:00Z"); // Sat 00:00 Tallinn
    var batchJob = createBatchJob(fridayNightUtc);

    var cutoffCaptor = ArgumentCaptor.forClass(Instant.class);
    when(redemptionRequestRepository.findAcceptedBefore(eq(VERIFIED), cutoffCaptor.capture()))
        .thenReturn(List.of());

    batchJob.runJob();

    var capturedCutoff = cutoffCaptor.getValue();
    var cutoffDate = capturedCutoff.atZone(ZoneId.of("Europe/Tallinn")).toLocalDate();
    assertThat(cutoffDate).isEqualTo(LocalDate.of(2025, 1, 9));
  }

  @Test
  void runJob_handlesPayoutErrors() {
    var now = Instant.parse("2025-01-15T15:00:00Z");
    var batchJob = createBatchJob(now);

    var user = sampleUser().build();
    var requestId = UUID.randomUUID();
    var customerIban = "EE123456789012345678";
    var request =
        redemptionRequestFixture()
            .id(requestId)
            .userId(user.getId())
            .status(VERIFIED)
            .customerIban(customerIban)
            .cashAmount(new BigDecimal("10.00"))
            .build();

    when(redemptionRequestRepository.findAcceptedBefore(eq(VERIFIED), any()))
        .thenReturn(List.of(request));
    when(redemptionRequestRepository.findById(requestId)).thenReturn(Optional.of(request));
    when(redemptionRequestRepository.findByIdForUpdate(requestId)).thenReturn(Optional.of(request));
    when(bankAccounts.getIban(TKF100, FUND_INVESTMENT_EUR)).thenReturn("EE111111111111111111");
    when(bankAccounts.getIban(TKF100, WITHDRAWAL_EUR)).thenReturn("EE222222222222222222");
    when(savingFundPaymentRepository.findRemitterNameByIban(
            eq(new PartyId(PartyId.Type.PERSON, user.getPersonalCode())), eq(customerIban)))
        .thenReturn(Optional.of("John Smith"));

    doAnswer(
            invocation -> {
              TransactionCallback<?> callback = invocation.getArgument(0);
              return callback.doInTransaction(null);
            })
        .when(transactionTemplate)
        .execute(any());

    // First call (batch transfer) succeeds, second call (individual payout) fails
    doAnswer(
            invocation -> {
              return null;
            })
        .doThrow(new RuntimeException("Payout error"))
        .when(eventPublisher)
        .publishEvent(any(RequestPaymentEvent.class));

    batchJob.runJob();

    verify(redemptionStatusService).changeStatus(requestId, FAILED);
  }

  @Test
  void runJob_marksRequestAsFailed() {
    var now = Instant.parse("2025-01-15T15:00:00Z");
    var batchJob = createBatchJob(now);

    var requestId = UUID.randomUUID();
    var request = redemptionRequestFixture().id(requestId).status(VERIFIED).build();

    when(redemptionRequestRepository.findAcceptedBefore(eq(VERIFIED), any()))
        .thenReturn(List.of(request));
    when(redemptionRequestRepository.findById(requestId)).thenReturn(Optional.of(request));

    doThrow(new RuntimeException("Test error")).when(transactionTemplate).execute(any());

    batchJob.runJob();

    verify(redemptionRequestRepository).markErrorReason(eq(requestId), contains("Test error"));
    verify(redemptionStatusService).changeStatus(requestId, FAILED);
  }

  @Test
  void runJob_skipsAlreadyPricedRequests() {
    var now = Instant.parse("2025-01-15T15:00:00Z");
    var batchJob = createBatchJob(now);

    var user = sampleUser().build();
    var requestId = UUID.randomUUID();
    var customerIban = "EE123456789012345678";
    var alreadyPricedAmount = new BigDecimal("10.00");
    var request =
        redemptionRequestFixture()
            .id(requestId)
            .userId(user.getId())
            .status(VERIFIED)
            .customerIban(customerIban)
            .cashAmount(alreadyPricedAmount)
            .requestedAt(now.minus(1, DAYS))
            .build();

    when(redemptionRequestRepository.findAcceptedBefore(eq(VERIFIED), any()))
        .thenReturn(List.of(request));
    when(redemptionRequestRepository.findById(requestId)).thenReturn(Optional.of(request));
    when(redemptionRequestRepository.findByIdForUpdate(requestId)).thenReturn(Optional.of(request));
    when(bankAccounts.getIban(TKF100, FUND_INVESTMENT_EUR)).thenReturn("EE111111111111111111");
    when(bankAccounts.getIban(TKF100, WITHDRAWAL_EUR)).thenReturn("EE222222222222222222");
    when(savingFundPaymentRepository.findRemitterNameByIban(
            eq(new PartyId(PartyId.Type.PERSON, user.getPersonalCode())), eq(customerIban)))
        .thenReturn(Optional.of("John Smith"));

    doAnswer(
            invocation -> {
              TransactionCallback<?> callback = invocation.getArgument(0);
              return callback.doInTransaction(null);
            })
        .when(transactionTemplate)
        .execute(any());

    batchJob.runJob();

    // Verify pricing was skipped but payments were still sent
    verify(eventPublisher, times(2)).publishEvent(any(RequestPaymentEvent.class));
  }

  @Test
  void runJob_usesDeterministicPaymentId() {
    var now = Instant.parse("2025-01-15T15:00:00Z");
    var batchJob = createBatchJob(now);

    var user = sampleUser().build();
    var requestId = UUID.randomUUID();
    var customerIban = "EE123456789012345678";
    var request =
        redemptionRequestFixture()
            .id(requestId)
            .userId(user.getId())
            .status(VERIFIED)
            .customerIban(customerIban)
            .requestedAt(now.minus(1, DAYS))
            .build();

    when(redemptionRequestRepository.findAcceptedBefore(eq(VERIFIED), any()))
        .thenReturn(List.of(request));
    when(redemptionRequestRepository.findById(requestId)).thenReturn(Optional.of(request));
    when(redemptionRequestRepository.findByIdForUpdate(requestId)).thenReturn(Optional.of(request));
    when(bankAccounts.getIban(TKF100, FUND_INVESTMENT_EUR)).thenReturn("EE111111111111111111");
    when(bankAccounts.getIban(TKF100, WITHDRAWAL_EUR)).thenReturn("EE222222222222222222");
    when(savingFundPaymentRepository.findRemitterNameByIban(
            eq(new PartyId(PartyId.Type.PERSON, user.getPersonalCode())), eq(customerIban)))
        .thenReturn(Optional.of("John Smith"));

    doAnswer(
            invocation -> {
              TransactionCallback<?> callback = invocation.getArgument(0);
              return callback.doInTransaction(null);
            })
        .when(transactionTemplate)
        .execute(any());

    batchJob.runJob();

    var eventCaptor = ArgumentCaptor.forClass(RequestPaymentEvent.class);
    verify(eventPublisher, times(2)).publishEvent(eventCaptor.capture());

    var capturedEvents = eventCaptor.getAllValues();
    // Second payment (individual payout) should use the request ID
    assertThat(capturedEvents.get(1).sourceId()).isEqualTo(requestId);
  }

  @Test
  void runJob_runningTwice_doesNotReprocessRedeemedRequests() {
    var now = Instant.parse("2025-01-15T15:00:00Z");
    var batchJob = createBatchJob(now);

    var user = sampleUser().build();
    var requestId = UUID.randomUUID();
    var customerIban = "EE123456789012345678";
    var request =
        redemptionRequestFixture()
            .id(requestId)
            .userId(user.getId())
            .status(VERIFIED)
            .customerIban(customerIban)
            .requestedAt(now.minus(1, DAYS))
            .build();

    when(redemptionRequestRepository.findAcceptedBefore(eq(VERIFIED), any()))
        .thenReturn(List.of(request))
        .thenReturn(List.of()); // Second run finds no VERIFIED requests
    when(redemptionRequestRepository.findById(requestId)).thenReturn(Optional.of(request));
    when(redemptionRequestRepository.findByIdForUpdate(requestId)).thenReturn(Optional.of(request));
    when(bankAccounts.getIban(TKF100, FUND_INVESTMENT_EUR)).thenReturn("EE111111111111111111");
    when(bankAccounts.getIban(TKF100, WITHDRAWAL_EUR)).thenReturn("EE222222222222222222");
    when(savingFundPaymentRepository.findRemitterNameByIban(
            eq(new PartyId(PartyId.Type.PERSON, user.getPersonalCode())), eq(customerIban)))
        .thenReturn(Optional.of("John Smith"));

    doAnswer(
            invocation -> {
              TransactionCallback<?> callback = invocation.getArgument(0);
              return callback.doInTransaction(null);
            })
        .when(transactionTemplate)
        .execute(any());

    // First run - processes the request
    batchJob.runJob();

    // Second run - should not find any VERIFIED requests (status changed to REDEEMED)
    batchJob.runJob();

    // Verify payment was only sent once per type (batch + individual)
    verify(eventPublisher, times(2)).publishEvent(any(RequestPaymentEvent.class));
    verify(redemptionStatusService, times(1)).changeStatus(requestId, REDEEMED);
  }

  @Test
  void runJob_skipsPricingWhenLedgerEntryExists() {
    var now = Instant.parse("2025-01-15T15:00:00Z");
    var batchJob = createBatchJob(now);

    var requestId = UUID.randomUUID();
    var request =
        redemptionRequestFixture()
            .id(requestId)
            .status(VERIFIED)
            .cashAmount(null)
            .requestedAt(now.minus(1, DAYS))
            .build();

    when(redemptionRequestRepository.findAcceptedBefore(eq(VERIFIED), any()))
        .thenReturn(List.of(request));
    when(redemptionRequestRepository.findByIdForUpdate(requestId)).thenReturn(Optional.of(request));
    when(savingsFundLedger.hasPricingEntry(requestId)).thenReturn(true);

    doAnswer(
            invocation -> {
              TransactionCallback<?> callback = invocation.getArgument(0);
              return callback.doInTransaction(null);
            })
        .when(transactionTemplate)
        .execute(any());

    batchJob.runJob();

    verify(savingsFundLedger, never())
        .redeemFundUnitsFromReserved(any(), any(), any(), any(), any(), any());
  }

  @Test
  void runJob_publishesRedemptionBatchCompletedEvent() {
    var now = Instant.parse("2025-01-15T15:00:00Z");
    var batchJob = createBatchJob(now);

    var user = sampleUser().build();
    var requestId = UUID.randomUUID();
    var customerIban = "EE123456789012345678";
    var request =
        redemptionRequestFixture()
            .id(requestId)
            .userId(user.getId())
            .status(VERIFIED)
            .customerIban(customerIban)
            .requestedAt(now.minus(1, DAYS))
            .build();

    when(redemptionRequestRepository.findAcceptedBefore(eq(VERIFIED), any()))
        .thenReturn(List.of(request));
    when(redemptionRequestRepository.findById(requestId)).thenReturn(Optional.of(request));
    when(redemptionRequestRepository.findByIdForUpdate(requestId)).thenReturn(Optional.of(request));
    when(bankAccounts.getIban(TKF100, FUND_INVESTMENT_EUR)).thenReturn("EE111111111111111111");
    when(bankAccounts.getIban(TKF100, WITHDRAWAL_EUR)).thenReturn("EE222222222222222222");
    when(savingFundPaymentRepository.findRemitterNameByIban(
            eq(new PartyId(PartyId.Type.PERSON, user.getPersonalCode())), eq(customerIban)))
        .thenReturn(Optional.of("John Smith"));

    doAnswer(
            invocation -> {
              TransactionCallback<?> callback = invocation.getArgument(0);
              return callback.doInTransaction(null);
            })
        .when(transactionTemplate)
        .execute(any());

    batchJob.runJob();

    var captor = ArgumentCaptor.forClass(RedemptionBatchCompletedEvent.class);
    verify(eventPublisher).publishEvent(captor.capture());
    var event = captor.getValue();
    assertThat(event.requestCount()).isEqualTo(1);
    assertThat(event.payoutCount()).isEqualTo(1);
    assertThat(event.heldCount()).isZero();
    assertThat(event.totalCashAmount()).isEqualByComparingTo(new BigDecimal("10.00"));
    assertThat(event.nav()).isEqualTo(BigDecimal.ONE);
  }

  @Test
  void runJob_redeemsUnitsButHoldsPayoutOfFlaggedRequest() {
    var now = Instant.parse("2025-01-15T15:00:00Z");
    var batchJob = createBatchJob(now);

    var user = sampleUser().build();
    var requestId = UUID.randomUUID();
    var request =
        redemptionRequestFixture()
            .id(requestId)
            .userId(user.getId())
            .status(VERIFIED)
            .holdReasons(Set.of(PEP))
            .holdAt(now.minus(1, DAYS))
            .heldBy("SYSTEM")
            .requestedAt(now.minus(1, DAYS))
            .build();

    when(redemptionRequestRepository.findAcceptedBefore(eq(VERIFIED), any()))
        .thenReturn(List.of(request));
    when(redemptionRequestRepository.findById(requestId)).thenReturn(Optional.of(request));
    when(redemptionRequestRepository.findByIdForUpdate(requestId)).thenReturn(Optional.of(request));
    when(bankAccounts.getIban(TKF100, FUND_INVESTMENT_EUR)).thenReturn("EE111111111111111111");
    when(bankAccounts.getIban(TKF100, WITHDRAWAL_EUR)).thenReturn("EE222222222222222222");

    doAnswer(
            invocation -> {
              TransactionCallback<?> callback = invocation.getArgument(0);
              return callback.doInTransaction(null);
            })
        .when(transactionTemplate)
        .execute(any());

    batchJob.runJob();

    verify(savingsFundLedger)
        .redeemFundUnitsFromReserved(
            any(),
            eq(new BigDecimal("10.00000")),
            eq(new BigDecimal("10.00")),
            eq(BigDecimal.ONE),
            any(),
            eq(requestId));
    verify(eventPublisher, times(1)).publishEvent(any(RequestPaymentEvent.class));
    verify(redemptionStatusService).changeStatus(requestId, PAYOUT_HELD);
    verify(redemptionStatusService, never()).changeStatus(requestId, REDEEMED);
    verify(holdNotifier).notifyPayoutHeldAtPricing(request);
    verify(eventPublisher)
        .publishEvent(
            new RedemptionBatchCompletedEvent(1, 0, 1, new BigDecimal("10.00"), BigDecimal.ONE));
  }

  @Test
  void runJob_paysOutFlaggedRequestOnceAPersonHasReleasedIt() {
    var now = Instant.parse("2025-01-15T15:00:00Z");
    var batchJob = createBatchJob(now);

    var user = sampleUser().build();
    var requestId = UUID.randomUUID();
    var customerIban = "EE123456789012345678";
    var request =
        redemptionRequestFixture()
            .id(requestId)
            .userId(user.getId())
            .status(VERIFIED)
            .customerIban(customerIban)
            .holdReasons(Set.of(PEP))
            .holdAt(now.minus(2, DAYS))
            .heldBy("SYSTEM")
            .reviewedBy("AML Specialist")
            .reviewReason("Source of funds confirmed")
            .reviewedAt(now.minus(1, DAYS))
            .holdReleasedAt(now.minus(1, DAYS))
            .requestedAt(now.minus(2, DAYS))
            .build();

    when(redemptionRequestRepository.findAcceptedBefore(eq(VERIFIED), any()))
        .thenReturn(List.of(request));
    when(redemptionRequestRepository.findById(requestId)).thenReturn(Optional.of(request));
    when(redemptionRequestRepository.findByIdForUpdate(requestId)).thenReturn(Optional.of(request));
    when(bankAccounts.getIban(TKF100, FUND_INVESTMENT_EUR)).thenReturn("EE111111111111111111");
    when(bankAccounts.getIban(TKF100, WITHDRAWAL_EUR)).thenReturn("EE222222222222222222");
    when(savingFundPaymentRepository.findRemitterNameByIban(
            eq(new PartyId(PartyId.Type.PERSON, user.getPersonalCode())), eq(customerIban)))
        .thenReturn(Optional.of("John Smith"));

    doAnswer(
            invocation -> {
              TransactionCallback<?> callback = invocation.getArgument(0);
              return callback.doInTransaction(null);
            })
        .when(transactionTemplate)
        .execute(any());

    batchJob.runJob();

    verify(eventPublisher, times(2)).publishEvent(any(RequestPaymentEvent.class));
    verify(redemptionStatusService).changeStatus(requestId, REDEEMED);
    verify(redemptionStatusService, never()).changeStatus(requestId, PAYOUT_HELD);
    verifyNoInteractions(holdNotifier);
  }

  @Test
  void runJob_stampsThePricedRequestsWithTheirBatchBeforeTheTransferGoesOut() {
    var now = Instant.parse("2025-01-15T15:00:00Z");
    var requestId = UUID.randomUUID();
    var request = redemptionRequestFixture().id(requestId).status(VERIFIED).build();
    when(redemptionRequestRepository.findAcceptedBefore(eq(VERIFIED), any()))
        .thenReturn(List.of(request));
    when(redemptionRequestRepository.findById(requestId)).thenReturn(Optional.of(request));
    when(redemptionRequestRepository.findByIdForUpdate(requestId)).thenReturn(Optional.of(request));
    when(bankAccounts.getIban(TKF100, FUND_INVESTMENT_EUR)).thenReturn("EE111111111111111111");
    when(bankAccounts.getIban(TKF100, WITHDRAWAL_EUR)).thenReturn("EE222222222222222222");
    when(savingFundPaymentRepository.findRemitterNameByIban(any(), any()))
        .thenReturn(Optional.of("Mari Maasikas"));
    doAnswer(
            invocation -> {
              TransactionCallback<?> callback = invocation.getArgument(0);
              return callback.doInTransaction(null);
            })
        .when(transactionTemplate)
        .execute(any());

    createBatchJob(now).runJob();

    var batchId = BatchId.of("redemption", List.of(requestId));
    var inOrder = inOrder(redemptionRequestRepository, eventPublisher);
    inOrder.verify(redemptionRequestRepository).assignBatch(List.of(requestId), batchId);
    inOrder
        .verify(eventPublisher)
        .publishEvent(
            argThat(
                (Object event) ->
                    event instanceof RequestPaymentEvent payment
                        && payment.paymentType() == REDEMPTION_TRANSFER));
  }

  @Test
  void retryFailedPayout_publishesPaymentEventAndMarksRedeemed() {
    var batchJob = createBatchJob(Instant.parse("2025-01-15T15:00:00Z"));
    runTransactionsInline();

    var user = sampleUser().build();
    var requestId = UUID.fromString("2db696b5-00ee-4937-87b4-8192c675e4b5");
    var customerIban = "EE067700771004704071";
    var beneficiaryName = "Jüri Laast-Laas";
    var cashAmount = new BigDecimal("1009.74");
    var request =
        redemptionRequestFixture()
            .id(requestId)
            .userId(user.getId())
            .status(FAILED)
            .customerIban(customerIban)
            .cashAmount(cashAmount)
            .errorReason("previous 502 Bad Gateway")
            .build();

    when(redemptionRequestRepository.findByIdForUpdate(requestId)).thenReturn(Optional.of(request));
    when(redemptionRequestRepository.findById(requestId)).thenReturn(Optional.of(request));
    when(redemptionRequestRepository.findByIdForUpdate(requestId)).thenReturn(Optional.of(request));
    when(bankAccounts.getIban(TKF100, WITHDRAWAL_EUR)).thenReturn("withdrawal-IBAN");
    when(savingFundPaymentRepository.findRemitterNameByIban(
            eq(new PartyId(PartyId.Type.PERSON, user.getPersonalCode())), eq(customerIban)))
        .thenReturn(Optional.of(beneficiaryName));

    batchJob.retryFailedPayout(requestId);

    var expectedPayment =
        PaymentRequest.tulevaPaymentBuilder("2db696b500ee493787b48192c675e4b5")
            .remitterIban("withdrawal-IBAN")
            .beneficiaryName(beneficiaryName)
            .beneficiaryIban(customerIban)
            .amount(cashAmount)
            .description("Fondi tagasivõtmine")
            .build();
    verify(eventPublisher)
        .publishEvent(new RequestPaymentEvent(expectedPayment, requestId, PAYOUT));
    verify(redemptionStatusService).changeStatus(requestId, REDEEMED);
    assertThat(request.getErrorReason()).isNull();
  }

  @Test
  void retryFailedPayout_sendsThePayoutUnderTheBatchThatFundedIt() {
    var batchJob = createBatchJob(Instant.parse("2025-01-15T15:00:00Z"));
    runTransactionsInline();
    var fundingBatch = UUID.fromString("33333333-3333-3333-3333-333333333333");
    var requestId = UUID.fromString("2db696b5-00ee-4937-87b4-8192c675e4b5");
    var request =
        redemptionRequestFixture()
            .id(requestId)
            .status(FAILED)
            .cashAmount(new BigDecimal("25.00"))
            .batchId(fundingBatch)
            .build();
    when(redemptionRequestRepository.findByIdForUpdate(requestId)).thenReturn(Optional.of(request));
    when(redemptionRequestRepository.findById(requestId)).thenReturn(Optional.of(request));
    when(bankAccounts.getIban(TKF100, WITHDRAWAL_EUR)).thenReturn("withdrawal-IBAN");
    when(savingFundPaymentRepository.findRemitterNameByIban(any(), any()))
        .thenReturn(Optional.of("Mari Maasikas"));

    batchJob.retryFailedPayout(requestId);

    var expectedPayment =
        PaymentRequest.tulevaPaymentBuilder("2db696b500ee493787b48192c675e4b5")
            .remitterIban("withdrawal-IBAN")
            .beneficiaryName("Mari Maasikas")
            .beneficiaryIban(request.getCustomerIban())
            .amount(new BigDecimal("25.00"))
            .description("Fondi tagasivõtmine")
            .build();
    verify(eventPublisher)
        .publishEvent(new RequestPaymentEvent(expectedPayment, requestId, PAYOUT, fundingBatch));
  }

  @Test
  void retryFailedPayout_paysOutAReleasedHeldPayoutThatWasNeverSent() {
    var batchJob = createBatchJob(Instant.parse("2025-01-15T15:00:00Z"));
    runTransactionsInline();
    var fundingBatch = UUID.fromString("33333333-3333-3333-3333-333333333333");
    var requestId = UUID.fromString("2db696b5-00ee-4937-87b4-8192c675e4b5");
    var request =
        redemptionRequestFixture()
            .id(requestId)
            .status(PAYOUT_HELD)
            .cashAmount(new BigDecimal("25.00"))
            .batchId(fundingBatch)
            .holdReasons(Set.of(PEP))
            .holdReleasedAt(Instant.parse("2025-01-15T14:00:00Z"))
            .build();
    when(redemptionRequestRepository.findByIdForUpdate(requestId)).thenReturn(Optional.of(request));
    when(redemptionRequestRepository.findById(requestId)).thenReturn(Optional.of(request));
    when(bankAccounts.getIban(TKF100, WITHDRAWAL_EUR)).thenReturn("withdrawal-IBAN");
    when(savingFundPaymentRepository.findRemitterNameByIban(any(), any()))
        .thenReturn(Optional.of("Mari Maasikas"));

    batchJob.retryFailedPayout(requestId);

    var expectedPayment =
        PaymentRequest.tulevaPaymentBuilder("2db696b500ee493787b48192c675e4b5")
            .remitterIban("withdrawal-IBAN")
            .beneficiaryName("Mari Maasikas")
            .beneficiaryIban(request.getCustomerIban())
            .amount(new BigDecimal("25.00"))
            .description("Fondi tagasivõtmine")
            .build();
    verify(redemptionStatusService).changeStatus(requestId, REDEEMED);
    verify(eventPublisher)
        .publishEvent(new RequestPaymentEvent(expectedPayment, requestId, PAYOUT, fundingBatch));
  }

  @Test
  void retryFailedPayout_refusesAHeldPayoutWhoseHoldIsStillInForce() {
    var batchJob = createBatchJob(Instant.parse("2025-01-15T15:00:00Z"));
    runTransactionsInline();
    var requestId = UUID.randomUUID();
    var request =
        redemptionRequestFixture()
            .id(requestId)
            .status(PAYOUT_HELD)
            .cashAmount(new BigDecimal("25.00"))
            .holdReasons(Set.of(PEP))
            .build();
    when(redemptionRequestRepository.findByIdForUpdate(requestId)).thenReturn(Optional.of(request));

    assertThatThrownBy(() -> batchJob.retryFailedPayout(requestId))
        .isInstanceOf(IllegalStateException.class);

    verify(eventPublisher, never()).publishEvent(any());
    verify(redemptionStatusService, never()).changeStatus(any(), any());
  }

  @Test
  void retryFailedPayout_reportsAReleasedHeldPayoutThatStillCouldNotBeSent() {
    var batchJob = createBatchJob(Instant.parse("2025-01-15T15:00:00Z"));
    runTransactionsInline();
    var requestId = UUID.randomUUID();
    var request =
        redemptionRequestFixture()
            .id(requestId)
            .status(PAYOUT_HELD)
            .cashAmount(new BigDecimal("25.00"))
            .holdReasons(Set.of(PEP))
            .holdReleasedAt(Instant.parse("2025-01-15T14:00:00Z"))
            .build();
    when(redemptionRequestRepository.findByIdForUpdate(requestId)).thenReturn(Optional.of(request));
    when(redemptionRequestRepository.findById(requestId)).thenReturn(Optional.of(request));
    when(savingFundPaymentRepository.findRemitterNameByIban(any(), any()))
        .thenReturn(Optional.empty());

    assertThatThrownBy(() -> batchJob.retryFailedPayout(requestId))
        .isInstanceOf(IllegalStateException.class);

    verify(eventPublisher, never()).publishEvent(any());
  }

  @Test
  void retryFailedPayout_refusesARequestThatIsStillOnAmlHold() {
    var batchJob = createBatchJob(Instant.parse("2025-01-15T15:00:00Z"));
    runTransactionsInline();

    var requestId = UUID.randomUUID();
    var request =
        redemptionRequestFixture()
            .id(requestId)
            .status(FAILED)
            .cashAmount(new BigDecimal("10.00"))
            .holdReasons(Set.of(PEP))
            .build();

    when(redemptionRequestRepository.findByIdForUpdate(requestId)).thenReturn(Optional.of(request));

    assertThatThrownBy(() -> batchJob.retryFailedPayout(requestId))
        .isInstanceOf(IllegalStateException.class)
        .hasMessageContaining("AML hold");

    verify(eventPublisher, never()).publishEvent(any());
    verify(redemptionStatusService, never()).changeStatus(any(), any());
  }

  @Test
  void retryFailedPayout_throwsIfStatusNotFailed() {
    var batchJob = createBatchJob(Instant.parse("2025-01-15T15:00:00Z"));
    runTransactionsInline();

    var requestId = UUID.randomUUID();
    var request =
        redemptionRequestFixture()
            .id(requestId)
            .status(VERIFIED)
            .cashAmount(new BigDecimal("10.00"))
            .build();

    when(redemptionRequestRepository.findByIdForUpdate(requestId)).thenReturn(Optional.of(request));

    assertThatThrownBy(() -> batchJob.retryFailedPayout(requestId))
        .isInstanceOf(IllegalStateException.class)
        .hasMessageContaining("VERIFIED");
    verify(eventPublisher, never()).publishEvent(any(RequestPaymentEvent.class));
    verify(redemptionStatusService, never()).changeStatus(any(), any());
  }

  @Test
  void retryFailedPayout_throwsIfNotPriced() {
    var batchJob = createBatchJob(Instant.parse("2025-01-15T15:00:00Z"));
    runTransactionsInline();

    var requestId = UUID.randomUUID();
    var request = redemptionRequestFixture().id(requestId).status(FAILED).cashAmount(null).build();

    when(redemptionRequestRepository.findByIdForUpdate(requestId)).thenReturn(Optional.of(request));

    assertThatThrownBy(() -> batchJob.retryFailedPayout(requestId))
        .isInstanceOf(IllegalStateException.class)
        .hasMessageContaining("not priced");
    verify(eventPublisher, never()).publishEvent(any(RequestPaymentEvent.class));
    verify(redemptionStatusService, never()).changeStatus(any(), any());
  }

  @Test
  void retryFailedPayout_throwsIfNotFound() {
    var batchJob = createBatchJob(Instant.parse("2025-01-15T15:00:00Z"));
    runTransactionsInline();

    var requestId = UUID.randomUUID();
    when(redemptionRequestRepository.findByIdForUpdate(requestId)).thenReturn(Optional.empty());

    assertThatThrownBy(() -> batchJob.retryFailedPayout(requestId))
        .isInstanceOf(NoSuchElementException.class);
    verify(eventPublisher, never()).publishEvent(any(RequestPaymentEvent.class));
  }

  @Test
  void runJob_legalEntityWithoutPriorDeposit_usesCompanyNameAsBeneficiary() {
    var now = Instant.parse("2025-01-15T15:00:00Z");
    var batchJob = createBatchJob(now);

    var registryCode = "16001234";
    var companyName = "Acme Holding OÜ";
    var requestId = UUID.randomUUID();
    var customerIban = "EE382200221020145685";
    var legalEntityParty = new PartyId(PartyId.Type.LEGAL_ENTITY, registryCode);
    var request =
        redemptionRequestFixture()
            .id(requestId)
            .partyType(legalEntityParty.type())
            .partyCode(legalEntityParty.code())
            .status(VERIFIED)
            .customerIban(customerIban)
            .requestedAt(now.minus(1, DAYS))
            .build();

    when(redemptionRequestRepository.findAcceptedBefore(eq(VERIFIED), any()))
        .thenReturn(List.of(request));
    when(redemptionRequestRepository.findById(requestId)).thenReturn(Optional.of(request));
    when(redemptionRequestRepository.findByIdForUpdate(requestId)).thenReturn(Optional.of(request));
    when(bankAccounts.getIban(TKF100, FUND_INVESTMENT_EUR)).thenReturn("EE111111111111111111");
    when(bankAccounts.getIban(TKF100, WITHDRAWAL_EUR)).thenReturn("EE222222222222222222");
    when(savingFundPaymentRepository.findRemitterNameByIban(eq(legalEntityParty), eq(customerIban)))
        .thenReturn(Optional.empty());
    when(companyRepository.findByRegistryCode(registryCode))
        .thenReturn(
            Optional.of(Company.builder().registryCode(registryCode).name(companyName).build()));

    doAnswer(
            invocation -> {
              TransactionCallback<?> callback = invocation.getArgument(0);
              return callback.doInTransaction(null);
            })
        .when(transactionTemplate)
        .execute(any());

    batchJob.runJob();

    var eventCaptor = ArgumentCaptor.forClass(RequestPaymentEvent.class);
    verify(eventPublisher, times(2)).publishEvent(eventCaptor.capture());
    var payoutEvent =
        eventCaptor.getAllValues().stream()
            .filter(e -> requestId.equals(e.sourceId()))
            .findFirst()
            .orElseThrow();
    assertThat(payoutEvent.paymentRequest().beneficiaryName()).isEqualTo(companyName);
    assertThat(payoutEvent.paymentRequest().beneficiaryIban()).isEqualTo(customerIban);
    verify(redemptionStatusService).changeStatus(requestId, REDEEMED);
  }

  @Test
  void runJob_personWithoutPriorDeposit_usesFullNameAsBeneficiary() {
    var now = Instant.parse("2025-01-15T15:00:00Z");
    var batchJob = createBatchJob(now);

    var user = sampleUser().firstName("Mari").lastName("Maasikas").build();
    var personParty = new PartyId(PartyId.Type.PERSON, user.getPersonalCode());
    var requestId = UUID.randomUUID();
    var customerIban = "EE382200221020145685";
    var request =
        redemptionRequestFixture()
            .id(requestId)
            .partyType(personParty.type())
            .partyCode(personParty.code())
            .userId(user.getId())
            .status(VERIFIED)
            .customerIban(customerIban)
            .requestedAt(now.minus(1, DAYS))
            .build();

    when(redemptionRequestRepository.findAcceptedBefore(eq(VERIFIED), any()))
        .thenReturn(List.of(request));
    when(redemptionRequestRepository.findById(requestId)).thenReturn(Optional.of(request));
    when(redemptionRequestRepository.findByIdForUpdate(requestId)).thenReturn(Optional.of(request));
    when(bankAccounts.getIban(TKF100, FUND_INVESTMENT_EUR)).thenReturn("EE111111111111111111");
    when(bankAccounts.getIban(TKF100, WITHDRAWAL_EUR)).thenReturn("EE222222222222222222");
    when(savingFundPaymentRepository.findRemitterNameByIban(eq(personParty), eq(customerIban)))
        .thenReturn(Optional.empty());
    when(userRepository.findByPersonalCode(user.getPersonalCode())).thenReturn(Optional.of(user));

    doAnswer(
            invocation -> {
              TransactionCallback<?> callback = invocation.getArgument(0);
              return callback.doInTransaction(null);
            })
        .when(transactionTemplate)
        .execute(any());

    batchJob.runJob();

    var eventCaptor = ArgumentCaptor.forClass(RequestPaymentEvent.class);
    verify(eventPublisher, times(2)).publishEvent(eventCaptor.capture());
    var payoutEvent =
        eventCaptor.getAllValues().stream()
            .filter(e -> requestId.equals(e.sourceId()))
            .findFirst()
            .orElseThrow();
    assertThat(payoutEvent.paymentRequest().beneficiaryName()).isEqualTo("Mari Maasikas");
    assertThat(payoutEvent.paymentRequest().beneficiaryIban()).isEqualTo(customerIban);
    verify(redemptionStatusService).changeStatus(requestId, REDEEMED);
  }

  @Test
  void runJob_personWithoutPriorDepositOrUser_throwsAndMarksFailed() {
    var now = Instant.parse("2025-01-15T15:00:00Z");
    var batchJob = createBatchJob(now);

    var personalCode = "38812121215";
    var personParty = new PartyId(PartyId.Type.PERSON, personalCode);
    var requestId = UUID.randomUUID();
    var customerIban = "EE382200221020145685";
    var request =
        redemptionRequestFixture()
            .id(requestId)
            .partyType(personParty.type())
            .partyCode(personParty.code())
            .status(VERIFIED)
            .customerIban(customerIban)
            .cashAmount(new BigDecimal("10.00"))
            .build();

    when(redemptionRequestRepository.findAcceptedBefore(eq(VERIFIED), any()))
        .thenReturn(List.of(request));
    when(redemptionRequestRepository.findById(requestId)).thenReturn(Optional.of(request));
    when(redemptionRequestRepository.findByIdForUpdate(requestId)).thenReturn(Optional.of(request));
    when(bankAccounts.getIban(TKF100, FUND_INVESTMENT_EUR)).thenReturn("EE111111111111111111");
    when(bankAccounts.getIban(TKF100, WITHDRAWAL_EUR)).thenReturn("EE222222222222222222");
    when(savingFundPaymentRepository.findRemitterNameByIban(eq(personParty), eq(customerIban)))
        .thenReturn(Optional.empty());
    when(userRepository.findByPersonalCode(personalCode)).thenReturn(Optional.empty());

    doAnswer(
            invocation -> {
              TransactionCallback<?> callback = invocation.getArgument(0);
              return callback.doInTransaction(null);
            })
        .when(transactionTemplate)
        .execute(any());

    batchJob.runJob();

    verify(redemptionStatusService).changeStatus(requestId, FAILED);
  }

  @Test
  void runJob_legalEntityWithoutPriorDepositOrCompany_throwsAndMarksFailed() {
    var now = Instant.parse("2025-01-15T15:00:00Z");
    var batchJob = createBatchJob(now);

    var registryCode = "16001234";
    var requestId = UUID.randomUUID();
    var customerIban = "EE382200221020145685";
    var legalEntityParty = new PartyId(PartyId.Type.LEGAL_ENTITY, registryCode);
    var request =
        redemptionRequestFixture()
            .id(requestId)
            .partyType(legalEntityParty.type())
            .partyCode(legalEntityParty.code())
            .status(VERIFIED)
            .customerIban(customerIban)
            .cashAmount(new BigDecimal("10.00"))
            .build();

    when(redemptionRequestRepository.findAcceptedBefore(eq(VERIFIED), any()))
        .thenReturn(List.of(request));
    when(redemptionRequestRepository.findById(requestId)).thenReturn(Optional.of(request));
    when(redemptionRequestRepository.findByIdForUpdate(requestId)).thenReturn(Optional.of(request));
    when(bankAccounts.getIban(TKF100, FUND_INVESTMENT_EUR)).thenReturn("EE111111111111111111");
    when(bankAccounts.getIban(TKF100, WITHDRAWAL_EUR)).thenReturn("EE222222222222222222");
    when(savingFundPaymentRepository.findRemitterNameByIban(eq(legalEntityParty), eq(customerIban)))
        .thenReturn(Optional.empty());
    when(companyRepository.findByRegistryCode(registryCode)).thenReturn(Optional.empty());

    doAnswer(
            invocation -> {
              TransactionCallback<?> callback = invocation.getArgument(0);
              return callback.doInTransaction(null);
            })
        .when(transactionTemplate)
        .execute(any());

    batchJob.runJob();

    verify(redemptionStatusService).changeStatus(requestId, FAILED);
  }
}
