package ee.tuleva.onboarding.conversion;

import ee.tuleva.onboarding.auth.principal.Person;
import java.time.Instant;
import java.util.Optional;

public interface SecondPillarRestarts {

  Optional<Instant> afterFullWithdrawal(Person person);
}
