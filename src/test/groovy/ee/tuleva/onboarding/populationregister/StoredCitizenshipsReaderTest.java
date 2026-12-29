package ee.tuleva.onboarding.populationregister;

import static ee.tuleva.onboarding.populationregister.PopulationRegisterQueryType.CUSTODY;
import static ee.tuleva.onboarding.populationregister.PopulationRegisterQueryType.IDENTITY;
import static ee.tuleva.onboarding.populationregister.PopulationRegisterQueryType.IDENTITY_WITH_EMAIL;
import static java.util.Collections.singletonList;
import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.boot.jackson.autoconfigure.JacksonAutoConfiguration;
import org.springframework.boot.jpa.test.autoconfigure.TestEntityManager;
import org.springframework.context.annotation.Import;

@DataJpaTest
@Import({
  StoredCitizenshipsReader.class,
  StoredPersonResponseParser.class,
  JacksonAutoConfiguration.class
})
class StoredCitizenshipsReaderTest {

  private static final String PERSON = "60001019906";
  private static final String OTHER_PERSON = "38812121215";
  private static final Instant IN_AUGUST = Instant.parse("2026-08-31T09:00:00Z");
  private static final Instant IN_OCTOBER = Instant.parse("2026-10-05T09:00:00Z");

  @Autowired private TestEntityManager entityManager;
  @Autowired private StoredCitizenshipsReader reader;

  @Test
  void readsEveryCitizenshipWithTheMessageAndTimeOfItsAnswer() {
    UUID messageId = persist(PERSON, IDENTITY, IN_AUGUST, person("233", "233", "246"));

    assertThat(reader.latestFullListsOf(List.of(PERSON)))
        .containsExactly(new StoredCitizenships(PERSON, List.of("EE", "FI"), messageId, IN_AUGUST));
  }

  @Test
  void readsTheLatestFullListOfEachPersonAskedAbout() {
    persist(PERSON, IDENTITY, IN_AUGUST, person("233", "233"));
    UUID latest = persist(PERSON, IDENTITY, IN_OCTOBER, person("246", "246"));
    persist(OTHER_PERSON, IDENTITY, IN_OCTOBER, person("233", "233"));

    assertThat(reader.latestFullListsOf(List.of(PERSON)))
        .containsExactly(new StoredCitizenships(PERSON, List.of("FI"), latest, IN_OCTOBER));
    assertThat(reader.latestFullListsOf(List.of(PERSON, OTHER_PERSON)))
        .extracting(StoredCitizenships::personalCode)
        .containsExactlyInAnyOrder(PERSON, OTHER_PERSON);
  }

  @Test
  void passesOverAnAnswerThatNamesOnlyTheMainCitizenship() {
    persist(PERSON, IDENTITY, IN_OCTOBER, person("233"));
    persist(OTHER_PERSON, IDENTITY, IN_OCTOBER, Map.of("pohiKodakondsus", country("233")));

    assertThat(reader.latestFullListsOf(List.of(PERSON, OTHER_PERSON))).isEmpty();
  }

  @Test
  void readsAFullListThatALaterCustodyAnswerFollows() {
    UUID full = persist(PERSON, IDENTITY, IN_AUGUST, person("233", "233"));
    persist(PERSON, CUSTODY, IN_OCTOBER, Map.of("isikukood", PERSON));

    assertThat(reader.latestFullListsOf(List.of(PERSON)))
        .containsExactly(new StoredCitizenships(PERSON, List.of("EE"), full, IN_AUGUST));
  }

  @Test
  void passesOverAListWithACountryItCannotName() {
    persist(PERSON, IDENTITY, IN_AUGUST, person("233", "233", "999"));

    assertThat(reader.latestFullListsOf(List.of(PERSON))).isEmpty();
  }

  @ParameterizedTest
  @MethodSource("answersWithoutAFullList")
  void neverGoesBackPastALaterAnswerWithoutAFullList(List<Map<String, Object>> later) {
    persist(PERSON, IDENTITY, IN_AUGUST, person("233", "233"));
    persistAnswer(PERSON, IDENTITY_WITH_EMAIL, IN_OCTOBER, later);
    persist(OTHER_PERSON, IDENTITY, IN_AUGUST, person("233", "233"));

    assertThat(reader.latestFullListsOf(List.of(PERSON, OTHER_PERSON)))
        .extracting(StoredCitizenships::personalCode)
        .containsExactly(OTHER_PERSON);
  }

  private static Stream<List<Map<String, Object>>> answersWithoutAFullList() {
    return Stream.of(
        List.of(person("246")),
        List.of(person("233", "233", "999")),
        List.of(Map.of("isikukood", PERSON)),
        List.of(Map.of("kodakondsused", "233")),
        List.of(),
        singletonList(null));
  }

  @Test
  void passesOverAnErasedAnswer() {
    persistAnswer(PERSON, IDENTITY, IN_AUGUST, null);

    assertThat(reader.latestFullListsOf(List.of(PERSON))).isEmpty();
  }

  private static Map<String, Object> person(String mainCitizenship, String... citizenships) {
    Map<String, Object> person = new HashMap<>();
    person.put("isikukood", PERSON);
    person.put("pohiKodakondsus", country(mainCitizenship));
    person.put(
        "kodakondsused",
        Arrays.stream(citizenships).map(StoredCitizenshipsReaderTest::country).toList());
    return person;
  }

  private static Map<String, Object> country(String code) {
    return Map.of("riik", Map.of("elemendiKood", code));
  }

  private UUID persist(
      String personalCode,
      PopulationRegisterQueryType queryType,
      Instant answeredAt,
      Map<String, Object> person) {
    return persistAnswer(personalCode, queryType, answeredAt, List.of(person));
  }

  private UUID persistAnswer(
      String personalCode,
      PopulationRegisterQueryType queryType,
      Instant answeredAt,
      List<Map<String, Object>> response) {
    UUID messageId = UUID.randomUUID();
    entityManager.persist(
        PopulationRegisterResponse.builder()
            .personalCode(personalCode)
            .queryType(queryType)
            .messageId(messageId)
            .response(response)
            .createdAt(answeredAt)
            .build());
    entityManager.flush();
    entityManager.clear();
    return messageId;
  }
}
