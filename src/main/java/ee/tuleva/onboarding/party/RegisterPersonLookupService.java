package ee.tuleva.onboarding.party;

import ee.tuleva.onboarding.populationregister.PopulationRegisterClient;
import ee.tuleva.onboarding.populationregister.PopulationRegisterException;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

@Slf4j
@Service
@RequiredArgsConstructor
public class RegisterPersonLookupService {

  private final PopulationRegisterClient populationRegisterClient;

  public RegisterPersonLookup lookUp(String requesterPersonalCode, String personalCode) {
    try {
      var answer = populationRegisterClient.fetchPersonFresh(requesterPersonalCode, personalCode);
      return new RegisterPersonLookup(answer.data().citizenships(), answer.messageId());
    } catch (PopulationRegisterException e) {
      log.error("Register person lookup failed: {}", RegisterFailure.of(e));
      throw new RegisterPersonLookupFailed();
    }
  }
}
