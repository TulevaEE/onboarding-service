package ee.tuleva.onboarding.savings.fund;

import static ee.tuleva.onboarding.banking.check.payment.PaymentCheckSeverity.WARNING;
import static ee.tuleva.onboarding.banking.check.payment.PaymentCheckType.PAYMENT_NOT_RESERVED;
import static ee.tuleva.onboarding.notification.OperationsNotificationService.Channel.INVESTMENT;
import static ee.tuleva.onboarding.savings.SavingFundPayment.Status.VERIFIED;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.springframework.transaction.annotation.Propagation.NOT_SUPPORTED;

import ee.tuleva.onboarding.banking.check.payment.PaymentCheckEvent;
import ee.tuleva.onboarding.banking.check.payment.PaymentCheckEventRepository;
import ee.tuleva.onboarding.banking.check.payment.PaymentCheckService;
import ee.tuleva.onboarding.deadline.PublicHolidays;
import ee.tuleva.onboarding.notification.OperationsNotificationService;
import ee.tuleva.onboarding.savings.SavingFundPayment;
import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.transaction.annotation.Transactional;

@DataJpaTest
@Transactional(propagation = NOT_SUPPORTED)
@Import({
  SavingFundPaymentRepository.class,
  StuckPaymentAlertJob.class,
  PaymentReservationFilterService.class,
  PublicHolidays.class,
  PaymentCheckService.class,
  StuckPaymentAlertJobRepeatIT.FixedClock.class
})
class StuckPaymentAlertJobRepeatIT {

  private static final Instant WEDNESDAY_AT_FIVE_PM_TALLINN = Instant.parse("2025-10-01T14:00:00Z");
  private static final Instant WEDNESDAY_CUTOFF = Instant.parse("2025-10-01T13:00:00Z");

  @TestConfiguration
  static class FixedClock {
    @Bean
    Clock clock() {
      return Clock.fixed(WEDNESDAY_AT_FIVE_PM_TALLINN, ZoneOffset.UTC);
    }
  }

  @Autowired StuckPaymentAlertJob job;
  @Autowired SavingFundPaymentRepository repository;
  @Autowired PaymentCheckEventRepository paymentCheckEventRepository;
  @Autowired NamedParameterJdbcTemplate jdbcTemplate;
  @MockitoBean OperationsNotificationService notificationService;

  private UUID paymentId;

  @AfterEach
  void cleanUp() {
    paymentCheckEventRepository.deleteAll();
    jdbcTemplate.update("delete from saving_fund_payment where id=:id", Map.of("id", paymentId));
  }

  @Test
  void aPaymentLeftUnreservedIsAnnouncedOnceAndNotAgainEveryQuarterHour() {
    paymentId = verifiedPaymentReceivedBeforeTheCutoff();

    job.runJob();
    job.runJob();
    job.runJob();

    verify(notificationService, times(1)).sendMessage(anyString(), eq(INVESTMENT));
    assertThat(paymentCheckEventRepository.findAll())
        .singleElement()
        .usingRecursiveComparison()
        .ignoringFields("id")
        .isEqualTo(
            PaymentCheckEvent.builder()
                .checkType(PAYMENT_NOT_RESERVED)
                .severity(WARNING)
                .externalKey(paymentId.toString())
                .detail(
                    "an inbound payment received before the 2025-10-01 16:00 cutoff has been in"
                        + " VERIFIED since 2025-10-01 15:00 and is not reserved for issuing")
                .alertFailed(false)
                .createdAt(WEDNESDAY_AT_FIVE_PM_TALLINN)
                .lastSeenAt(WEDNESDAY_AT_FIVE_PM_TALLINN)
                .build());
  }

  private UUID verifiedPaymentReceivedBeforeTheCutoff() {
    var id =
        repository.savePaymentData(
            SavingFundPayment.builder()
                .amount(new BigDecimal("100.00"))
                .description("synthetic")
                .externalId("repeat-1")
                .build());
    jdbcTemplate.update(
        "update saving_fund_payment set status=:status, received_before=:received_before,"
            + " status_changed_at=:status_changed_at where id=:id",
        Map.of(
            "id",
            id,
            "status",
            VERIFIED.name(),
            "received_before",
            Timestamp.from(WEDNESDAY_CUTOFF.minusSeconds(3600)),
            "status_changed_at",
            Timestamp.from(WEDNESDAY_CUTOFF.minusSeconds(3600))));
    return id;
  }
}
