package ee.tuleva.onboarding.notification.email.firstpayment;

import static ee.tuleva.onboarding.notification.email.EmailType.THIRD_PILLAR_PAYMENT_ARRIVED;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

import com.microtripit.mandrillapp.lutung.view.MandrillMessage;
import com.microtripit.mandrillapp.lutung.view.MandrillMessageStatus;
import ee.tuleva.onboarding.notification.email.EmailPersistenceService;
import ee.tuleva.onboarding.notification.email.EmailService;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class ThirdPillarPaymentArrivedEmailServiceTest {

  private static final String PERSONAL_CODE = TestPersonalCodes.withValidChecksum("3860101000");
  private static final LocalDate PAYMENT_DATE = LocalDate.parse("2026-08-16");

  private final ThirdPillarPaymentArrivedClaims claims =
      mock(ThirdPillarPaymentArrivedClaims.class);
  private final EmailService emailService = mock(EmailService.class);
  private final EmailPersistenceService emailPersistenceService =
      mock(EmailPersistenceService.class);
  private final ThirdPillarPaymentArrivedEmailService service =
      new ThirdPillarPaymentArrivedEmailService(claims, emailService, emailPersistenceService);

  @BeforeEach
  void setUp() {
    given(claims.claim(PERSONAL_CODE)).willReturn(true);
    given(emailService.newMandrillMessage(any(), any(), any(), any()))
        .willReturn(new MandrillMessage());
    given(emailService.sendFromBackgroundJob(any(), any())).willReturn(Optional.empty());
  }

  private static FirstThirdPillarPayment payment() {
    return new FirstThirdPillarPayment(
        PERSONAL_CODE,
        "First",
        "Last",
        "first.last@example.com",
        "EST",
        new BigDecimal("100.00"),
        PAYMENT_DATE);
  }

  @Test
  void saysThePaymentArrivedAndOnlyAsksToLogIn() {
    var response = mock(MandrillMessageStatus.class);
    given(response.getId()).willReturn("mandrill-id");
    given(response.getStatus()).willReturn("sent");
    given(emailService.sendFromBackgroundJob(any(), any())).willReturn(Optional.of(response));

    assertThat(service.send(payment())).isTrue();

    verify(emailService)
        .newMandrillMessage(
            "first.last@example.com",
            "third_pillar_payment_arrived_et",
            Map.of("fname", "First", "lname", "Last", "paymentDate", "16.08.2026"),
            List.of("third_pillar_payment_arrived", "nudge_log_in"));
    verify(emailPersistenceService)
        .save(payment(), "mandrill-id", THIRD_PILLAR_PAYMENT_ARRIVED, "sent", "nudge_log_in");
  }

  @Test
  void returnsFalseAndDoesNotPersistWhenMandrillFailsToSend() {
    assertThat(service.send(payment())).isFalse();
    verifyNoInteractions(emailPersistenceService);
  }

  @Test
  void doesNotSendWhenTheClaimIsAlreadyTaken() {
    given(claims.claim(PERSONAL_CODE)).willReturn(false);

    assertThat(service.send(payment())).isFalse();
    verifyNoInteractions(emailService);
  }
}
