package ee.tuleva.onboarding.investment.transaction.export;

import ee.tuleva.onboarding.notification.email.EmailSendResult.Outcome;

public enum OrderEmailStatus {
  SENDING,
  SENT,
  FAILED,
  UNKNOWN,
  MANUAL;

  static OrderEmailStatus of(Outcome outcome) {
    return switch (outcome) {
      case SENT -> SENT;
      case FAILED -> FAILED;
      case UNKNOWN -> UNKNOWN;
    };
  }
}
