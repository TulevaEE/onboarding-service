package ee.tuleva.onboarding.populationregister;

import static java.util.function.Predicate.not;

import ee.tuleva.onboarding.country.CountryCodes;
import ee.tuleva.onboarding.populationregister.PersonResponse.Citizenship;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.stream.Stream;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.Nullable;

@Slf4j
class CitizenshipMapper {

  static List<String> toCitizenships(PersonResponse response) {
    return citizenshipsIn(response)
        .map(CitizenshipMapper::toCitizenship)
        .filter(Objects::nonNull)
        .distinct()
        .toList();
  }

  static List<String> toUnmappedCodes(PersonResponse response) {
    List<String> unmapped =
        citizenshipsIn(response)
            .filter(citizenship -> toCitizenship(citizenship) == null)
            .flatMap(citizenship -> codeOf(citizenship).stream())
            .distinct()
            .toList();
    if (!unmapped.isEmpty()) {
      log.warn("Unmapped population register citizenships: codes={}", unmapped);
    }
    return unmapped;
  }

  static Optional<List<String>> toFullCitizenships(PersonResponse response) {
    List<Citizenship> listed = response.citizenships();
    if (listed == null || listed.isEmpty()) {
      return Optional.empty();
    }
    boolean everyOneIsMapped =
        Stream.concat(Stream.ofNullable(response.citizenship()), listed.stream())
            .allMatch(citizenship -> toCitizenship(citizenship) != null);
    return everyOneIsMapped ? Optional.of(toCitizenships(response)) : Optional.empty();
  }

  static @Nullable String toCitizenship(@Nullable Citizenship citizenship) {
    return citizenship == null
        ? null
        : CountryCodes.toKnownAlpha2(codeOf(citizenship).orElse(null));
  }

  private static Stream<Citizenship> citizenshipsIn(PersonResponse response) {
    return Stream.concat(
        Stream.ofNullable(response.citizenship()),
        Stream.ofNullable(response.citizenships()).flatMap(List::stream).filter(Objects::nonNull));
  }

  private static Optional<String> codeOf(Citizenship citizenship) {
    return Optional.ofNullable(citizenship.country())
        .map(PersonResponse.Code::code)
        .map(String::strip)
        .filter(not(String::isEmpty));
  }
}
