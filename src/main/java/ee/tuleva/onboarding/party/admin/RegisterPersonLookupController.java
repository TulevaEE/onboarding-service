package ee.tuleva.onboarding.party.admin;

import ee.tuleva.onboarding.admin.AmlServiceTokenValidator;
import ee.tuleva.onboarding.country.CountryCodes;
import ee.tuleva.onboarding.party.RegisterPersonLookup;
import ee.tuleva.onboarding.party.RegisterPersonLookupService;
import ee.tuleva.onboarding.party.RegisterResidentLookup;
import ee.tuleva.onboarding.populationregister.StoredCitizenships;
import ee.tuleva.onboarding.populationregister.StoredCitizenshipsReader;
import ee.tuleva.onboarding.populationregister.StoredName;
import ee.tuleva.onboarding.populationregister.StoredNamesReader;
import jakarta.validation.Valid;
import java.util.List;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequiredArgsConstructor
class RegisterPersonLookupController {

  private final AmlServiceTokenValidator amlServiceTokenValidator;
  private final RegisterPersonLookupService registerPersonLookupService;
  private final StoredCitizenshipsReader storedCitizenshipsReader;
  private final StoredNamesReader storedNamesReader;

  @PostMapping("/admin/aml-service/person-lookups")
  RegisterPersonLookup lookUpPerson(
      @RequestHeader("Authorization") String authorization,
      @Valid @RequestBody RegisterPersonLookupRequest request) {
    amlServiceTokenValidator.validate(authorization);
    return registerPersonLookupService.lookUp(
        request.requesterPersonalCode(), request.personalCode());
  }

  @PostMapping("/admin/aml-service/person-lookups/with-residence")
  RegisterResidentLookup lookUpPersonWithResidence(
      @RequestHeader("Authorization") String authorization,
      @Valid @RequestBody RegisterPersonLookupRequest request) {
    amlServiceTokenValidator.validate(authorization);
    return registerPersonLookupService.lookUpWithResidence(
        request.requesterPersonalCode(), request.personalCode());
  }

  @PostMapping("/admin/aml-service/person-lookups/stored")
  List<StoredCitizenships> storedCitizenships(
      @RequestHeader("Authorization") String authorization,
      @Valid @RequestBody StoredPeopleRequest request) {
    amlServiceTokenValidator.validate(authorization);
    return storedCitizenshipsReader.latestFullListsOf(request.personalCodes());
  }

  @PostMapping("/admin/aml-service/person-lookups/stored-names")
  List<StoredName> storedNames(
      @RequestHeader("Authorization") String authorization,
      @Valid @RequestBody StoredPeopleRequest request) {
    amlServiceTokenValidator.validate(authorization);
    return storedNamesReader.latestOf(request.personalCodes());
  }

  @PostMapping("/admin/aml-service/country-codes")
  Map<String, String> knownCountryCodes(
      @RequestHeader("Authorization") String authorization,
      @Valid @RequestBody CountryCodesRequest request) {
    amlServiceTokenValidator.validate(authorization);
    return CountryCodes.known(request.codes());
  }
}
