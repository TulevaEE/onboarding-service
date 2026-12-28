package ee.tuleva.onboarding.party;

import static ee.tuleva.onboarding.auth.principal.Names.formatted;
import static ee.tuleva.onboarding.party.ParentChildLinkStatus.PENDING_KYC;
import static java.util.stream.Collectors.toSet;

import ee.tuleva.onboarding.analytics.RegistryName;
import ee.tuleva.onboarding.analytics.RegistryNames;
import ee.tuleva.onboarding.user.User;
import ee.tuleva.onboarding.user.UserRepository;
import java.time.Clock;
import java.time.LocalDate;
import java.util.List;
import java.util.Set;
import java.util.function.Predicate;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

@Slf4j
@Service
@RequiredArgsConstructor
public class ParentNameFillService {

  private final ParentChildLinkRepository parentChildLinkRepository;
  private final UserRepository userRepository;
  private final RegistryNames registryNames;
  private final Clock clock;

  public ParentNameFill fillFromRegistrySnapshot() {
    Set<String> withoutName = parentsWithoutUserAccountOrName();
    List<RegistryName> names = registryNames.inLatestSnapshot(withoutName);
    names.forEach(
        name ->
            parentChildLinkRepository.recordMissingParentName(
                name.personalCode(), formatted(name.firstName()), formatted(name.lastName())));
    var fill =
        new ParentNameFill(withoutName.size(), names.size(), withoutName.size() - names.size());
    log.info("Filled parent names from the registry snapshot: {}", fill);
    return fill;
  }

  private Set<String> parentsWithoutUserAccountOrName() {
    List<ParentChildLink> links =
        parentChildLinkRepository.findByStatusAndSuspendedAtIsNullAndValidUntilAfter(
            PENDING_KYC, LocalDate.now(clock));
    Set<String> withoutName = parentsOf(links, link -> !link.hasRecordedParentName());
    withoutName.removeAll(parentsOf(links, ParentChildLink::hasRecordedParentName));
    withoutName.removeAll(parentsWithUserAccount(withoutName));
    return withoutName;
  }

  private static Set<String> parentsOf(
      List<ParentChildLink> links, Predicate<ParentChildLink> condition) {
    return links.stream()
        .filter(condition)
        .map(ParentChildLink::getParentPersonalCode)
        .collect(toSet());
  }

  private Set<String> parentsWithUserAccount(Set<String> personalCodes) {
    return userRepository.findAllByPersonalCodeIn(List.copyOf(personalCodes)).stream()
        .map(User::getPersonalCode)
        .collect(toSet());
  }
}
