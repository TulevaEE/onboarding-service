package ee.tuleva.onboarding.savings.fund;

import static ee.tuleva.onboarding.banking.check.payment.PaymentCheckSeverity.WARNING;
import static ee.tuleva.onboarding.banking.check.payment.PaymentCheckType.PAYMENT_NOT_RESERVED;
import static ee.tuleva.onboarding.banking.check.payment.PaymentCheckType.PAYMENT_STUCK;
import static ee.tuleva.onboarding.savings.SavingFundPayment.Status.RECEIVED;
import static ee.tuleva.onboarding.savings.SavingFundPayment.Status.TO_BE_RETURNED;
import static ee.tuleva.onboarding.savings.SavingFundPayment.Status.VERIFIED;
import static java.util.Objects.requireNonNull;

import ee.tuleva.onboarding.banking.check.payment.PaymentCheckService;
import ee.tuleva.onboarding.banking.check.payment.PaymentCheckType;
import ee.tuleva.onboarding.savings.SavingFundPayment;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.function.Consumer;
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

  private static final Duration STUCK_THRESHOLD = Duration.ofMinutes(30);
  private static final DateTimeFormatter TALLINN_MINUTES =
      DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm").withZone(ZoneId.of("Europe/Tallinn"));

  @Scheduled(cron = "0 */15 * * * *", zone = "Europe/Tallinn")
  @SchedulerLock(name = "StuckPaymentAlertJob_runJob", lockAtMostFor = "5m", lockAtLeastFor = "1m")
  public void runJob() {
    var stuckSince = Instant.now(clock).minus(STUCK_THRESHOLD);
    runIsolated(PAYMENT_STUCK, () -> alertStuckPayments(stuckSince));
    runIsolated(PAYMENT_NOT_RESERVED, () -> alertUnreservedPayments(stuckSince));
  }

  private void alertStuckPayments(Instant stuckSince) {
    paymentRepository
        .findStuckPayments(stuckSince, RECEIVED, TO_BE_RETURNED)
        .forEach(payment -> alertIsolated(payment, this::alert));
  }

  private void alertUnreservedPayments(Instant stuckSince) {
    var cutoff = reservationFilter.latestCutoff(stuckSince);
    paymentRepository.findPaymentsWithStatus(VERIFIED).stream()
        .filter(
            payment ->
                payment.isDueForReservationBy(cutoff) && payment.hasKeptStatusSince(stuckSince))
        .forEach(
            payment -> alertIsolated(payment, unreserved -> alertNotReserved(unreserved, cutoff)));
  }

  private void runIsolated(PaymentCheckType checkType, Runnable check) {
    try {
      check.run();
    } catch (RuntimeException e) {
      log.error("Stuck payment check could not run: checkType={}", checkType, e);
    }
  }

  private void alertIsolated(SavingFundPayment payment, Consumer<SavingFundPayment> alert) {
    try {
      alert.accept(payment);
    } catch (RuntimeException e) {
      log.error("Stuck payment alert failed: paymentId={}", payment.getId(), e);
    }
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
    var statusChangedAt =
        requireNonNull(
            payment.getStatusChangedAt(), "Missing statusChangedAt: paymentId=" + payment.getId());
    log.error(
        "Savings fund payment not reserved for issuing: paymentId={}, status={}, amount={} EUR,"
            + " receivedBefore={}, cutoff={}, statusChangedAt={}",
        payment.getId(),
        payment.getStatus(),
        payment.getAmount(),
        payment.getReceivedBefore(),
        cutoff,
        statusChangedAt);
    paymentCheckService.record(
        PAYMENT_NOT_RESERVED,
        WARNING,
        String.valueOf(payment.getId()),
        "an inbound payment received before the %s cutoff has been in %s since %s and is not reserved for issuing"
            .formatted(
                TALLINN_MINUTES.format(cutoff),
                payment.getStatus(),
                TALLINN_MINUTES.format(statusChangedAt)));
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
