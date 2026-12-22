package ee.tuleva.onboarding.populationregister;

import static ee.tuleva.onboarding.populationregister.PersonQueryRequest.RESIDENCE_ADDRESS_TYPE;
import static ee.tuleva.onboarding.populationregister.PersonQueryRequest.VALID_ADDRESS_STATUS;

import ee.tuleva.onboarding.country.CountryCodes;
import ee.tuleva.onboarding.populationregister.PersonResponse.Address;
import ee.tuleva.onboarding.populationregister.PersonResponse.AddressPart;
import ee.tuleva.onboarding.populationregister.PersonResponse.Code;
import java.util.List;
import java.util.Objects;
import java.util.regex.Pattern;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.Nullable;

@Slf4j
class ResidentPersonMapper {

  private static final Pattern ALPHA2 = Pattern.compile("[A-Z]{2}");
  private static final Pattern NUMERIC_COUNTRY = Pattern.compile("[0-9]{3}");
  private static final String ESTONIAN_ADDRESS_OF_THE_FORMER_ADDRESS_SYSTEM = "950";

  static ResidentPerson toResidentPerson(PersonResponse response) {
    return new ResidentPerson(PersonMapper.toPerson(response), toResidenceCountry(response));
  }

  private static @Nullable String toResidenceCountry(PersonResponse response) {
    List<Address> addresses = response.addresses();
    if (addresses == null) {
      return null;
    }
    List<Address> residences =
        addresses.stream()
            .filter(address -> hasCode(address.type(), RESIDENCE_ADDRESS_TYPE))
            .filter(address -> hasCode(address.status(), VALID_ADDRESS_STATUS))
            .toList();
    List<String> countries =
        residences.stream()
            .map(ResidentPersonMapper::toCountry)
            .filter(Objects::nonNull)
            .distinct()
            .toList();
    if (countries.isEmpty()) {
      warnOfUnnamedCountries(residences);
      return null;
    }
    boolean oneIsUnnamed = residences.stream().anyMatch(residence -> toCountry(residence) == null);
    if (countries.size() > 1 || oneIsUnnamed || !ALPHA2.matcher(countries.getFirst()).matches()) {
      log.error(
          "Population register residence is not one known country: countries={}, residences={}",
          countries,
          residences.size());
      throw new PopulationRegisterException(
          "Population register residence is not one known country: countries=" + countries);
    }
    return countries.getFirst();
  }

  private static void warnOfUnnamedCountries(List<Address> residences) {
    if (!residences.isEmpty()) {
      log.warn(
          "Population register names no country of a valid residence: residences={}",
          residences.size());
    }
  }

  private static @Nullable String toCountry(Address address) {
    AddressPart country = address.country();
    String code = country == null ? null : country.code();
    if (code == null || code.isBlank()) {
      return null;
    }
    if (ESTONIAN_ADDRESS_OF_THE_FORMER_ADDRESS_SYSTEM.equals(code)) {
      return "EE";
    }
    return NUMERIC_COUNTRY.matcher(code).matches() ? CountryCodes.numericToAlpha2(code) : code;
  }

  private static boolean hasCode(@Nullable Code value, String expected) {
    return value != null && expected.equals(value.code());
  }
}
