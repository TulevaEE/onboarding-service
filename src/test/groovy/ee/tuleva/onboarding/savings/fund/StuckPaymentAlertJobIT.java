package ee.tuleva.onboarding.savings.fund;

import static ee.tuleva.onboarding.banking.check.payment.PaymentCheckSeverity.WARNING;
import static ee.tuleva.onboarding.banking.check.payment.PaymentCheckType.PAYMENT_NOT_RESERVED;
import static ee.tuleva.onboarding.savings.SavingFundPayment.Status.RESERVED;
import static ee.tuleva.onboarding.savings.SavingFundPayment.Status.VERIFIED;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

import ee.tuleva.onboarding.banking.check.payment.PaymentCheckService;
import ee.tuleva.onboarding.deadline.PublicHolidays;
import ee.tuleva.onboarding.savings.SavingFundPayment;
import ee.tuleva.onboarding.savings.SavingFundPayment.Status;
import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

@DataJpaTest
@Import({
  SavingFundPaymentRepository.class,
  StuckPaymentAlertJob.class,
  PaymentReservationFilterService.class,
  PublicHolidays.class,
  StuckPaymentAlertJobIT.FixedClock.class
})
class StuckPaymentAlertJobIT {

  private static final Instant WEDNESDAY_AT_FIVE_PM_TALLINN = Instant.parse("2025-10-01T14:00:00Z");
  private static final Instant WEDNESDAY_CUTOFF = Instant.parse("2025-10-01T13:00:00Z");
  private static final Instant TUESDAY_CUTOFF = Instant.parse("2025-09-30T13:00:00Z");

  @TestConfiguration
  static class FixedClock {
    @Bean
    Clock clock() {
      return Clock.fixed(WEDNESDAY_AT_FIVE_PM_TALLINN, ZoneOffset.UTC);
    }
  }

  @Autowired StuckPaymentAlertJob job;
  @Autowired SavingFundPaymentRepository repository;
  @Autowired NamedParameterJdbcTemplate jdbcTemplate;
  @MockitoBean PaymentCheckService paymentCheckService;

  @Test
  void aVerifiedPaymentReceivedBeforeTodaysCutoffAndNeverReservedRaisesAWarning() {
    var notReserved =
        payment("1", VERIFIED, WEDNESDAY_CUTOFF.minusSeconds(3600), TUESDAY_CUTOFF.plusSeconds(60));

    job.runJob();

    verify(paymentCheckService)
        .record(
            PAYMENT_NOT_RESERVED,
            WARNING,
            notReserved.toString(),
            "an inbound payment received before the 2025-10-01T13:00:00Z cutoff has been in"
                + " VERIFIED since 2025-09-30T13:01:00Z and is not reserved for issuing");
  }

  @Test
  void aVerifiedPaymentReceivedAfterTodaysCutoffWaitsForTomorrowWithoutAWarning() {
    payment("2", VERIFIED, WEDNESDAY_CUTOFF.plusSeconds(60), WEDNESDAY_CUTOFF.plusSeconds(120));

    job.runJob();

    verify(paymentCheckService, never())
        .record(eq(PAYMENT_NOT_RESERVED), any(), anyString(), any());
  }

  @Test
  void aVerifiedPaymentVerifiedLessThanHalfAnHourAgoGetsItsMinuteToBeReservedWithoutAWarning() {
    payment(
        "4",
        VERIFIED,
        WEDNESDAY_CUTOFF.minusSeconds(3600),
        WEDNESDAY_AT_FIVE_PM_TALLINN.minusSeconds(60));

    job.runJob();

    verify(paymentCheckService, never())
        .record(eq(PAYMENT_NOT_RESERVED), any(), anyString(), any());
  }

  @Test
  void aCancelledVerifiedPaymentWaitsForItsReturnWithoutAWarning() {
    var cancelled =
        payment("5", VERIFIED, WEDNESDAY_CUTOFF.minusSeconds(3600), TUESDAY_CUTOFF.plusSeconds(60));
    jdbcTemplate.update(
        "update saving_fund_payment set cancelled_at=:cancelled_at where id=:id",
        Map.of("id", cancelled, "cancelled_at", Timestamp.from(WEDNESDAY_CUTOFF)));

    job.runJob();

    verify(paymentCheckService, never())
        .record(eq(PAYMENT_NOT_RESERVED), any(), anyString(), any());
  }

  @Test
  void aPaymentThatWasReservedClearsTheWarning() {
    payment("3", RESERVED, WEDNESDAY_CUTOFF.minusSeconds(3600), TUESDAY_CUTOFF.plusSeconds(60));

    job.runJob();

    verify(paymentCheckService, never())
        .record(eq(PAYMENT_NOT_RESERVED), any(), anyString(), any());
  }

  private UUID payment(
      String externalId, Status status, Instant receivedBefore, Instant statusChangedAt) {
    var id =
        repository.savePaymentData(
            SavingFundPayment.builder()
                .amount(new BigDecimal("100.00"))
                .description("synthetic")
                .externalId(externalId)
                .build());
    jdbcTemplate.update(
        "update saving_fund_payment set status=:status, received_before=:received_before,"
            + " status_changed_at=:status_changed_at where id=:id",
        Map.of(
            "id",
            id,
            "status",
            status.name(),
            "received_before",
            Timestamp.from(receivedBefore),
            "status_changed_at",
            Timestamp.from(statusChangedAt)));
    return id;
  }
}
