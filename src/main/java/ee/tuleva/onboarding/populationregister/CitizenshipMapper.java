package ee.tuleva.onboarding.populationregister;

import ee.tuleva.onboarding.country.CountryCodes;
import ee.tuleva.onboarding.populationregister.PersonResponse.Citizenship;
import ee.tuleva.onboarding.populationregister.PersonResponse.Code;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.stream.Stream;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.Nullable;

@Slf4j
class CitizenshipMapper {

  static List<String> toCitizenships(PersonResponse response) {
    var all =
        Stream.concat(
            Stream.of(response.citizenship()),
            response.citizenships() == null ? Stream.of() : response.citizenships().stream());
    return all.map(CitizenshipMapper::toCitizenship).filter(Objects::nonNull).distinct().toList();
  }

  static Optional<List<String>> toFullCitizenships(PersonResponse response) {
    List<Citizenship> listed = response.citizenships();
    if (listed == null || listed.isEmpty()) {
      return Optional.empty();
    }
    boolean oneIsUnmapped =
        Stream.concat(Stream.ofNullable(response.citizenship()), listed.stream())
            .anyMatch(citizenship -> toCitizenship(citizenship) == null);
    return oneIsUnmapped ? Optional.empty() : Optional.of(toCitizenships(response));
  }

  static @Nullable String toCitizenship(@Nullable Citizenship citizenship) {
    Code country = citizenship == null ? null : citizenship.country();
    if (country == null || country.code() == null || country.code().isBlank()) {
      return null;
    }
    String alpha2 = CountryCodes.toKnownAlpha2(country.code());
    if (alpha2 == null) {
      log.warn("Dropping unmapped population register citizenship: code={}", country.code());
    }
    return alpha2;
  }
}
