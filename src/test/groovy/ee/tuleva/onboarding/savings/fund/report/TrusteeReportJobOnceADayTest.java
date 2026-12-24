package ee.tuleva.onboarding.savings.fund.report;

import static java.math.BigDecimal.ONE;
import static java.math.BigDecimal.ZERO;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.then;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.springframework.transaction.annotation.Propagation.NOT_SUPPORTED;

import ee.tuleva.onboarding.deadline.PublicHolidays;
import ee.tuleva.onboarding.notification.OperationsNotificationService;
import ee.tuleva.onboarding.notification.email.EmailService;
import java.time.Clock;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.jdbc.test.autoconfigure.JdbcTest;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

@JdbcTest
@Import(TrusteeReportSends.class)
@Transactional(propagation = NOT_SUPPORTED)
class TrusteeReportJobOnceADayTest {

  private static final ZoneId TALLINN = ZoneId.of("Europe/Tallinn");
  private static final LocalDate WORKING_DAY = LocalDate.of(2026, 11, 27);

  @Autowired private TrusteeReportSends sends;
  @Autowired private PlatformTransactionManager transactionManager;
  @Autowired private JdbcClient jdbcClient;

  private final TrusteeReportRepository repository = mock(TrusteeReportRepository.class);
  private final TrusteeReportReadiness readiness = mock(TrusteeReportReadiness.class);
  private final EmailService emailService = mock(EmailService.class);

  @AfterEach
  void cleanUp() {
    jdbcClient.sql("DELETE FROM trustee_report_sent").update();
  }

  @Test
  void aFailedEmailLeavesTheDayUnsent_soTheNextRunSendsIt_andTheRunAfterThatSendsNothing() {
    given(readiness.whatIsMissing(WORKING_DAY)).willReturn(Optional.empty());
    given(repository.findAll()).willReturn(List.of(row()));
    given(emailService.sendSystemEmail(any())).willReturn(false).willReturn(true);

    jobAt(LocalTime.of(16, 15)).sendReport();
    assertThat(sends.isSentFor(WORKING_DAY)).isFalse();

    jobAt(LocalTime.of(16, 20)).sendReport();
    assertThat(sends.isSentFor(WORKING_DAY)).isTrue();

    jobAt(LocalTime.of(16, 25)).sendReport();
    then(emailService).should(times(2)).sendSystemEmail(any());
  }

  private TrusteeReportJob jobAt(LocalTime timeInTallinn) {
    var clock =
        Clock.fixed(
            LocalDateTime.of(WORKING_DAY, timeInTallinn).atZone(TALLINN).toInstant(), TALLINN);
    return new TrusteeReportJob(
        repository,
        new TrusteeReportCsvGenerator(),
        emailService,
        new PublicHolidays(),
        mock(ApplicationEventPublisher.class),
        mock(OperationsNotificationService.class),
        readiness,
        sends,
        new TransactionTemplate(transactionManager),
        clock);
  }

  private static TrusteeReportRow row() {
    return TrusteeReportRow.builder()
        .reportDate(WORKING_DAY)
        .nav(ONE)
        .issuedUnits(ZERO)
        .issuedAmount(ZERO)
        .redeemedUnits(ZERO)
        .redeemedAmount(ZERO)
        .totalOutstandingUnits(ZERO)
        .build();
  }
}
