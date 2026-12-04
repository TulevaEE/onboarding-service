package ee.tuleva.onboarding.savings.fund.redemption;

class RedemptionPayoutRefusedException extends IllegalStateException {

  RedemptionPayoutRefusedException(String message) {
    super(message);
  }
}
