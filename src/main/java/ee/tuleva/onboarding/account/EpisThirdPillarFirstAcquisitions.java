package ee.tuleva.onboarding.account;

import ee.tuleva.onboarding.auth.principal.Person;
import ee.tuleva.onboarding.conversion.ThirdPillarFirstAcquisitions;
import ee.tuleva.onboarding.epis.EpisService;
import java.time.Instant;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

@Slf4j
@Component
@RequiredArgsConstructor
class EpisThirdPillarFirstAcquisitions implements ThirdPillarFirstAcquisitions {

  private final EpisService episService;

  @Override
  public Optional<Instant> of(Person person) {
    try {
      return Optional.ofNullable(episService.getContactDetails(person).getThirdPillarInitDate());
    } catch (RuntimeException e) {
      log.warn("Could not read the III pillar first acquisition, keeping lifetime totals", e);
      return Optional.empty();
    }
  }
}
