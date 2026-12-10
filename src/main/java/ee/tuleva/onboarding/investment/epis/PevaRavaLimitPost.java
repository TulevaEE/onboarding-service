package ee.tuleva.onboarding.investment.epis;

import static ee.tuleva.onboarding.notification.OperationsNotificationService.Channel.INVESTMENT;
import static ee.tuleva.onboarding.notification.OperationsNotificationService.Severity.INFO;
import static ee.tuleva.onboarding.notification.OperationsNotificationService.Severity.WARNING;

import ee.tuleva.onboarding.notification.OperationsNotificationService;
import ee.tuleva.onboarding.notification.OperationsNotificationService.Severity;

record PevaRavaLimitPost(String text, Severity severity) {

  static PevaRavaLimitPost info(String text) {
    return new PevaRavaLimitPost(text, INFO);
  }

  static PevaRavaLimitPost warning(String text) {
    return new PevaRavaLimitPost(text, WARNING);
  }

  void sendTo(OperationsNotificationService notificationService) {
    notificationService.sendMessage(text, INVESTMENT, severity);
  }
}
