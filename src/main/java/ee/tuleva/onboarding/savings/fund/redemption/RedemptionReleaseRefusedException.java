package ee.tuleva.onboarding.savings.fund.redemption;

import static ee.tuleva.onboarding.savings.fund.redemption.RedemptionRequest.Status.RESERVED;

public class RedemptionReleaseRefusedException extends RuntimeException {

  private static final String AML_APP_RELEASES_IT =
      "Only a frozen redemption (a sanctions hit) is released here, a held payout is released"
          + " in the AML app";

  public RedemptionReleaseRefusedException(RedemptionRequest request) {
    super(refusal(request) + ": id=" + request.getId() + ", status=" + request.getStatus());
  }

  private static String refusal(RedemptionRequest request) {
    if (!request.hasActiveHold()) {
      return "Nothing to release, the redemption has no hold in force";
    }
    if (request.getStatus() == RESERVED) {
      return AML_APP_RELEASES_IT + " once the redemption is verified";
    }
    return request.isInAStatusAPayoutHoldIsReleasedIn()
        ? AML_APP_RELEASES_IT
        : "Nothing to release in this status";
  }
}
