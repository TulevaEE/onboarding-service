package ee.tuleva.onboarding.savings.fund;

import static java.util.stream.Collectors.toMap;

import ee.tuleva.onboarding.aml.PersonRecord;
import ee.tuleva.onboarding.aml.SavingsFundCustomers;
import ee.tuleva.onboarding.party.ParentChildLink;
import ee.tuleva.onboarding.party.ParentChildLinkService;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
class SavingsFundCustomerDirectory implements SavingsFundCustomers {

  private final SavingsFundOnboardingRepository savingsFundOnboardingRepository;
  private final ParentChildLinkService parentChildLinkService;

  @Override
  public List<String> personalCodes() {
    return savingsFundOnboardingRepository.findPersonCodes();
  }

  @Override
  public List<PersonRecord> guardians() {
    Set<String> holders = Set.copyOf(personalCodes());
    return List.copyOf(
        parentChildLinkService.findCurrentRepresentatives().stream()
            .filter(link -> holders.contains(link.getChildPersonalCode()))
            .map(SavingsFundCustomerDirectory::guardianOf)
            .collect(
                toMap(
                    PersonRecord::personalCode,
                    guardian -> guardian,
                    SavingsFundCustomerDirectory::preferRecordedName,
                    LinkedHashMap::new))
            .values());
  }

  private static PersonRecord guardianOf(ParentChildLink link) {
    return new PersonRecord(
        link.getParentPersonalCode(), link.getParentFirstName(), link.getParentLastName());
  }

  private static PersonRecord preferRecordedName(PersonRecord first, PersonRecord second) {
    return first.hasRecordedName() ? first : second;
  }
}
