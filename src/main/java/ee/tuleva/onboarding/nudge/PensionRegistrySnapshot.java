package ee.tuleva.onboarding.nudge;

import ee.tuleva.onboarding.tulevafund.TulevaFund;
import java.time.LocalDate;
import org.jspecify.annotations.Nullable;

public record PensionRegistrySnapshot(
    boolean secondPillarActive,
    boolean secondPillarAtTuleva,
    boolean leftSecondPillar,
    boolean canIncreasePaymentRate,
    boolean thirdPillarActive,
    @Nullable TulevaFund secondPillarContributionTulevaFund,
    @Nullable Integer secondPillarPaymentRate,
    @Nullable Integer secondPillarCurrentPaymentRate,
    @Nullable LocalDate secondPillarPendingPaymentRateFrom) {

  public static final PensionRegistrySnapshot UNKNOWN_PERSON =
      new PensionRegistrySnapshot(false, false, false, false, false, null, null, null, null);

  public @Nullable Integer secondPillarPaymentRateOn(LocalDate day) {
    return secondPillarPendingPaymentRateFrom != null
            && !secondPillarPendingPaymentRateFrom.isAfter(day)
        ? secondPillarPaymentRate
        : secondPillarCurrentPaymentRate;
  }
}
