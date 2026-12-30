package ee.tuleva.onboarding.aml;

import ee.tuleva.onboarding.aml.MandateAmlGate.RecentChecks;
import ee.tuleva.onboarding.auth.principal.Person;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

public interface ScreeningStateComparison {

  default void compareMandateGate(Person person, RecentChecks checks) {}

  default void comparePepHitIncluded(
      UUID redemptionId, Person person, PersonRiskLevel level, Optional<Instant> localPepHitAt) {}
}
