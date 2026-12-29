package ee.tuleva.onboarding.populationregister;

import static ee.tuleva.onboarding.populationregister.PopulationRegisterQueryType.IDENTITY;
import static ee.tuleva.onboarding.populationregister.PopulationRegisterQueryType.IDENTITY_WITH_EMAIL;
import static ee.tuleva.onboarding.populationregister.PopulationRegisterQueryType.IDENTITY_WITH_RESIDENCE;
import static java.util.stream.Collectors.toMap;

import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

@Slf4j
@Component
@RequiredArgsConstructor
public class StoredCitizenshipsReader {

  private static final Set<PopulationRegisterQueryType> ASKING_FOR_CITIZENSHIPS =
      Set.of(IDENTITY, IDENTITY_WITH_EMAIL, IDENTITY_WITH_RESIDENCE);

  private final PopulationRegisterResponseRepository repository;
  private final StoredPersonResponseParser parser;

  public List<StoredCitizenships> latestFullListsOf(Collection<String> personalCodes) {
    Map<String, PopulationRegisterResponse> latest =
        repository.findNewestFirst(personalCodes, ASKING_FOR_CITIZENSHIPS).stream()
            .collect(
                toMap(
                    PopulationRegisterResponse::getPersonalCode,
                    stored -> stored,
                    (newer, older) -> newer));
    List<StoredCitizenships> fullLists =
        latest.values().stream().flatMap(stored -> fullListIn(stored).stream()).toList();
    log.info(
        "Read stored population register citizenships: people={}, stored={}, fullLists={}",
        personalCodes.size(),
        latest.size(),
        fullLists.size());
    return fullLists;
  }

  private Optional<StoredCitizenships> fullListIn(PopulationRegisterResponse stored) {
    return parser
        .personIn(stored)
        .flatMap(CitizenshipMapper::toFullCitizenships)
        .map(
            citizenships ->
                new StoredCitizenships(
                    stored.getPersonalCode(),
                    citizenships,
                    stored.getMessageId(),
                    stored.getCreatedAt()));
  }
}
