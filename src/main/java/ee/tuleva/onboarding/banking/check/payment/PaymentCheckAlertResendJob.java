package ee.tuleva.onboarding.banking.check.payment;

import lombok.RequiredArgsConstructor;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
class PaymentCheckAlertResendJob {

  private final PaymentCheckService paymentCheckService;

  @Scheduled(cron = "0 */10 * * * *", zone = "Europe/Tallinn")
  @SchedulerLock(name = "PaymentCheckAlertResendJob", lockAtMostFor = "30m", lockAtLeastFor = "1m")
  void resendUndeliveredAlerts() {
    paymentCheckService.resendUndeliveredAlerts();
  }
}
