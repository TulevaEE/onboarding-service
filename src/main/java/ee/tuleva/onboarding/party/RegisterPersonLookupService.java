package ee.tuleva.onboarding.party;

import ee.tuleva.onboarding.populationregister.PopulationRegisterClient;
import ee.tuleva.onboarding.populationregister.PopulationRegisterException;
import ee.tuleva.onboarding.populationregister.PopulationRegisterPerson;
import java.util.function.Supplier;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

@Slf4j
@Service
@RequiredArgsConstructor
public class RegisterPersonLookupService {

  private final PopulationRegisterClient populationRegisterClient;
  private final ParentChildLinkRepository parentChildLinkRepository;
  private final GuardianLookupRepository guardianLookupRepository;

  public RegisterPersonLookup lookUp(String requesterPersonalCode, String personalCode) {
    return answerOf(
        () -> {
          var answer =
              populationRegisterClient.fetchPersonFresh(requesterPersonalCode, personalCode);
          recordMissingName(answer.data());
          return new RegisterPersonLookup(
              answer.data().citizenships(),
              answer.data().unmappedCitizenshipCodes(),
              answer.messageId());
        });
  }

  public RegisterResidentLookup lookUpWithResidence(
      String requesterPersonalCode, String personalCode) {
    return answerOf(
        () -> {
          var answer =
              populationRegisterClient.fetchPersonWithResidenceFresh(
                  requesterPersonalCode, personalCode);
          recordMissingName(answer.data().person());
          return new RegisterResidentLookup(
              answer.data().person().citizenships(),
              answer.data().person().unmappedCitizenshipCodes(),
              answer.data().residenceCountry(),
              answer.messageId());
        });
  }

  private void recordMissingName(PopulationRegisterPerson person) {
    if (person.firstName().isBlank() || person.lastName().isBlank()) {
      return;
    }
    record(parentChildLinkRepository::recordMissingParentName, person);
    record(guardianLookupRepository::recordMissingGuardianName, person);
  }

  private static void record(MissingNameRecorder recorder, PopulationRegisterPerson person) {
    try {
      recorder.record(person.personalCode(), person.firstName(), person.lastName());
    } catch (RuntimeException e) {
      log.error("Recording a missing name failed: error={}", e.getClass().getSimpleName());
    }
  }

  @FunctionalInterface
  private interface MissingNameRecorder {

    int record(String personalCode, String firstName, String lastName);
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
