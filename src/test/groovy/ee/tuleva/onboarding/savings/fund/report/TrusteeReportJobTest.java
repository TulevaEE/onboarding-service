package ee.tuleva.onboarding.savings.fund.report;

import static com.microtripit.mandrillapp.lutung.view.MandrillMessage.Recipient.Type.CC;
import static com.microtripit.mandrillapp.lutung.view.MandrillMessage.Recipient.Type.TO;
import static ee.tuleva.onboarding.notification.OperationsNotificationService.Channel.SAVINGS;
import static java.math.BigDecimal.ONE;
import static java.math.BigDecimal.ZERO;
import static java.nio.charset.StandardCharsets.UTF_8;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.then;
import static org.mockito.BDDMockito.willThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verifyNoInteractions;

import com.microtripit.mandrillapp.lutung.view.MandrillMessage;
import ee.tuleva.onboarding.deadline.PublicHolidays;
import ee.tuleva.onboarding.notification.OperationsNotificationService;
import ee.tuleva.onboarding.notification.email.EmailDeliveryException;
import ee.tuleva.onboarding.notification.email.EmailService;
import ee.tuleva.onboarding.savings.fund.notification.TrusteeReportSentEvent;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.Base64;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.transaction.support.TransactionOperations;

@ExtendWith(MockitoExtension.class)
class TrusteeReportJobTest {

  private static final ZoneId TALLINN = ZoneId.of("Europe/Tallinn");
  private static final LocalDate WORKING_DAY = LocalDate.of(2020, 1, 2);
  private static final String NAV_NOT_PUBLIC =
      "the TKF100 NAV of 2019-12-31 is not in index_values";

  @Mock private TrusteeReportRepository repository;
  @Mock private TrusteeReportCsvGenerator csvGenerator;
  @Mock private EmailService emailService;
  @Mock private ApplicationEventPublisher eventPublisher;
  @Mock private OperationsNotificationService notificationService;
  @Mock private TrusteeReportReadiness readiness;
  @Mock private TrusteeReportSends sends;

  private TrusteeReportJob jobAt(LocalDate date, LocalTime timeInTallinn) {
    var clock =
        Clock.fixed(LocalDateTime.of(date, timeInTallinn).atZone(TALLINN).toInstant(), TALLINN);
    return new TrusteeReportJob(
        repository,
        csvGenerator,
        emailService,
        new PublicHolidays(),
        eventPublisher,
        notificationService,
        readiness,
        sends,
        TransactionOperations.withoutTransaction(),
        clock);
  }

  @Test
  void sendsTheExtractAt1615_whenTheDaysNavIssuingAndRedemptionsAreDone() {
    var rows =
        List.of(
            row(WORKING_DAY, ONE, ZERO),
            row(WORKING_DAY.minusDays(1), new BigDecimal("999"), new BigDecimal("999")));
    var csvBytes = "csv-content".getBytes(UTF_8);
    given(readiness.whatIsMissing(WORKING_DAY)).willReturn(Optional.empty());
    given(repository.findAll()).willReturn(rows);
    given(csvGenerator.generate(rows)).willReturn(csvBytes);
    given(emailService.sendSystemEmail(any())).willReturn(true);
    var job = jobAt(WORKING_DAY, LocalTime.of(16, 15));

    job.sendReport();

    var messageCaptor = ArgumentCaptor.forClass(MandrillMessage.class);
    then(emailService).should().sendSystemEmail(messageCaptor.capture());
    var message = messageCaptor.getValue();
    assertThat(message.getFromEmail()).isEqualTo("funds@tuleva.ee");
    assertThat(message.getSubject()).isEqualTo("TKF100 osakute registri väljavõte 02.01.2020");
    var recipients = message.getTo();
    assertThat(recipients).hasSize(4);
    assertThat(recipients.get(0).getEmail()).isEqualTo("trustee@seb.ee");
    assertThat(recipients.get(0).getType()).isEqualTo(TO);
    assertThat(recipients.get(1).getType()).isEqualTo(CC);
    var attachment = message.getAttachments().getFirst();
    assertThat(attachment.getName()).isEqualTo("TKF100_osakute_registri_valjavote_2020-01-02.csv");
    assertThat(Base64.getDecoder().decode(attachment.getContent())).isEqualTo(csvBytes);
    then(sends)
        .should()
        .record(
            new TrusteeReportSend(
                WORKING_DAY,
                LocalDateTime.of(WORKING_DAY, LocalTime.of(16, 15)).atZone(TALLINN).toInstant(),
                2,
                ONE));
    then(eventPublisher)
        .should()
        .publishEvent(
            new TrusteeReportSentEvent(
                WORKING_DAY, 2, new BigDecimal("1.0000"), ZERO, ZERO, ZERO, ZERO, ZERO));
    then(notificationService).shouldHaveNoInteractions();
  }

  @Test
  void waitsAndPostsOneLineAt1615_whileTheDaysNavIsHeld() {
    given(readiness.whatIsMissing(WORKING_DAY)).willReturn(Optional.of(NAV_NOT_PUBLIC));

    jobAt(WORKING_DAY, LocalTime.of(16, 15)).sendReport();

    verifyNoInteractions(emailService, eventPublisher);
    then(notificationService)
        .should()
        .sendMessage(
            """
            ⏳ TKF100 unit register extract to SEB waits: date=2020-01-02
            Cause: the TKF100 NAV of 2019-12-31 is not in index_values
            It goes out within 5 minutes once the cause is gone, for example once the held NAV is released.""",
            SAVINGS);
  }

