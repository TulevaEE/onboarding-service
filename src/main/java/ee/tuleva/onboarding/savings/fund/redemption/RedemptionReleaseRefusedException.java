package ee.tuleva.onboarding.savings.fund.redemption;

public class RedemptionReleaseRefusedException extends RuntimeException {

  public RedemptionReleaseRefusedException(RedemptionRequest request) {
    super(refusal(request) + ": id=" + request.getId() + ", status=" + request.getStatus());
  }

  private static String refusal(RedemptionRequest request) {
    return request.hasActiveHold()
        ? "Only a frozen redemption (a sanctions hit) is released here, a held payout is released"
            + " in the AML app"
        : "Nothing to release, the redemption has no hold in force";
  }
}
