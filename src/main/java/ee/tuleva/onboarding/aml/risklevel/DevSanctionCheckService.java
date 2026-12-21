package ee.tuleva.onboarding.aml.risklevel;

import ee.tuleva.onboarding.aml.sanctions.MatchResponse;
import ee.tuleva.onboarding.aml.sanctions.PepAndSanctionCheckService;
import ee.tuleva.onboarding.aml.sanctions.ScreenedCompany;
import ee.tuleva.onboarding.auth.principal.Person;
import ee.tuleva.onboarding.country.Country;
import java.util.Set;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Service;
import tools.jackson.databind.node.JsonNodeFactory;

@Service
@Profile({"dev", "staging"})
class DevSanctionCheckService implements PepAndSanctionCheckService {

  private final MatchResponse noOneFound =
      new MatchResponse(
          JsonNodeFactory.instance.arrayNode(), JsonNodeFactory.instance.objectNode(), Set.of());

  @Override
  public MatchResponse match(final Person person, final Set<Country> countries) {
    return noOneFound;
  }

  @Override
  public MatchResponse matchCompany(final ScreenedCompany company) {
    return noOneFound;
  }

  @Override
  public MatchResponse matchName(final String name) {
    return noOneFound;
  }
}
