package ee.tuleva.onboarding.party;

import static ee.tuleva.onboarding.aml.AmlCheckType.CUSTODY_RIGHT;
import static java.util.Comparator.comparing;

import ee.tuleva.onboarding.aml.AmlCheck;
import ee.tuleva.onboarding.aml.AmlCheckRepository;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
public class RecordedGuardianCitizenship {

  static final String GUARDIAN_PERSONAL_CODE = "guardianPersonalCode";
  static final String GUARDIAN_CITIZENSHIP = "guardianCitizenship";
  static final String GUARDIAN_CITIZENSHIPS = "guardianCitizenships";

  private final AmlCheckRepository amlCheckRepository;

  public Optional<String> find(String guardianPersonalCode, String childPersonalCode) {
    return amlCheckRepository
        .findAllByPersonalCodeAndTypeAndSuccess(childPersonalCode, CUSTODY_RIGHT, true)
        .stream()
        .filter(
            check -> guardianPersonalCode.equals(check.getMetadata().get(GUARDIAN_PERSONAL_CODE)))
        .filter(check -> check.hasMetadata(GUARDIAN_CITIZENSHIP))
        .max(comparing(AmlCheck::getCreatedTime).thenComparing(AmlCheck::getId))
        .map(check -> check.getMetadata().get(GUARDIAN_CITIZENSHIP))
        .map(Object::toString);
  }
}
