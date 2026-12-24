package ee.tuleva.onboarding.investment.transaction;

final class CorrectionReason {

  static final int LONGEST_REASON = 1000;
  static final String AT_LEAST_THREE_NON_BLANK_CHARACTERS = "(?s)(\\s*\\S){3}.*";

  private CorrectionReason() {}
}
