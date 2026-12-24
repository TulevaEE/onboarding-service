package ee.tuleva.onboarding.savings.fund;

import static ee.tuleva.onboarding.savings.SavingsFundOnboardingStatus.REJECTED;

import ee.tuleva.onboarding.party.PartyId;
import ee.tuleva.onboarding.savings.SavingsFundOnboardingService;
import ee.tuleva.onboarding.savings.SavingsFundOnboardingStatus;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
public class ShownOnboardingStatus {

  private final SavingsFundOnboardingService savingsFundOnboardingService;
  private final RefusedGuardians refusedGuardians;

  public Optional<SavingsFundOnboardingStatus> of(PartyId partyId) {
    return Optional.ofNullable(savingsFundOnboardingService.getOnboardingStatus(partyId))
        .or(() -> refusedGuardians.include(partyId) ? Optional.of(REJECTED) : Optional.empty())
        .map(SavingsFundOnboardingStatus::shownToTheSaver);
  }
}
