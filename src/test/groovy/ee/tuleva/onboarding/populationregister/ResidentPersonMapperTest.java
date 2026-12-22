package ee.tuleva.onboarding.populationregister;

import static ch.qos.logback.classic.Level.WARN;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import ee.tuleva.onboarding.populationregister.PersonResponse.Address;
import ee.tuleva.onboarding.populationregister.PersonResponse.AddressPart;
import ee.tuleva.onboarding.populationregister.PersonResponse.Code;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;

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
        .isInstanceOf(PopulationRegisterException.class);
  }

  @Test
  void answersNoCountryAndWarnsWhereTheOnlyValidResidenceNamesNone() {
    var logged = new ListAppender<ILoggingEvent>();
    var logger = (Logger) LoggerFactory.getLogger(ResidentPersonMapper.class);
    logged.start();
    logger.addAppender(logged);

    var resident = ResidentPersonMapper.toResidentPerson(livingIn(residenceWithoutACountry()));
    logger.detachAppender(logged);

    assertThat(resident.residenceCountry()).isNull();
    assertThat(logged.list).extracting(ILoggingEvent::getLevel).containsExactly(WARN);
  }

  @Test
  void readsAnAddressOfTheFormerEstonianAddressSystemAsEstonian() {
    var resident =
        ResidentPersonMapper.toResidentPerson(livingIn(residence("950"), residence("233")));

    assertThat(resident.residenceCountry()).isEqualTo("EE");
  }

  @Test
  void failsWhereTheCodeIsNotACountrysThreeDigits() {
    var response = livingIn(residence("8"));

    assertThatThrownBy(() -> ResidentPersonMapper.toResidentPerson(response))
        .isInstanceOf(PopulationRegisterException.class);
  }

  @Test
  void failsWhereOneOfTheValidResidencesNamesNoCountry() {
    var response = livingIn(residence("233"), residenceWithoutACountry());

    assertThatThrownBy(() -> ResidentPersonMapper.toResidentPerson(response))
        .isInstanceOf(PopulationRegisterException.class);
  }

  @Test
  void readsNoCountryFromAFormerResidenceOrAnotherKindOfAddress() {
    var resident =
        ResidentPersonMapper.toResidentPerson(
            livingIn(
                new Address(new AddressPart("643"), code("A1"), code("AK2")),
                new Address(new AddressPart("643"), code("A3"), code("AK1")),
                residence("233")));

    assertThat(resident.residenceCountry()).isEqualTo("EE");
  }

  private static PersonResponse livingIn(Address... addresses) {
    return new PersonResponse(
        "48888888888", "MARI", "TAMM", null, code("E"), null, null, List.of(addresses), null);
  }

  private static Address residence(String country) {
    return new Address(new AddressPart(country), code("A1"), code("AK1"));
  }

  private static Address residenceWithoutACountry() {
    return new Address(null, code("A1"), code("AK1"));
  }

  private static Code code(String value) {
    return new Code(value, null);
  }
}
