package ee.tuleva.onboarding.savings.fund;

import static ee.tuleva.onboarding.banking.check.payment.PaymentCheckSeverity.WARNING;
import static ee.tuleva.onboarding.banking.check.payment.PaymentCheckType.PAYMENT_NOT_RESERVED;
import static ee.tuleva.onboarding.banking.check.payment.PaymentCheckType.PAYMENT_STUCK;
import static ee.tuleva.onboarding.savings.SavingFundPayment.Status.CREATED;
import static ee.tuleva.onboarding.savings.SavingFundPayment.Status.RECEIVED;
import static ee.tuleva.onboarding.savings.SavingFundPayment.Status.TO_BE_RETURNED;
import static ee.tuleva.onboarding.savings.SavingFundPayment.Status.VERIFIED;
import static java.util.UUID.randomUUID;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.willThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

import ee.tuleva.onboarding.banking.check.payment.PaymentCheckService;
import ee.tuleva.onboarding.deadline.PublicHolidays;
import ee.tuleva.onboarding.savings.SavingFundPayment;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class StuckPaymentAlertJobTest {

  private static final Instant NOW = Instant.parse("2025-10-01T12:00:00Z");

  private static final Instant PREVIOUS_WORKING_DAY_CUTOFF = Instant.parse("2025-09-30T13:00:00Z");

  private static final Instant WEDNESDAY_CUTOFF = Instant.parse("2025-10-01T13:00:00Z");

  SavingFundPaymentRepository paymentRepository = mock(SavingFundPaymentRepository.class);
  PaymentCheckService paymentCheckService = mock(PaymentCheckService.class);
  Clock clock = Clock.fixed(NOW, ZoneOffset.UTC);

  StuckPaymentAlertJob job = jobAt(clock);

  @Test
  void runJob_givesAPaymentDueAtTheCutoffThatJustPassedHalfAnHourToBeReservedWithoutAWarning() {
    given(paymentRepository.findStuckPayments(any(), any(), any())).willReturn(List.of());
    given(paymentRepository.findPaymentsWithStatus(VERIFIED))
        .willReturn(List.of(paymentDueAtWednesdayCutoff(randomUUID())));

    jobAt(Clock.fixed(WEDNESDAY_CUTOFF.plus(Duration.ofMinutes(29)), ZoneOffset.UTC)).runJob();

    verify(paymentCheckService, never()).record(any(), any(), any(), any());
  }

  @Test
  void runJob_warnsAboutAPaymentDueAtTheCutoffOnceItIsHalfAnHourPastAndStillNotReserved() {
    var paymentId = randomUUID();
    given(paymentRepository.findStuckPayments(any(), any(), any())).willReturn(List.of());
    given(paymentRepository.findPaymentsWithStatus(VERIFIED))
        .willReturn(List.of(paymentDueAtWednesdayCutoff(paymentId)));

    jobAt(Clock.fixed(WEDNESDAY_CUTOFF.plus(Duration.ofMinutes(30)), ZoneOffset.UTC)).runJob();

    verify(paymentCheckService)
        .record(eq(PAYMENT_NOT_RESERVED), eq(WARNING), eq(paymentId.toString()), anyString());
  }

  @Test
  void runJob_reportsVerifiedPaymentsFromBeforeTheCutoffThatAreStillNotReservedForIssuing() {
    var paymentId = randomUUID();
    given(paymentRepository.findStuckPayments(any(), any(), any())).willReturn(List.of());
    given(paymentRepository.findPaymentsWithStatus(VERIFIED))
        .willReturn(List.of(verifiedPayment(paymentId)));

    job.runJob();

    verify(paymentCheckService)
        .record(
            PAYMENT_NOT_RESERVED,
            WARNING,
            paymentId.toString(),
            "an inbound payment received before the 2025-09-30T13:00:00Z cutoff has been in"
                + " VERIFIED since 2025-10-01T09:00:00Z and is not reserved for issuing");
  }

  @Test
  void runJob_aNotReservedWarningThatFailsForOnePaymentStillWarnsAboutTheOthers() {
    var failing = randomUUID();
    var other = randomUUID();
    given(paymentRepository.findStuckPayments(any(), any(), any())).willReturn(List.of());
    given(paymentRepository.findPaymentsWithStatus(VERIFIED))
        .willReturn(List.of(verifiedPayment(failing), verifiedPayment(other)));
    willThrow(new IllegalStateException())
        .given(paymentCheckService)
        .record(eq(PAYMENT_NOT_RESERVED), eq(WARNING), eq(failing.toString()), anyString());

    job.runJob();

    verify(paymentCheckService)
        .record(eq(PAYMENT_NOT_RESERVED), eq(WARNING), eq(other.toString()), anyString());
  }

  @Test
  void runJob_aStuckWarningThatFailsForOnePaymentStillWarnsAboutTheOthers() {
    var failing = randomUUID();
    var other = randomUUID();
    given(paymentRepository.findStuckPayments(any(), any(), any()))
        .willReturn(List.of(stuckPayment(failing), stuckPayment(other)));
    willThrow(new IllegalStateException())
        .given(paymentCheckService)
        .record(eq(PAYMENT_STUCK), eq(WARNING), eq(failing.toString()), anyString());

    job.runJob();

    verify(paymentCheckService)
        .record(eq(PAYMENT_STUCK), eq(WARNING), eq(other.toString()), anyString());
  }

  @Test
  void runJob_aStuckCheckThatCannotReadPaymentsStillChecksVerifiedPaymentsForReservation() {
    var paymentId = randomUUID();
    given(paymentRepository.findStuckPayments(any(), any(), any()))
        .willThrow(new IllegalStateException());
    given(paymentRepository.findPaymentsWithStatus(VERIFIED))
        .willReturn(List.of(verifiedPayment(paymentId)));

    job.runJob();

    verify(paymentCheckService)
        .record(eq(PAYMENT_NOT_RESERVED), eq(WARNING), eq(paymentId.toString()), anyString());
  }

  @Test
  void reportsPaymentsStalledInJobDrivenStatusesForOverHalfAnHour() {
    given(paymentRepository.findStuckPayments(any(), any(), any()))
        .willReturn(List.of(stuckPayment(randomUUID())));

    job.runJob();

    verify(paymentRepository)
        .findStuckPayments(NOW.minus(Duration.ofMinutes(30)), RECEIVED, TO_BE_RETURNED);
  }

  @Test
  void runJob_doesNotLookAtAppInitiatedPaymentsTheBankHasNotConfirmedYet() {
    given(paymentRepository.findStuckPayments(any(), any(), any())).willReturn(List.of());

    job.runJob();

    verify(paymentRepository, never()).findUnconfirmedPayments(any(), any());
  }

  @Test
  void
      reportUnconfirmedPayments_reportsPaymentsUnconfirmedForOverThirtySixHoursInTheLastThreeDays() {
    given(paymentRepository.findUnconfirmedPayments(any(), any()))
        .willReturn(List.of(createdPayment(randomUUID())));

    job.reportUnconfirmedPayments();

    verify(paymentRepository)
        .findUnconfirmedPayments(NOW.minus(Duration.ofDays(3)), NOW.minus(Duration.ofHours(36)));
  }

  private StuckPaymentAlertJob jobAt(Clock clock) {
    return new StuckPaymentAlertJob(
        paymentRepository,
        paymentCheckService,
        new PaymentReservationFilterService(clock, new PublicHolidays()),
        clock);
  }

  private SavingFundPayment paymentDueAtWednesdayCutoff(UUID paymentId) {
    return verifiedPayment(paymentId).toBuilder()
        .receivedBefore(WEDNESDAY_CUTOFF.minus(Duration.ofHours(1)))
        .statusChangedAt(WEDNESDAY_CUTOFF.minus(Duration.ofHours(1)))
        .build();
  }

  private SavingFundPayment createdPayment(UUID paymentId) {
    return SavingFundPayment.builder()
        .id(paymentId)
        .amount(new BigDecimal("2000.00"))
        .status(CREATED)
        .createdAt(NOW.minus(Duration.ofHours(60)))
        .build();
  }

  private SavingFundPayment verifiedPayment(UUID paymentId) {
    return SavingFundPayment.builder()
        .id(paymentId)
        .amount(new BigDecimal("100.00"))
        .status(VERIFIED)
        .receivedBefore(PREVIOUS_WORKING_DAY_CUTOFF.minus(Duration.ofHours(2)))
        .statusChangedAt(NOW.minus(Duration.ofHours(3)))
        .build();
  }

  private SavingFundPayment stuckPayment(UUID paymentId) {
    return SavingFundPayment.builder()
        .id(paymentId)
        .amount(new BigDecimal("100.00"))
        .status(RECEIVED)
        .statusChangedAt(NOW.minus(Duration.ofHours(3)))
        .build();
  }
}
