package ee.tuleva.onboarding.savings.fund.report;

import static com.microtripit.mandrillapp.lutung.view.MandrillMessage.Recipient.Type.CC;
import static com.microtripit.mandrillapp.lutung.view.MandrillMessage.Recipient.Type.TO;
import static ee.tuleva.onboarding.investment.JobRunSchedule.TIMEZONE;
import static ee.tuleva.onboarding.notification.OperationsNotificationService.Channel.SAVINGS;
import static ee.tuleva.onboarding.tulevafund.TulevaFund.TKF100;
import static java.math.RoundingMode.UNNECESSARY;

import com.microtripit.mandrillapp.lutung.view.MandrillMessage;
import com.microtripit.mandrillapp.lutung.view.MandrillMessage.MessageContent;
import com.microtripit.mandrillapp.lutung.view.MandrillMessage.Recipient;
import ee.tuleva.onboarding.deadline.PublicHolidays;
import ee.tuleva.onboarding.notification.OperationsNotificationService;
import ee.tuleva.onboarding.notification.email.EmailService;
import ee.tuleva.onboarding.savings.fund.notification.TrusteeReportSentEvent;
import java.time.Clock;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.Base64;
import java.util.List;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.context.annotation.Profile;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionOperations;

@Component
@RequiredArgsConstructor
@Slf4j
@Profile("production")
class TrusteeReportJob {

  private static final DateTimeFormatter DATE_FORMAT = DateTimeFormatter.ofPattern("dd.MM.yyyy");
  private static final ZoneId TALLINN = ZoneId.of(TIMEZONE);
  private static final LocalTime SENDS_FROM = LocalTime.of(16, 15);
  private static final LocalTime WAITING_LINE_UNTIL = LocalTime.of(16, 20);
  private static final LocalTime ALERT_FROM = LocalTime.of(17, 45);
  private static final LocalTime ALERT_UNTIL = LocalTime.of(17, 50);
  private static final String EMAIL_FAILED = "the e-mail to SEB failed";

  private final TrusteeReportRepository repository;
  private final TrusteeReportCsvGenerator csvGenerator;
  private final EmailService emailService;
  private final PublicHolidays publicHolidays;
  private final ApplicationEventPublisher eventPublisher;
  private final OperationsNotificationService notificationService;
  private final TrusteeReportReadiness readiness;
  private final TrusteeReportSends sends;
  private final TransactionOperations transactionOperations;
  private final Clock clock;

  @Scheduled(cron = "0 */5 16-23 * * *", zone = TIMEZONE)
  @SchedulerLock(name = "TrusteeReportJob", lockAtMostFor = "4m", lockAtLeastFor = "1m")
  public void sendReport() {
    var now = clock.instant().atZone(TALLINN);
    var today = now.toLocalDate();
    if (!publicHolidays.isWorkingDay(today)
        || now.toLocalTime().isBefore(SENDS_FROM)
        || sends.isSentFor(today)) {
      return;
    }
    readiness
        .whatIsMissing(today)
        .or(() -> send(today))
        .ifPresent(cause -> waiting(today, now.toLocalTime(), cause));
  }

  private Optional<String> send(LocalDate today) {
    var rows = repository.findAll();
    var latestRow = rows.getFirst();
    try {
      transactionOperations.executeWithoutResult(
          transaction -> recordAndEmail(today, rows, latestRow));
    } catch (DuplicateKeyException e) {
      log.info("Trustee report already sent by another run: date={}", today);
      return Optional.empty();
    } catch (TrusteeReportEmailFailedException e) {
      log.error("Trustee report email failed, retried on the next run: date={}", today);
      return Optional.of(EMAIL_FAILED);
    }

    log.info("Trustee report sent: date={}, rows={}", today, rows.size());
    eventPublisher.publishEvent(
        new TrusteeReportSentEvent(
            today,
            rows.size(),
            latestRow.nav().stripTrailingZeros().setScale(TKF100.getNavScale(), UNNECESSARY),
            latestRow.issuedUnits(),
            latestRow.issuedAmount(),
            latestRow.redeemedUnits(),
            latestRow.redeemedAmount(),
            latestRow.totalOutstandingUnits()));
    return Optional.empty();
  }

