package ee.tuleva.onboarding.user.death;

import static ee.tuleva.onboarding.user.death.DeathDataCsv.csv;
import static ee.tuleva.onboarding.user.death.DeathDataCsv.death;
import static ee.tuleva.onboarding.user.death.DeathDataCsv.deathData;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.LocalDate;
import java.util.Set;
import org.junit.jupiter.api.Test;

class DeathDataReaderTest {

  private static final Set<String> MEMBERS = Set.of("38888888888", "48888888888");

  private final DeathDataReader reader = new DeathDataReader();

  @Test
  void readsTheDatesOfDeathOfTheGivenPeopleOnly() {
    var csv =
        deathData(
            death("38888888888", "2026-12-10"),
            death("37777777777", "2026-12-11"),
            death("-", "2026-12-12"),
            death("48888888888", "2026-01-02"));

    assertThat(reader.datesOfDeath(csv, MEMBERS))
        .containsExactly(
            new DateOfDeath("38888888888", LocalDate.of(2026, 12, 10)),
            new DateOfDeath("48888888888", LocalDate.of(2026, 1, 2)));
  }

  @Test
  void namesWithSemicolonsAndQuotesDoNotShiftTheColumns() {
    var csv =
        csv(
            """
            eesnimi;perenimi;isikukood;synni_kp;surma_kp
            "Mari;Liis";"O""Test";"38888888888";"1950-01-01";"2026-12-10"
            "-";"Isik";"48888888888";"-";"2026-12-11"
            """);

    assertThat(reader.datesOfDeath(csv, MEMBERS))
        .containsExactly(
            new DateOfDeath("38888888888", LocalDate.of(2026, 12, 10)),
            new DateOfDeath("48888888888", LocalDate.of(2026, 12, 11)));
  }

  @Test
  void aFileWithOnlyTheHeaderHasNoDeathsYet() {
    assertThat(reader.datesOfDeath(deathData(), MEMBERS)).isEmpty();
  }

  @Test
  void aFileWithoutTheDateOfDeathColumnIsRefused() {
    var csv =
        csv(
            """
            eesnimi;perenimi;isikukood;synni_kp
            "Test";"Isik";"38888888888";"-"
            """);

    assertThatThrownBy(() -> reader.datesOfDeath(csv, MEMBERS))
        .isInstanceOf(IllegalStateException.class);
  }

  @Test
  void aPageThatIsNotTheDeathDataIsRefused() {
    var csv =
        csv(
            """
            <!DOCTYPE html>
            <html><body>Hooldustööd</body></html>
            """);

    assertThatThrownBy(() -> reader.datesOfDeath(csv, MEMBERS))
        .isInstanceOf(IllegalStateException.class);
  }

  @Test
  void aMembersRowWithoutAValidDateOfDeathIsSkippedAndTheOtherMembersAreStillRead() {
    var csv =
        csv(
            """
            eesnimi;perenimi;isikukood;synni_kp;surma_kp
            "Test";"Isik";"38888888888";"1950-01-01";"-"
            "Test";"Isik"
            "Test";"Isik";"47777777777"
            "Test";"Isik";"48888888888";"1950-01-01";"2026-12-11"
            """);

    assertThat(reader.datesOfDeath(csv, Set.of("38888888888", "47777777777", "48888888888")))
        .containsExactly(new DateOfDeath("48888888888", LocalDate.of(2026, 12, 11)));
  }
}
