package ee.tuleva.onboarding.aml.risklevel;

import ee.tuleva.onboarding.aml.RedemptionRelease;
import ee.tuleva.onboarding.aml.RedemptionReleases;
import java.util.List;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Service;

@Service
@Profile({"dev", "staging"})
class DevRedemptionReleases implements RedemptionReleases {

  @Override
  public List<RedemptionRelease> pending() {
    return List.of();
  }
}
