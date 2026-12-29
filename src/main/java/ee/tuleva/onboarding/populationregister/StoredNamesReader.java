package ee.tuleva.onboarding.populationregister;

import static ee.tuleva.onboarding.auth.principal.Names.formatted;
import static java.util.stream.Collectors.toMap;

import java.util.Collection;
import java.util.EnumSet;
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
public class StoredNamesReader {

  private static final Set<PopulationRegisterQueryType> ASKING_FOR_THE_NAME =
      EnumSet.allOf(PopulationRegisterQueryType.class);

  private final PopulationRegisterResponseRepository repository;
  private final StoredPersonResponseParser parser;

  public List<StoredName> latestOf(Collection<String> personalCodes) {
    Map<String, StoredName> latest =
        repository.findNewestFirst(personalCodes, ASKING_FOR_THE_NAME).stream()
            .flatMap(stored -> nameIn(stored).stream())
            .collect(toMap(StoredName::personalCode, name -> name, (newer, older) -> newer));
    log.info(
        "Read stored population register names: people={}, named={}",
        personalCodes.size(),
        latest.size());
    return List.copyOf(latest.values());
  }

  private Optional<StoredName> nameIn(PopulationRegisterResponse stored) {
    return parser.personIn(stored).flatMap(person -> nameOf(stored.getPersonalCode(), person));
  }

  private static Optional<StoredName> nameOf(String personalCode, PersonResponse person) {
    String firstName = person.firstName();
    String lastName = person.lastName();
    if (firstName == null || firstName.isBlank() || lastName == null || lastName.isBlank()) {
      return Optional.empty();
    }
    return Optional.of(new StoredName(personalCode, formatted(firstName), formatted(lastName)));
  }
}
