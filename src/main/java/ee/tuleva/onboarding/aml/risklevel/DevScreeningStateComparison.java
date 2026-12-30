package ee.tuleva.onboarding.aml.risklevel;

import ee.tuleva.onboarding.aml.ScreeningStateComparison;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Service;

@Service
@Profile({"dev", "staging"})
class DevScreeningStateComparison implements ScreeningStateComparison {}
