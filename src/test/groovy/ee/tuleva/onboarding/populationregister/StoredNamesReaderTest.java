package ee.tuleva.onboarding.populationregister;

import static ee.tuleva.onboarding.populationregister.PopulationRegisterQueryType.CUSTODY;
import static ee.tuleva.onboarding.populationregister.PopulationRegisterQueryType.IDENTITY;
import static ee.tuleva.onboarding.populationregister.PopulationRegisterQueryType.IDENTITY_WITH_RESIDENCE;
import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Stream;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.boot.jackson.autoconfigure.JacksonAutoConfiguration;
import org.springframework.boot.jpa.test.autoconfigure.TestEntityManager;
import org.springframework.context.annotation.Import;

@DataJpaTest
@Import({StoredNamesReader.class, StoredPersonResponseParser.class, JacksonAutoConfiguration.class})
class StoredNamesReaderTest {

  private static final String PERSON = "60001019906";
  private static final String OTHER_PERSON = "38812121215";
  private static final Instant IN_AUGUST = Instant.parse("2026-08-31T09:00:00Z");
  private static final Instant IN_OCTOBER = Instant.parse("2026-10-05T09:00:00Z");

  @Autowired private TestEntityManager entityManager;
  @Autowired private StoredNamesReader reader;

  @Test
  void readsTheLatestNameOfEachPersonAskedAbout() {
    persist(PERSON, IDENTITY, IN_AUGUST, named("MARI-LIIS", "ENDINE"));
    persist(PERSON, IDENTITY_WITH_RESIDENCE, IN_OCTOBER, named("MARI-LIIS", "UUS"));
    persist(OTHER_PERSON, IDENTITY, IN_OCTOBER, named("JAAN", "TAMM"));

    assertThat(reader.latestOf(List.of(PERSON)))
        .containsExactly(new StoredName(PERSON, "Mari-Liis", "Uus"));
    assertThat(reader.latestOf(List.of(PERSON, OTHER_PERSON)))
        .containsExactlyInAnyOrder(
            new StoredName(PERSON, "Mari-Liis", "Uus"),
            new StoredName(OTHER_PERSON, "Jaan", "Tamm"));
  }

  @Test
  void readsTheNameACustodyAnswerGivesOfThePersonAskedAbout() {
    persist(PERSON, CUSTODY, IN_OCTOBER, named("MARI", "TAMM"));

    assertThat(reader.latestOf(List.of(PERSON)))
        .containsExactly(new StoredName(PERSON, "Mari", "Tamm"));
  }

  @ParameterizedTest
  @MethodSource("answersWithoutAName")
  void goesBackPastALaterAnswerWithoutAName(@Nullable List<Map<String, Object>> later) {
    persist(PERSON, IDENTITY, IN_AUGUST, named("MARI", "TAMM"));
    persist(PERSON, IDENTITY, IN_OCTOBER, later);

    assertThat(reader.latestOf(List.of(PERSON)))
        .containsExactly(new StoredName(PERSON, "Mari", "Tamm"));
  }

  @ParameterizedTest
  @MethodSource("answersWithoutAName")
  void namesNoOneWithoutAnAnswerThatNamesThem(@Nullable List<Map<String, Object>> only) {
    persist(PERSON, IDENTITY, IN_OCTOBER, only);

    assertThat(reader.latestOf(List.of(PERSON, OTHER_PERSON))).isEmpty();
  }

  private static Stream<@Nullable List<Map<String, Object>>> answersWithoutAName() {
    return Stream.of(
        null,
        List.of(),
        List.of(Map.of("isikukood", PERSON)),
        named(" ", "TAMM"),
        named("MARI", ""),
        List.of(Map.of("eesnimi", List.of("MARI"))));
  }

  private static List<Map<String, Object>> named(String firstName, String lastName) {
    return List.of(Map.of("isikukood", PERSON, "eesnimi", firstName, "perekonnanimi", lastName));
  }

  private void persist(
      String personalCode,
      PopulationRegisterQueryType queryType,
      Instant answeredAt,
      @Nullable List<Map<String, Object>> response) {
    entityManager.persist(
        PopulationRegisterResponse.builder()
            .personalCode(personalCode)
            .queryType(queryType)
            .messageId(UUID.randomUUID())
            .response(response)
            .createdAt(answeredAt)
            .build());
    entityManager.flush();
    entityManager.clear();
  }
}
