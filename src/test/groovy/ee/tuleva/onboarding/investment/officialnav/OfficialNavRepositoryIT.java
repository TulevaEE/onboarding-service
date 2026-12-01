package ee.tuleva.onboarding.investment.officialnav;

import static ee.tuleva.onboarding.instrument.OfficialNavSource.INVESCO;
import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.jdbc.test.autoconfigure.JdbcTest;
import org.springframework.context.annotation.Import;

@JdbcTest
@Import(OfficialNavRepository.class)
class OfficialNavRepositoryIT {

  private static final String INVESCO_EM = "IE00BMDBMY19";
  private static final Instant FETCHED_AT = Instant.parse("2026-11-30T18:00:00Z");

  @Autowired OfficialNavRepository repository;

  @Test
  void anInstrumentWithNoStoredNavHasNoLatestNavDate() {
    assertThat(repository.findLatestNavDate(INVESCO_EM)).isEmpty();
  }

  @Test
  void theLatestNavDateIsTheNewestDayStored() {
    repository.insertIfAbsent(nav(LocalDate.of(2026, 11, 26), "52.41741"));
    repository.insertIfAbsent(nav(LocalDate.of(2026, 11, 27), "51.50615"));

    assertThat(repository.findLatestNavDate(INVESCO_EM)).contains(LocalDate.of(2026, 11, 27));
  }

  @Test
  void aStoredNavIsReadBackForAnyLaterDayUntilANewerOneArrives() {
    var stored = nav(LocalDate.of(2026, 11, 27), "51.50615000");
    repository.insertIfAbsent(stored);

    assertThat(repository.findLatestOnOrBefore(INVESCO_EM, LocalDate.of(2026, 11, 30)))
        .contains(stored);
  }

  @Test
  void aNavPublishedAfterTheDayIsNotUsedForThatDay() {
    repository.insertIfAbsent(nav(LocalDate.of(2026, 11, 27), "51.50615"));

    assertThat(repository.findLatestOnOrBefore(INVESCO_EM, LocalDate.of(2026, 11, 26))).isEmpty();
  }

  @Test
  void aSecondNavForADayAlreadyStoredIsNotStoredAndTheFirstOneStays() {
    var first = nav(LocalDate.of(2026, 11, 27), "51.50615000");
    repository.insertIfAbsent(first);

    var storedAgain = repository.insertIfAbsent(nav(LocalDate.of(2026, 11, 27), "99.00000000"));

    assertThat(storedAgain).isFalse();
    assertThat(repository.findLatestOnOrBefore(INVESCO_EM, LocalDate.of(2026, 11, 27)))
        .contains(first);
  }

  private static OfficialNav nav(LocalDate navDate, String value) {
    return new OfficialNav(INVESCO_EM, navDate, new BigDecimal(value), "USD", INVESCO, FETCHED_AT);
  }
}
