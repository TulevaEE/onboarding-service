package ee.tuleva.onboarding.notification.email.firstpayment;

import static ee.tuleva.onboarding.notification.email.EmailType.THIRD_PILLAR_PAYMENT_ARRIVED;

import ee.tuleva.onboarding.auth.principal.Names;
import ee.tuleva.onboarding.notification.email.EmailPersistenceService;
import ee.tuleva.onboarding.notification.email.EmailService;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

@Service
@RequiredArgsConstructor
@Slf4j
public class ThirdPillarPaymentArrivedEmailService {

  private static final DateTimeFormatter PAYMENT_DATE_FORMAT =
      DateTimeFormatter.ofPattern("dd.MM.yyyy");
  private static final String LOG_IN_NUDGE = "nudge_log_in";

  private final ThirdPillarPaymentArrivedClaims claims;
  private final EmailService emailService;
  private final EmailPersistenceService emailPersistenceService;

  public boolean send(FirstThirdPillarPayment payment) {
    if (!claims.claim(payment.personalCode())) {
      return false;
    }

    String templateName = THIRD_PILLAR_PAYMENT_ARRIVED.getTemplateName(payment.emailLanguage());
    var message =
        emailService.newMandrillMessage(
            payment.getEmail(),
            templateName,
            mergeVars(payment),
            List.of("third_pillar_payment_arrived", LOG_IN_NUDGE));

    return emailService
        .sendFromBackgroundJob(message, templateName)
        .map(
            response -> {
              emailPersistenceService.save(
                  payment,
                  response.getId(),
                  THIRD_PILLAR_PAYMENT_ARRIVED,
                  response.getStatus(),
                  LOG_IN_NUDGE);
              return true;
            })
        .orElseGet(
            () -> {
              log.error(
                  "Payment arrived email failed to send, keeping claim: personalCode={}",
                  payment.personalCode());
              return false;
            });
  }

  private static Map<String, Object> mergeVars(FirstThirdPillarPayment payment) {
    return Map.of(
        "fname", Names.formatted(payment.getFirstName()),
        "lname", Names.formatted(payment.getLastName()),
        "paymentDate", payment.firstPaymentDate().format(PAYMENT_DATE_FORMAT));
  }
}
