package ee.tuleva.onboarding.savings.fund;

import static ee.tuleva.onboarding.party.PartyId.Type.PERSON;
import static ee.tuleva.onboarding.savings.SavingsFundOnboardingStatus.REJECTED;

import ee.tuleva.onboarding.country.EuropeanEconomicArea;
import ee.tuleva.onboarding.party.ParentChildLinkService;
import ee.tuleva.onboarding.party.PartyId;
import ee.tuleva.onboarding.party.RecordedGuardianCitizenship;
import ee.tuleva.onboarding.savings.SavingsFundOnboardingService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
class RefusedGuardians {

  private final ParentChildLinkService parentChildLinkService;
  private final SavingsFundOnboardingService savingsFundOnboardingService;
  private final RecordedGuardianCitizenship recordedGuardianCitizenship;

  boolean include(PartyId partyId) {
    return partyId.type() == PERSON
        && parentChildLinkService.findActivelyRepresentedChildren(partyId.code()).keySet().stream()
            .filter(this::isRejected)
            .anyMatch(childCode -> isNonEeaCitizen(partyId.code(), childCode));
  }

  private boolean isRejected(String childCode) {
    return savingsFundOnboardingService.getOnboardingStatus(new PartyId(PERSON, childCode))
        == REJECTED;
  }

  private boolean isNonEeaCitizen(String guardianCode, String childCode) {
    return recordedGuardianCitizenship
        .find(guardianCode, childCode)
        .filter(citizenship -> !EuropeanEconomicArea.includes(citizenship))
        .isPresent();
  }
}
