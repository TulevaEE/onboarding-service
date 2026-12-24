package ee.tuleva.onboarding.user.death;

import static ee.tuleva.onboarding.user.death.DeathDataCsv.csv;
import static ee.tuleva.onboarding.user.death.DeathDataCsv.death;
import static ee.tuleva.onboarding.user.death.DeathDataCsv.deathData;
import static java.util.stream.Collectors.toMap;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.BDDMockito.given;

import java.net.URI;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Map;
import java.util.Map.Entry;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.jdbc.test.autoconfigure.JdbcTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

@JdbcTest
@Import({MemberDeathDateImporter.class, MemberDeathDateRepository.class, DeathDataReader.class})
@TestPropertySource(
    properties =
        "death-data.urls="
            + MemberDeathDateImporterIT.EARLIER_YEARS
            + ","
            + MemberDeathDateImporterIT.CURRENT_YEAR)
class MemberDeathDateImporterIT {

  static final String EARLIER_YEARS = "https://opendata.example/surmaandmed_1981_2025.csv";
  static final String CURRENT_YEAR = "https://opendata.example/surmaandmed_jooksev_aasta.csv";

  private static final Instant JOINED = Instant.parse("2020-03-01T10:00:00Z");
  private static final LocalDate LAST_NOVEMBER = LocalDate.of(2025, 11, 30);
  private static final LocalDate THIS_DECEMBER = LocalDate.of(2026, 12, 10);

  private final AtomicInteger memberNumbers = new AtomicInteger(900_000);

  @MockitoBean DeathDataClient client;

  @Autowired MemberDeathDateImporter importer;

  @Autowired JdbcClient jdbcClient;

  @Test
  void membersInEitherDeathFileGetTheirDateOfDeathIncludingFormerMembers() {
    var diedLastYear = member("38888888888");
    var formerMemberDiedThisYear = formerMember("48888888888");
    member("37777777777");
    given(client.download(URI.create(EARLIER_YEARS)))
        .willReturn(deathData(death("38888888888", "2025-11-30")));
    given(client.download(URI.create(CURRENT_YEAR)))
        .willReturn(deathData(death("48888888888", "2026-12-10")));

    importer.importDatesOfDeath();

    assertThat(datesOfDeath())
        .containsExactlyInAnyOrderEntriesOf(
            Map.of(diedLastYear, LAST_NOVEMBER, formerMemberDiedThisYear, THIS_DECEMBER));
  }

  @Test
  void deathsOfPeopleWhoWereNeverMembersAreNotStored() {
    user("47777777777");
    given(client.download(URI.create(EARLIER_YEARS)))
        .willReturn(deathData(death("47777777777", "2025-11-30")));
    given(client.download(URI.create(CURRENT_YEAR))).willReturn(deathData());

    importer.importDatesOfDeath();

    assertThat(datesOfDeath()).isEmpty();
  }

  @Test
  void aCorrectedDateOfDeathReplacesTheStoredOneAndKeepsTheRestOfTheProfile() {
    var member = member("38888888888");
    profile(member, "et", LAST_NOVEMBER);
    given(client.download(URI.create(EARLIER_YEARS))).willReturn(deathData());
    given(client.download(URI.create(CURRENT_YEAR)))
        .willReturn(deathData(death("38888888888", "2026-12-10")));

    importer.importDatesOfDeath();

    assertThat(datesOfDeath()).containsExactlyEntriesOf(Map.of(member, THIS_DECEMBER));
    assertThat(language(member)).isEqualTo("et");
  }

  @Test
  void aFileWithoutTheDeathColumnsIsRefusedAndNothingIsStoredFromTheOtherFile() {
    member("38888888888");
    member("48888888888");
    given(client.download(URI.create(EARLIER_YEARS)))
        .willReturn(deathData(death("38888888888", "2025-11-30")));
    given(client.download(URI.create(CURRENT_YEAR)))
        .willReturn(
            csv(
                """
                <!DOCTYPE html>
                <html><body>Hooldustööd</body></html>
                """));

    assertThatThrownBy(importer::importDatesOfDeath).isInstanceOf(IllegalStateException.class);

    assertThat(datesOfDeath()).isEmpty();
  }

  private long member(String personalCode) {
    var userId = user(personalCode);
    jdbcClient
        .sql(
            """
            INSERT INTO member (user_id, member_number, created_date)
            VALUES (:userId, :memberNumber, :joined)
            """)
        .param("userId", userId)
        .param("memberNumber", memberNumbers.incrementAndGet())
        .param("joined", Timestamp.from(JOINED))
        .update();
    return userId;
  }

  private long formerMember(String personalCode) {
    var userId = member(personalCode);
    jdbcClient
        .sql("UPDATE member SET active = false WHERE user_id = :userId")
        .param("userId", userId)
        .update();
    return userId;
  }

  private long user(String personalCode) {
    jdbcClient
        .sql(
            """
            INSERT INTO users (active, personal_code, first_name, last_name, email,
                               created_date, updated_date)
            VALUES (true, :personalCode, 'Test', 'Isik', :email, :joined, :joined)
            """)
        .param("personalCode", personalCode)
        .param("email", personalCode + "@example.invalid")
        .param("joined", Timestamp.from(JOINED))
        .update();
    return jdbcClient
        .sql("SELECT id FROM users WHERE personal_code = :personalCode")
        .param("personalCode", personalCode)
        .query(Long.class)
        .single();
  }

  private void profile(long userId, String language, LocalDate dateOfDeath) {
    jdbcClient
        .sql(
            """
            INSERT INTO user_profile (user_id, language, date_of_death)
            VALUES (:userId, :language, :dateOfDeath)
            """)
        .param("userId", userId)
        .param("language", language)
        .param("dateOfDeath", dateOfDeath)
        .update();
  }

  private Map<Long, LocalDate> datesOfDeath() {
    return jdbcClient
        .sql("SELECT user_id, date_of_death FROM user_profile WHERE date_of_death IS NOT NULL")
        .query(
            (resultSet, rowNum) ->
                Map.entry(
                    resultSet.getLong("user_id"),
                    resultSet.getObject("date_of_death", LocalDate.class)))
        .stream()
        .collect(toMap(Entry::getKey, Entry::getValue));
  }

  private String language(long userId) {
    return jdbcClient
        .sql("SELECT language FROM user_profile WHERE user_id = :userId")
        .param("userId", userId)
        .query(String.class)
        .single();
  }
}
