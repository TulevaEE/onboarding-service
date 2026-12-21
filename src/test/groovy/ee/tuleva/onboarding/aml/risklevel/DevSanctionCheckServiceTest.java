package ee.tuleva.onboarding.aml.risklevel;

import static org.assertj.core.api.Assertions.assertThat;

import ee.tuleva.onboarding.aml.sanctions.MatchResponse;
import ee.tuleva.onboarding.aml.sanctions.ScreenedCompany;
import ee.tuleva.onboarding.auth.principal.PersonImpl;
import ee.tuleva.onboarding.country.Countries;
import java.util.Set;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.node.JsonNodeFactory;

class DevSanctionCheckServiceTest {

  private static final MatchResponse NO_ONE_FOUND =
      new MatchResponse(
          JsonNodeFactory.instance.arrayNode(), JsonNodeFactory.instance.objectNode(), Set.of());

  private final DevSanctionCheckService service = new DevSanctionCheckService();

  @Test
  void findsNoPersonAndHitsNoSanctionOrPep() {
    assertThat(service.match(new PersonImpl("38888888888", "Peeter", "Meeter"), Countries.of("ee")))
        .isEqualTo(NO_ONE_FOUND);
  }

  @Test
  void findsNoCompanyAndHitsNoSanctionOrPep() {
    assertThat(service.matchCompany(new ScreenedCompany("Test OÜ", "12345678")))
        .isEqualTo(NO_ONE_FOUND);
  }

  @Test
  void findsNoNameAndHitsNoSanctionOrPep() {
    assertThat(service.matchName("Peeter Meeter")).isEqualTo(NO_ONE_FOUND);
  }
}
