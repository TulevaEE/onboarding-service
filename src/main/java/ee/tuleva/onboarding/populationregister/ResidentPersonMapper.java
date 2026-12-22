package ee.tuleva.onboarding.populationregister;

import static ee.tuleva.onboarding.populationregister.PersonQueryRequest.RESIDENCE_ADDRESS_TYPE;
import static ee.tuleva.onboarding.populationregister.PersonQueryRequest.VALID_ADDRESS_STATUS;

import ee.tuleva.onboarding.country.CountryCodes;
import ee.tuleva.onboarding.populationregister.PersonResponse.Address;
import ee.tuleva.onboarding.populationregister.PersonResponse.Code;
import java.util.List;
import java.util.Objects;
import java.util.regex.Pattern;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.Nullable;

@Slf4j
class ResidentPersonMapper {

  private static final Pattern ALPHA2 = Pattern.compile("[A-Z]{2}");

  static ResidentPerson toResidentPerson(PersonResponse response) {
    return new ResidentPerson(PersonMapper.toPerson(response), toResidenceCountry(response));
  }

  private static @Nullable String toResidenceCountry(PersonResponse response) {
    List<Address> addresses = response.addresses();
    if (addresses == null) {
      return null;
    }
    List<String> countries =
        addresses.stream()
            .filter(address -> hasCode(address.type(), RESIDENCE_ADDRESS_TYPE))
            .filter(address -> hasCode(address.status(), VALID_ADDRESS_STATUS))
            .map(Address::country)
            .filter(Objects::nonNull)
            .map(country -> CountryCodes.numericToAlpha2(country.code()))
            .filter(Objects::nonNull)
            .distinct()
            .toList();
    if (countries.isEmpty()) {
      return null;
    }
    if (countries.size() > 1 || !ALPHA2.matcher(countries.getFirst()).matches()) {
      log.error("Population register residence is not one known country: countries={}", countries);
      throw new PopulationRegisterException(
          "Population register residence is not one known country: countries=" + countries);
    }
    return countries.getFirst();
  }

  private static boolean hasCode(@Nullable Code value, String expected) {
    return value != null && expected.equals(value.code());
  }
}
