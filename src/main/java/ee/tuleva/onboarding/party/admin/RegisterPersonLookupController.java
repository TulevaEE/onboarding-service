package ee.tuleva.onboarding.party.admin;

import ee.tuleva.onboarding.admin.AmlServiceTokenValidator;
import ee.tuleva.onboarding.party.RegisterPersonLookup;
import ee.tuleva.onboarding.party.RegisterPersonLookupService;
import ee.tuleva.onboarding.party.RegisterResidentLookup;
import jakarta.validation.Valid;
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
}
