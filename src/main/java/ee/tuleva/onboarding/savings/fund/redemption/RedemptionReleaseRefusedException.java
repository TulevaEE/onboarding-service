package ee.tuleva.onboarding.savings.fund.redemption;

import static ee.tuleva.onboarding.savings.fund.redemption.RedemptionRequest.Status.FAILED;
import static ee.tuleva.onboarding.savings.fund.redemption.RedemptionRequest.Status.PAYOUT_HELD;
import static ee.tuleva.onboarding.savings.fund.redemption.RedemptionRequest.Status.RESERVED;
import static ee.tuleva.onboarding.savings.fund.redemption.RedemptionRequest.Status.VERIFIED;

import ee.tuleva.onboarding.savings.fund.redemption.RedemptionRequest.Status;
import java.util.EnumSet;
import java.util.Set;

public class RedemptionReleaseRefusedException extends RuntimeException {

  private static final Set<Status> STATUSES_THE_AML_APP_CAN_STILL_RELEASE_A_HOLD_IN =
      EnumSet.of(RESERVED, VERIFIED, PAYOUT_HELD, FAILED);

  public RedemptionReleaseRefusedException(RedemptionRequest request) {
    super(refusal(request) + ": id=" + request.getId() + ", status=" + request.getStatus());
  }

  private static String refusal(RedemptionRequest request) {
    if (!request.hasActiveHold()) {
      return "Nothing to release, the redemption has no hold in force";
    }
    return STATUSES_THE_AML_APP_CAN_STILL_RELEASE_A_HOLD_IN.contains(request.getStatus())
        ? "Only a frozen redemption (a sanctions hit) is released here, a held payout is released"
            + " in the AML app once the redemption is verified"
        : "Nothing to release in this status";
  }
}
