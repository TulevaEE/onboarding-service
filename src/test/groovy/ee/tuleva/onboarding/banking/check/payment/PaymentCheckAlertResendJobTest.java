package ee.tuleva.onboarding.banking.check.payment;

import static org.mockito.BDDMockito.then;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class PaymentCheckAlertResendJobTest {

  @Mock private PaymentCheckService paymentCheckService;

  @InjectMocks private PaymentCheckAlertResendJob job;

  @Test
  void resendUndeliveredAlerts_asksThePaymentCheckServiceToResendThem() {
    job.resendUndeliveredAlerts();

    then(paymentCheckService).should().resendUndeliveredAlerts();
  }
}