  private void recordAndEmail(
      LocalDate today, List<TrusteeReportRow> rows, TrusteeReportRow latestRow) {
    sends.record(new TrusteeReportSend(today, clock.instant(), rows.size(), latestRow.nav()));
    if (!emailedToSeb(today, rows)) {
      throw new TrusteeReportEmailFailedException(today);
    }
  }

  private boolean emailedToSeb(LocalDate today, List<TrusteeReportRow> rows) {
    try {
      return emailService.sendSystemEmail(buildMessage(today, csvGenerator.generate(rows)));
    } catch (RuntimeException e) {
      log.error("Trustee report email threw: date={}", today, e);
      return false;
    }
  }

  private void waiting(LocalDate today, LocalTime now, String cause) {
    log.info("Trustee report waits: date={}, cause={}", today, cause);
    if (isWithin(now, SENDS_FROM, WAITING_LINE_UNTIL)) {
      notificationService.sendMessage(
          """
          ⏳ TKF100 unit register extract to SEB waits: date=%s
          Cause: %s
          It goes out within 5 minutes once the cause is gone, for example once the held NAV is released."""
              .formatted(today, cause),
          SAVINGS);
    } else if (isWithin(now, ALERT_FROM, ALERT_UNTIL)) {
      notificationService.sendMessage(
          """
          🔴 TKF100 unit register extract has not reached SEB by 17:45: date=%s
          Cause: %s
          Action: release the held NAV or remove the cause; the extract is retried every 5 minutes until 23:55; after that the next working day's extract carries this day's rows."""
              .formatted(today, cause),
          SAVINGS);
    }
  }

  private static boolean isWithin(LocalTime now, LocalTime from, LocalTime until) {
    return !now.isBefore(from) && now.isBefore(until);
  }

  private static class TrusteeReportEmailFailedException extends RuntimeException {
    TrusteeReportEmailFailedException(LocalDate reportDate) {
      super("Trustee report email failed: date=" + reportDate);
    }
  }

  private MandrillMessage buildMessage(LocalDate reportDate, byte[] csvBytes) {
    var message = new MandrillMessage();
    message.setFromEmail("funds@tuleva.ee");
    message.setFromName("Tuleva");
    message.setSubject("TKF100 osakute registri väljavõte " + reportDate.format(DATE_FORMAT));
    message.setHtml(
        """
        <p>Tere,</p>
        <p>Manuses on Tuleva Täiendava Kogumisfondi (TKF100) osakute registri väljavõte.</p>
        <p>See on automaatne kiri.</p>
        <p>Lugupidamisega,<br>Tuleva robot</p>
        """);
    message.setTo(buildRecipients());
    message.setAttachments(List.of(buildAttachment(reportDate, csvBytes)));
    return message;
  }

  private List<Recipient> buildRecipients() {
    var to = new Recipient();
    to.setEmail("trustee@seb.ee");
    to.setType(TO);

    var ccFunds = new Recipient();
    ccFunds.setEmail("funds@tuleva.ee");
    ccFunds.setType(CC);

    var ccCompliance = new Recipient();
    ccCompliance.setEmail("compliance@tuleva.ee");
    ccCompliance.setType(CC);

    var ccErko = new Recipient();
    ccErko.setEmail("erko.risthein@tuleva.ee");
    ccErko.setType(CC);

    return List.of(to, ccFunds, ccCompliance, ccErko);
  }

  private MessageContent buildAttachment(LocalDate reportDate, byte[] csvBytes) {
    var attachment = new MessageContent();
    attachment.setName("TKF100_osakute_registri_valjavote_" + reportDate + ".csv");
    attachment.setType("text/csv");
    attachment.setContent(Base64.getEncoder().encodeToString(csvBytes));
    return attachment;
  }
}
