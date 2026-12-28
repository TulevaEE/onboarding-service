package ee.tuleva.onboarding.populationregister;

import static org.assertj.core.api.Assertions.assertThat;

import ee.tuleva.onboarding.populationregister.PersonResponse.Citizenship;
import ee.tuleva.onboarding.populationregister.PersonResponse.Code;
import java.util.Arrays;
import java.util.List;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class CitizenshipMapperTest {

  @Test
  void theMainCitizenshipAloneIsNoFullList() {
    var person = person("233", null);

    assertThat(person.fullCitizenships()).isNull();
    assertThat(person.person().citizenships()).containsExactly("EE");
  }

  @Test
  void anEmptyListIsNoFullList() {
    var person = person("233", List.of());

    assertThat(person.fullCitizenships()).isNull();
    assertThat(person.person().citizenships()).containsExactly("EE");
  }

  @Test
  void aListWithAnUnmappedEntryIsNoFullListButKeepsEveryMappedCountry() {
    var person = person("233", citizenships("233", "643", "999"));

    assertThat(person.fullCitizenships()).isNull();
    assertThat(person.person().citizenships()).containsExactly("EE", "RU");
  }

  @ParameterizedTest
  @ValueSource(strings = {"XXX", "898", "XX", "RIIK", ""})
  void aListWithAnEntryThatIsNoCountryIsNoFullListAndTheEntryIsLeftOut(String code) {
    var person = person("233", citizenships("233", "643", code));

    assertThat(person.fullCitizenships()).isNull();
    assertThat(person.person().citizenships()).containsExactly("EE", "RU");
  }

  @Test
  void eachUnmappedCodeIsKeptOnceBesideTheMappedCountries() {
    var person = person("898", citizenships("898", "643", " XXX ", ""));

    assertThat(person.person().citizenships()).containsExactly("RU");
    assertThat(person.person().unmappedCitizenshipCodes()).containsExactly("898", "XXX");
  }

  @Test
  void aThreeLetterCountryCodeIsMapped() {
    var person = person("EST", citizenships("EST", "RUS"));

    assertThat(person.fullCitizenships()).containsExactly("EE", "RU");
    assertThat(person.person().citizenship()).isEqualTo("EE");
  }

  @Test
  void anUnmappedMainCitizenshipLeavesNoFullList() {
    assertThat(person("999", citizenships("643")).fullCitizenships()).isNull();
  }

  @Test
  void aListWithAnEntryWithoutACountryIsNoFullList() {
    var list = List.of(citizenship("233"), new Citizenship(null));

    assertThat(person("233", list).fullCitizenships()).isNull();
  }

  @Test
  void aListWithAnEmptyEntryIsNoFullList() {
    assertThat(person("233", Arrays.asList(citizenship("233"), null)).fullCitizenships()).isNull();
  }

  @Test
  void aListWithEveryEntryMappedIsTheFullList() {
    var person = person("233", citizenships("233", "643"));

    assertThat(person.fullCitizenships()).containsExactly("EE", "RU");
    assertThat(person.person().citizenships()).containsExactly("EE", "RU");
    assertThat(person.person().unmappedCitizenshipCodes()).isEmpty();
  }

  private static PersonWithFullCitizenships person(
      String mainCitizenship, @Nullable List<Citizenship> citizenships) {
    return PersonMapper.toPersonWithFullCitizenships(
        new PersonResponse(
            "38888888888",
            "JAAN",
            "TAMM",
            null,
            new Code("E", null),
            citizenship(mainCitizenship),
            citizenships,
            null,
            null));
  }

  private static List<Citizenship> citizenships(String... codes) {
    return Arrays.stream(codes).map(CitizenshipMapperTest::citizenship).toList();
  }

  private static Citizenship citizenship(String code) {
    return new Citizenship(new Code(code, null));
  }
}
