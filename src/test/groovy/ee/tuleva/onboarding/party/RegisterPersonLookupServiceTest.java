package ee.tuleva.onboarding.party;

import static ch.qos.logback.classic.Level.ERROR;
import static ee.tuleva.onboarding.populationregister.PopulationRegisterPerson.Status.ALIVE;
import static java.nio.charset.StandardCharsets.UTF_8;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.springframework.http.HttpStatus.BAD_REQUEST;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import ee.tuleva.onboarding.populationregister.PopulationRegisterClient;
import ee.tuleva.onboarding.populationregister.PopulationRegisterException;
import ee.tuleva.onboarding.populationregister.PopulationRegisterPerson;
import ee.tuleva.onboarding.populationregister.PopulationRegisterResult;
import ee.tuleva.onboarding.populationregister.ResidentPerson;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpHeaders;
import org.springframework.web.client.HttpClientErrorException;

class RegisterPersonLookupServiceTest {

  private static final String REQUESTER = "38812121215";
  private static final String PERSON = "60001019906";
  private static final UUID MESSAGE_ID = UUID.fromString("5f0c7a52-6a0e-4c39-9d0c-0d4d0b6f1a11");

  private final PopulationRegisterClient register = mock(PopulationRegisterClient.class);
  private final ParentChildLinkRepository links = mock(ParentChildLinkRepository.class);
  private final GuardianLookupRepository guardianLookups = mock(GuardianLookupRepository.class);
  private final RegisterPersonLookupService service =
      new RegisterPersonLookupService(register, links, guardianLookups);
  private final ListAppender<ILoggingEvent> logged = new ListAppender<>();

  @BeforeEach
  void captureLog() {
    logged.start();
    logger().addAppender(logged);
  }

  @AfterEach
  void releaseLog() {
    logger().detachAppender(logged);
  }

  @Test
  void answersEveryCitizenshipTheRegisterRecords() {
    given(register.fetchPersonFresh(REQUESTER, PERSON)).willReturn(personOf(List.of("EE", "FI")));

    assertThat(service.lookUp(REQUESTER, PERSON))
        .isEqualTo(new RegisterPersonLookup(List.of("EE", "FI"), List.of(), MESSAGE_ID));
  }

  @Test
  void answersNoneWhereTheRegisterRecordsNone() {
    given(register.fetchPersonFresh(REQUESTER, PERSON)).willReturn(personOf(List.of()));

    assertThat(service.lookUp(REQUESTER, PERSON))
        .isEqualTo(new RegisterPersonLookup(List.of(), List.of(), MESSAGE_ID));
  }

  @Test
  void answersTheCitizenshipsAndTheResidenceCountryOfAResident() {
    given(register.fetchPersonWithResidenceFresh(REQUESTER, PERSON))
        .willReturn(
            new PopulationRegisterResult<>(
                new ResidentPerson(personOf(List.of("EE", "FI")).data(), "LV"), MESSAGE_ID));

    assertThat(service.lookUpWithResidence(REQUESTER, PERSON))
        .isEqualTo(new RegisterResidentLookup(List.of("EE", "FI"), List.of(), "LV", MESSAGE_ID));
  }

  @Test
  void bothLookupsAnswerTheUnmappedCodesBesideTheCitizenships() {
    var person =
        new PopulationRegisterPerson(
            PERSON, "Mari", "Maasikas", null, ALIVE, "EE", List.of("EE"), List.of("999"));
    given(register.fetchPersonFresh(REQUESTER, PERSON))
        .willReturn(new PopulationRegisterResult<>(person, MESSAGE_ID));
    given(register.fetchPersonWithResidenceFresh(REQUESTER, PERSON))
        .willReturn(new PopulationRegisterResult<>(new ResidentPerson(person, null), MESSAGE_ID));

    assertThat(service.lookUp(REQUESTER, PERSON))
        .isEqualTo(new RegisterPersonLookup(List.of("EE"), List.of("999"), MESSAGE_ID));
    assertThat(service.lookUpWithResidence(REQUESTER, PERSON))
        .isEqualTo(new RegisterResidentLookup(List.of("EE"), List.of("999"), null, MESSAGE_ID));
  }

