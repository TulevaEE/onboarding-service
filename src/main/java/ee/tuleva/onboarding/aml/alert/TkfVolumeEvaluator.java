package ee.tuleva.onboarding.aml.alert;

import static ee.tuleva.onboarding.aml.alert.AmlAlertType.TKF_VOLUME_EXISTING_CLIENT;
import static ee.tuleva.onboarding.aml.alert.AmlAlertType.TKF_VOLUME_NEW_CLIENT;
import static ee.tuleva.onboarding.aml.alert.TkfFlowDirection.IN;
import static ee.tuleva.onboarding.aml.alert.TkfFlowDirection.OUT;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
public class TkfVolumeEvaluator {

  private final TkfVolumeAlertProperties properties;

  public List<TkfVolumeAlert> evaluate(TkfVolumeAggregate aggregate) {
    var alerts = new ArrayList<TkfVolumeAlert>();
    boolean depositReviewed =
        reviewedAfter(aggregate.lastManualReview(), aggregate.lastDepositThisMonth());
    boolean redemptionReviewed =
        reviewedAfter(aggregate.lastManualReview(), aggregate.lastRedemptionThisMonth());

    if (aggregate.presentInCrm()
        && !aggregate.existingClient()
        && atLeast(aggregate.depositsThisMonth(), properties.newClientMonthly())
        && !depositReviewed) {
      alerts.add(
          new TkfVolumeAlert(
              TKF_VOLUME_NEW_CLIENT, IN, aggregate.depositsThisMonth(), aggregate.monthKey()));
    }
    if (aggregate.presentInCrm()
        && aggregate.existingClient()
        && atLeast(aggregate.depositsThisMonth(), properties.existingClientMonthly())
        && !depositReviewed) {
      alerts.add(
          new TkfVolumeAlert(
              TKF_VOLUME_EXISTING_CLIENT, IN, aggregate.depositsThisMonth(), aggregate.monthKey()));
    }
    if (aggregate.presentInCrm()
        && aggregate.existingClient()
        && atLeast(aggregate.redemptionsThisMonth(), properties.existingClientMonthly())
        && !redemptionReviewed) {
      alerts.add(
          new TkfVolumeAlert(
              TKF_VOLUME_EXISTING_CLIENT,
              OUT,
              aggregate.redemptionsThisMonth(),
              aggregate.monthKey()));
    }
    return alerts;
  }

  private static boolean reviewedAfter(
      @Nullable Instant lastManualReview, @Nullable Instant breachingActivity) {
    return lastManualReview != null
        && breachingActivity != null
        && !breachingActivity.isAfter(lastManualReview);
  }

  private static boolean atLeast(BigDecimal amount, BigDecimal threshold) {
    return amount.compareTo(threshold) >= 0;
  }
}