  @Test
  void keepsWaitingQuietly_between1615And1745() {
    given(readiness.whatIsMissing(WORKING_DAY)).willReturn(Optional.of(NAV_NOT_PUBLIC));

    jobAt(WORKING_DAY, LocalTime.of(16, 30)).sendReport();

    verifyNoInteractions(emailService, eventPublisher, notificationService);
  }

  @Test
  void alertsAt1745_whenTheExtractHasStillNotGone() {
    given(readiness.whatIsMissing(WORKING_DAY)).willReturn(Optional.of(NAV_NOT_PUBLIC));

    jobAt(WORKING_DAY, LocalTime.of(17, 45)).sendReport();

    then(notificationService)
        .should()
        .sendMessage(
            """
            🔴 TKF100 unit register extract has not reached SEB by 17:45: date=2020-01-02
            Cause: the TKF100 NAV of 2019-12-31 is not in index_values
            Action: release the held NAV or remove the cause; the extract is retried every 5 minutes until 23:55; after that the next working day's extract carries this day's rows.""",
            SAVINGS);
  }

  @Test
  void sendsLate_onTheFirstRunAfterTheCauseIsGone() {
    var rows = List.of(row(WORKING_DAY, ONE, ZERO));
    given(readiness.whatIsMissing(WORKING_DAY)).willReturn(Optional.empty());
    given(repository.findAll()).willReturn(rows);
    given(csvGenerator.generate(rows)).willReturn(new byte[0]);
    given(emailService.sendSystemEmail(any())).willReturn(true);

    jobAt(WORKING_DAY, LocalTime.of(18, 5)).sendReport();

    then(eventPublisher).should().publishEvent(any(TrusteeReportSentEvent.class));
  }

  @Test
  void sendsNothingMore_onceTheDaysExtractHasGone() {
    given(sends.isSentFor(WORKING_DAY)).willReturn(true);

    jobAt(WORKING_DAY, LocalTime.of(16, 20)).sendReport();

    verifyNoInteractions(readiness, emailService, eventPublisher, notificationService);
  }

  @Test
  void sendsNothing_whenAnotherInstanceRecordedTheDaysExtractFirst() {
    var rows = List.of(row(WORKING_DAY, ONE, ZERO));
    given(readiness.whatIsMissing(WORKING_DAY)).willReturn(Optional.empty());
    given(repository.findAll()).willReturn(rows);
    willThrow(new DuplicateKeyException("trustee_report_sent_pkey")).given(sends).record(any());

    jobAt(WORKING_DAY, LocalTime.of(16, 15)).sendReport();

    verifyNoInteractions(emailService, eventPublisher, notificationService);
  }

  @Test
  void waits_whenTheEmailToSebFails_andSaysSoAt1615() {
    var rows = List.of(row(WORKING_DAY, ONE, ZERO));
    given(readiness.whatIsMissing(WORKING_DAY)).willReturn(Optional.empty());
    given(repository.findAll()).willReturn(rows);
    given(csvGenerator.generate(rows)).willReturn(new byte[0]);
    given(emailService.sendSystemEmail(any())).willReturn(false);

    jobAt(WORKING_DAY, LocalTime.of(16, 15)).sendReport();

    then(eventPublisher).should(never()).publishEvent(any(TrusteeReportSentEvent.class));
    then(notificationService)
        .should()
        .sendMessage(
            """
            ⏳ TKF100 unit register extract to SEB waits: date=2020-01-02
            Cause: the e-mail to SEB failed
            It goes out within 5 minutes once the cause is gone, for example once the held NAV is released.""",
            SAVINGS);
  }

  @Test
  void waits_whenMandrillRejectsTheEmailToSeb_andAlertsAt1745() {
    var rows = List.of(row(WORKING_DAY, ONE, ZERO));
    given(readiness.whatIsMissing(WORKING_DAY)).willReturn(Optional.empty());
    given(repository.findAll()).willReturn(rows);
    given(csvGenerator.generate(rows)).willReturn(new byte[0]);
    given(emailService.sendSystemEmail(any()))
        .willThrow(new EmailDeliveryException("Mandrill rejected the recipient"));

    jobAt(WORKING_DAY, LocalTime.of(17, 45)).sendReport();

    then(eventPublisher).should(never()).publishEvent(any(TrusteeReportSentEvent.class));
    then(notificationService)
        .should()
        .sendMessage(
            """
            🔴 TKF100 unit register extract has not reached SEB by 17:45: date=2020-01-02
            Cause: the e-mail to SEB failed
            Action: release the held NAV or remove the cause; the extract is retried every 5 minutes until 23:55; after that the next working day's extract carries this day's rows.""",
            SAVINGS);
  }

  @Test
  void doesNothingBefore1615() {
    jobAt(WORKING_DAY, LocalTime.of(16, 10)).sendReport();

    verifyNoInteractions(readiness, sends, emailService, eventPublisher, notificationService);
  }

  @Test
  void skipsTheWeekend() {
    jobAt(LocalDate.of(2020, 1, 4), LocalTime.of(16, 15)).sendReport();

    verifyNoInteractions(readiness, sends, emailService, eventPublisher);
  }

  @Test
  void skipsAPublicHoliday() {
    jobAt(LocalDate.of(2020, 1, 1), LocalTime.of(16, 15)).sendReport();

    verifyNoInteractions(readiness, sends, emailService, eventPublisher);
  }

  private static TrusteeReportRow row(LocalDate reportDate, BigDecimal nav, BigDecimal units) {
    return TrusteeReportRow.builder()
        .reportDate(reportDate)
        .nav(nav)
        .issuedUnits(units)
        .issuedAmount(units)
        .redeemedUnits(units)
        .redeemedAmount(units)
        .totalOutstandingUnits(units)
        .build();
  }
}