  @Test
  void bothLookupsRecordTheNameWhereALinkOrAGuardianLookupHasNone() {
    given(register.fetchPersonFresh(REQUESTER, PERSON)).willReturn(personOf(List.of("EE")));
    given(register.fetchPersonWithResidenceFresh(REQUESTER, PERSON))
        .willReturn(
            new PopulationRegisterResult<>(
                new ResidentPerson(personOf(List.of("EE")).data(), "EE"), MESSAGE_ID));

    service.lookUp(REQUESTER, PERSON);
    service.lookUpWithResidence(REQUESTER, PERSON);

    verify(links, times(2)).recordMissingParentName(PERSON, "Mari", "Maasikas");
    verify(guardianLookups, times(2)).recordMissingGuardianName(PERSON, "Mari", "Maasikas");
  }

  @ParameterizedTest
  @CsvSource({"' ', Maasikas", "Mari, ''"})
  void recordsNoNameWithABlankPart(String firstName, String lastName) {
    given(register.fetchPersonFresh(REQUESTER, PERSON))
        .willReturn(personOf(firstName, lastName, List.of("EE")));

    service.lookUp(REQUESTER, PERSON);

    verifyNoInteractions(links, guardianLookups);
  }

  @Test
  void answersAndRecordsTheNameOfAGuardianLookupEvenWhenALinksCannotBeRecorded() {
    given(register.fetchPersonFresh(REQUESTER, PERSON)).willReturn(personOf(List.of("EE")));
    given(links.recordMissingParentName(PERSON, "Mari", "Maasikas"))
        .willThrow(new IllegalStateException("Cannot record the name of " + PERSON));

    assertThat(service.lookUp(REQUESTER, PERSON))
        .isEqualTo(new RegisterPersonLookup(List.of("EE"), List.of(), MESSAGE_ID));
    assertThat(logged.list)
        .singleElement()
        .satisfies(event -> assertThat(event.getFormattedMessage()).doesNotContain(PERSON));
    verify(guardianLookups).recordMissingGuardianName(PERSON, "Mari", "Maasikas");
  }

  @Test
  void failsAResidenceLookupTheRegisterRefuses() {
    given(register.fetchPersonWithResidenceFresh(REQUESTER, PERSON))
        .willThrow(new PopulationRegisterException("Rejected"));

    assertThatThrownBy(() -> service.lookUpWithResidence(REQUESTER, PERSON))
        .isInstanceOf(RegisterPersonLookupFailed.class)
        .hasNoCause();
  }

  @Test
  void failsWithoutLoggingTheRegistersAnswerWhichCanCarryCodes() {
    var refusal =
        HttpClientErrorException.create(
            "Unknown person " + PERSON,
            BAD_REQUEST,
            "Bad Request",
            new HttpHeaders(),
            "{\"detail\": \"Unknown person %s\"}".formatted(PERSON).getBytes(UTF_8),
            UTF_8);
    given(register.fetchPersonFresh(REQUESTER, PERSON))
        .willThrow(new PopulationRegisterException("Rejected", refusal));

    assertThatThrownBy(() -> service.lookUp(REQUESTER, PERSON))
        .isInstanceOf(RegisterPersonLookupFailed.class)
        .hasNoCause();

    assertThat(logged.list)
        .singleElement()
        .satisfies(
            event -> {
              assertThat(event.getLevel()).isEqualTo(ERROR);
              assertThat(event.getFormattedMessage()).contains("status=400").doesNotContain(PERSON);
              assertThat(event.getThrowableProxy()).isNull();
            });
  }

  private static PopulationRegisterResult<PopulationRegisterPerson> personOf(
      List<String> citizenships) {
    return personOf("Mari", "Maasikas", citizenships);
  }

  private static PopulationRegisterResult<PopulationRegisterPerson> personOf(
      String firstName, String lastName, List<String> citizenships) {
    return new PopulationRegisterResult<>(
        new PopulationRegisterPerson(
            PERSON, firstName, lastName, null, ALIVE, null, citizenships, List.of()),
        MESSAGE_ID);
  }

  private static Logger logger() {
    return (Logger) LoggerFactory.getLogger(RegisterPersonLookupService.class);
  }
}
