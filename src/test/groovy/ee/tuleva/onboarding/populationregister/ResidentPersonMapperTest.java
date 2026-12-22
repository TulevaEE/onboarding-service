package ee.tuleva.onboarding.populationregister;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ee.tuleva.onboarding.populationregister.PersonResponse.Address;
import ee.tuleva.onboarding.populationregister.PersonResponse.AddressPart;
import ee.tuleva.onboarding.populationregister.PersonResponse.Code;
import java.util.List;
import org.junit.jupiter.api.Test;

class ResidentPersonMapperTest {

  @Test
  void answersTheCountryOfValidResidencesInOneCountry() {
    var resident =
        ResidentPersonMapper.toResidentPerson(livingIn(residence("398"), residence("398")));

    assertThat(resident.residenceCountry()).isEqualTo("KZ");
  }

  @Test
  void failsWhereValidResidencesAreInSeveralCountries() {
    var response = livingIn(residence("233"), residence("643"));

    assertThatThrownBy(() -> ResidentPersonMapper.toResidentPerson(response))
        .isInstanceOf(PopulationRegisterException.class)
        .hasMessageContaining("[EE, RU]");
  }

  private static PersonResponse livingIn(Address... addresses) {
    return new PersonResponse(
        "48888888888", "MARI", "TAMM", null, code("E"), null, null, List.of(addresses), null);
  }

  private static Address residence(String country) {
    return new Address(new AddressPart(country), code("A1"), code("AK1"));
  }

  private static Code code(String value) {
    return new Code(value, null);
  }
}
