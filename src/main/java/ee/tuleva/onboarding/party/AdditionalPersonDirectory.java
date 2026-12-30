package ee.tuleva.onboarding.party;

import static java.util.Comparator.comparing;
import static java.util.Comparator.nullsLast;
import static java.util.Comparator.reverseOrder;
import static java.util.function.Function.identity;
import static java.util.function.Predicate.not;
import static java.util.stream.Collectors.toMap;
import static java.util.stream.Collectors.toSet;

import ee.tuleva.onboarding.aml.AdditionalPersons;
import ee.tuleva.onboarding.aml.PersonRecord;
import ee.tuleva.onboarding.analytics.RegistryNames;
import ee.tuleva.onboarding.analytics.ThirdPillarAnalytics;
import ee.tuleva.onboarding.analytics.ThirdPillarHolder;
import java.time.Clock;
import java.time.LocalDate;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Stream;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
class AdditionalPersonDirectory implements AdditionalPersons {

  private static final Comparator<ParentChildLink> NEWEST_FIRST =
      comparing(ParentChildLink::getCreatedDate, nullsLast(reverseOrder()));

  private final GuardianLookupRepository guardianLookupRepository;
  private final ParentChildLinkRepository parentChildLinkRepository;
  private final ThirdPillarAnalytics thirdPillarAnalytics;
  private final RegistryNames registryNames;
  private final Clock clock;

  @Override
  public List<PersonRecord> all() {
    Collection<PersonRecord> persons = fromLookups();
    Map<String, PersonRecord> completed =
        completed(
            persons.stream()
                .filter(not(PersonRecord::hasRecordedName))
                .map(PersonRecord::personalCode)
                .toList());
    return persons.stream()
        .map(person -> completed.getOrDefault(person.personalCode(), person))
        .toList();
  }

  private Collection<PersonRecord> fromLookups() {
    Set<String> holders =
        thirdPillarAnalytics.holdersInLatestSnapshot().stream()
            .map(ThirdPillarHolder::personalCode)
            .collect(toSet());
    return byPersonalCode(
            guardianLookupRepository.findCurrentNewestFirst(LocalDate.now(clock)).stream()
                .filter(lookup -> holders.contains(lookup.getChildPersonalCode()))
                .flatMap(lookup -> lookup.getGuardians().stream())
                .map(
                    guardian ->
                        new PersonRecord(
                            guardian.guardianPersonalCode(),
                            guardian.guardianFirstName(),
                            guardian.guardianLastName())))
        .values();
  }

  private Map<String, PersonRecord> completed(List<String> personalCodes) {
    Stream<PersonRecord> onLinks =
        parentChildLinkRepository.findByParentPersonalCodeIn(personalCodes).stream()
            .filter(ParentChildLink::hasRecordedParentName)
            .sorted(NEWEST_FIRST)
            .map(
                link ->
                    new PersonRecord(
                        link.getParentPersonalCode(),
                        link.getParentFirstName(),
                        link.getParentLastName()));
    Stream<PersonRecord> inRegistry =
        registryNames.inLatestSnapshot(personalCodes).stream()
            .map(name -> new PersonRecord(name.personalCode(), name.firstName(), name.lastName()));
    return byPersonalCode(Stream.concat(onLinks, inRegistry));
  }

  private static Map<String, PersonRecord> byPersonalCode(Stream<PersonRecord> persons) {
    return persons.collect(
        toMap(
            PersonRecord::personalCode,
            identity(),
            (first, second) -> first.hasRecordedName() ? first : second));
  }
}
