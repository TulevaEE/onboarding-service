package ee.tuleva.onboarding.party;

import ee.tuleva.onboarding.populationregister.PopulationRegisterClient;
import ee.tuleva.onboarding.populationregister.PopulationRegisterException;
import java.util.function.Supplier;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

@Slf4j
@Service
@RequiredArgsConstructor
public class RegisterPersonLookupService {

  private final PopulationRegisterClient populationRegisterClient;

  public RegisterPersonLookup lookUp(String requesterPersonalCode, String personalCode) {
    return answerOf(
        () -> {
          var answer =
              populationRegisterClient.fetchPersonFresh(requesterPersonalCode, personalCode);
          return new RegisterPersonLookup(answer.data().citizenships(), answer.messageId());
        });
  }

  public RegisterResidentLookup lookUpWithResidence(
      String requesterPersonalCode, String personalCode) {
    return answerOf(
        () -> {
          var answer =
              populationRegisterClient.fetchPersonWithResidenceFresh(
                  requesterPersonalCode, personalCode);
          return new RegisterResidentLookup(
              answer.data().person().citizenships(),
              answer.data().residenceCountry(),
              answer.messageId());
        });
  }

  private static <T> T answerOf(Supplier<T> query) {
    try {
      return query.get();
    } catch (PopulationRegisterException e) {
      log.error("Register person lookup failed: {}", RegisterFailure.of(e));
      throw new RegisterPersonLookupFailed();
    }
  }
}
