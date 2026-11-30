package ee.tuleva.onboarding.savings.fund;

import static ee.tuleva.onboarding.banking.check.payment.PaymentCheckSeverity.WARNING;
import static ee.tuleva.onboarding.banking.check.payment.PaymentCheckType.PAYMENT_NOT_RESERVED;
import static ee.tuleva.onboarding.banking.check.payment.PaymentCheckType.PAYMENT_STUCK;
import static ee.tuleva.onboarding.savings.SavingFundPayment.Status.RECEIVED;
import static ee.tuleva.onboarding.savings.SavingFundPayment.Status.TO_BE_RETURNED;
import static ee.tuleva.onboarding.savings.SavingFundPayment.Status.VERIFIED;

import ee.tuleva.onboarding.banking.check.payment.PaymentCheckService;
import ee.tuleva.onboarding.savings.SavingFundPayment;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.jspecify.annotations.NullMarked;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

@Service
@Slf4j
@RequiredArgsConstructor
@NullMarked
public class StuckPaymentAlertJob {

  private final SavingFundPaymentRepository paymentRepository;
  private final PaymentCheckService paymentCheckService;
  private final PaymentReservationFilterService reservationFilter;
  private final Clock clock;

  @Scheduled(cron = "0 */15 * * * *", zone = "Europe/Tallinn")
  @SchedulerLock(name = "StuckPaymentAlertJob_runJob", lockAtMostFor = "5m", lockAtLeastFor = "1m")
  public void runJob() {
    final Duration STUCK_THRESHOLD = Duration.ofMinutes(30);
    var stuckSince = Instant.now(clock).minus(STUCK_THRESHOLD);
    paymentRepository.findStuckPayments(stuckSince, RECEIVED, TO_BE_RETURNED).forEach(this::alert);
    var cutoff = reservationFilter.latestCutoff(stuckSince);
    paymentRepository.findPaymentsWithStatus(VERIFIED).stream()
        .filter(payment -> isLeftUnreserved(payment, cutoff, stuckSince))
        .forEach(payment -> alertNotReserved(payment, cutoff));
  }

  private static boolean isLeftUnreserved(
      SavingFundPayment payment, Instant cutoff, Instant stuckSince) {
    var receivedBefore = payment.getReceivedBefore();
    var statusChangedAt = payment.getStatusChangedAt();
    return payment.getCancelledAt() == null
        && receivedBefore != null
        && receivedBefore.isBefore(cutoff)
        && statusChangedAt != null
        && statusChangedAt.isBefore(stuckSince);
  }

  @Scheduled(cron = "0 5 9 * * *", zone = "Europe/Tallinn")
  @SchedulerLock(
      name = "StuckPaymentAlertJob_reportUnconfirmedPayments",
      lockAtMostFor = "10m",
      lockAtLeastFor = "1m")
  public void reportUnconfirmedPayments() {
    final Duration UNCONFIRMED_THRESHOLD = Duration.ofHours(36);
    final Duration REPORT_WINDOW = Duration.ofDays(3);
    var now = Instant.now(clock);
    paymentRepository
        .findUnconfirmedPayments(now.minus(REPORT_WINDOW), now.minus(UNCONFIRMED_THRESHOLD))
        .forEach(this::alertUnconfirmed);
  }

  private void alertUnconfirmed(SavingFundPayment payment) {
    log.error(
        "Savings fund payment not confirmed by the bank: paymentId={}, amount={} EUR, createdAt={}",
        payment.getId(),
        payment.getAmount(),
        payment.getCreatedAt());
  }

  private void alertNotReserved(SavingFundPayment payment, Instant cutoff) {
    log.error(
        "Savings fund payment not reserved for issuing: paymentId={}, status={}, amount={} EUR,"
            + " receivedBefore={}, cutoff={}, stuckSince={}",
        payment.getId(),
        payment.getStatus(),
        payment.getAmount(),
        payment.getReceivedBefore(),
        cutoff,
        payment.getStatusChangedAt());
    paymentCheckService.record(
        PAYMENT_NOT_RESERVED,
        WARNING,
        String.valueOf(payment.getId()),
        "an inbound payment received before the %s cutoff has been in %s since %s and is not reserved for issuing"
            .formatted(cutoff, payment.getStatus(), payment.getStatusChangedAt()));
  }

  private void alert(SavingFundPayment payment) {
    log.error(
        "Savings fund payment stuck: paymentId={}, status={}, amount={} EUR, stuckSince={}",
        payment.getId(),
        payment.getStatus(),
        payment.getAmount(),
        payment.getStatusChangedAt());
    paymentCheckService.record(
        PAYMENT_STUCK,
        WARNING,
        String.valueOf(payment.getId()),
        "an inbound payment has been in %s since %s"
            .formatted(payment.getStatus(), payment.getStatusChangedAt()));
  }
}
