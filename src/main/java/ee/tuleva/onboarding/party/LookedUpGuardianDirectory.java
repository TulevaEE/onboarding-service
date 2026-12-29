package ee.tuleva.onboarding.party;

import static java.util.Comparator.comparing;
import static java.util.Comparator.nullsLast;
import static java.util.Comparator.reverseOrder;
import static java.util.function.Function.identity;
import static java.util.function.Predicate.not;
import static java.util.stream.Collectors.toMap;
import static java.util.stream.Collectors.toSet;

import ee.tuleva.onboarding.aml.GuardianToScreen;
import ee.tuleva.onboarding.aml.ThirdPillarGuardians;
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
class LookedUpGuardianDirectory implements ThirdPillarGuardians {

  private static final Comparator<ParentChildLink> NEWEST_FIRST =
      comparing(ParentChildLink::getCreatedDate, nullsLast(reverseOrder()));

  private final GuardianLookupRepository guardianLookupRepository;
  private final ParentChildLinkRepository parentChildLinkRepository;
  private final ThirdPillarAnalytics thirdPillarAnalytics;
  private final RegistryNames registryNames;
  private final Clock clock;

  @Override
  public List<GuardianToScreen> guardians() {
    Collection<GuardianToScreen> guardians = guardiansOfMinorHolders();
    Map<String, GuardianToScreen> namedElsewhere =
        namedElsewhere(
            guardians.stream()
                .filter(not(GuardianToScreen::hasRecordedName))
                .map(GuardianToScreen::personalCode)
                .toList());
    return guardians.stream()
        .map(guardian -> namedElsewhere.getOrDefault(guardian.personalCode(), guardian))
        .toList();
  }

  private Collection<GuardianToScreen> guardiansOfMinorHolders() {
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
                        new GuardianToScreen(
                            guardian.guardianPersonalCode(),
                            guardian.guardianFirstName(),
                            guardian.guardianLastName())))
        .values();
  }

  private Map<String, GuardianToScreen> namedElsewhere(List<String> personalCodes) {
    Stream<GuardianToScreen> onLinks =
        parentChildLinkRepository.findByParentPersonalCodeIn(personalCodes).stream()
            .filter(ParentChildLink::hasRecordedParentName)
            .sorted(NEWEST_FIRST)
            .map(
                link ->
                    new GuardianToScreen(
                        link.getParentPersonalCode(),
                        link.getParentFirstName(),
                        link.getParentLastName()));
    Stream<GuardianToScreen> inRegistry =
        registryNames.inLatestSnapshot(personalCodes).stream()
            .map(
                name ->
                    new GuardianToScreen(name.personalCode(), name.firstName(), name.lastName()));
    return byPersonalCode(Stream.concat(onLinks, inRegistry));
  }

  private static Map<String, GuardianToScreen> byPersonalCode(Stream<GuardianToScreen> guardians) {
    return guardians.collect(
        toMap(
            GuardianToScreen::personalCode,
            identity(),
            (first, second) -> first.hasRecordedName() ? first : second));
  }
}
