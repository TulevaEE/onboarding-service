package ee.tuleva.onboarding.mandate.application;

import static ee.tuleva.onboarding.applicationtype.ApplicationType.EARLY_WITHDRAWAL;
import static ee.tuleva.onboarding.applicationtype.ApplicationType.REJOIN;
import static ee.tuleva.onboarding.mandate.application.ApplicationStatus.COMPLETE;
import static java.util.Comparator.naturalOrder;

import ee.tuleva.onboarding.applicationtype.ApplicationType;
import ee.tuleva.onboarding.auth.principal.Person;
import ee.tuleva.onboarding.conversion.SecondPillarRestarts;
import ee.tuleva.onboarding.mandate.MandateGateway;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

@Slf4j
@Component
@RequiredArgsConstructor
class MandateSecondPillarRestarts implements SecondPillarRestarts {

  private final MandateGateway mandateGateway;

  @Override
  public Optional<Instant> afterFullWithdrawal(Person person) {
    try {
      return afterFullWithdrawal(mandateGateway.getApplications(person));
    } catch (RuntimeException e) {
      log.warn("Could not read applications to tell when the II pillar restarted", e);
      return Optional.empty();
    }
  }

  private static Optional<Instant> afterFullWithdrawal(List<ApplicationSnapshot> applications) {
    return lastRealized(applications, EARLY_WITHDRAWAL)
        .flatMap(
            withdrawal ->
                lastRealized(applications, REJOIN).filter(rejoin -> rejoin.isAfter(withdrawal)));
  }

  private static Optional<Instant> lastRealized(
      List<ApplicationSnapshot> applications, ApplicationType type) {
    return applications.stream()
        .filter(application -> application.getType() == type)
        .filter(application -> application.getStatus() == COMPLETE)
        .map(ApplicationSnapshot::getDate)
        .max(naturalOrder());
  }
}
