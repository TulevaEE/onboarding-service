package ee.tuleva.onboarding.savings;

import static ee.tuleva.onboarding.party.PartyId.Type.PERSON;
import static ee.tuleva.onboarding.savings.SavingsFundOnboardingStatus.REJECTED;

import ee.tuleva.onboarding.nudge.SavingsFundRefusals;
import ee.tuleva.onboarding.party.PartyId;
import ee.tuleva.onboarding.savings.fund.ShownOnboardingStatus;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
class SavingsFundRefusedPersons implements SavingsFundRefusals {

  private final ShownOnboardingStatus shownOnboardingStatus;

  @Override
  public boolean hasRefused(String personalCode) {
    return shownOnboardingStatus
        .of(new PartyId(PERSON, personalCode))
        .filter(REJECTED::equals)
        .isPresent();
  }
}
