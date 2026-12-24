package ee.tuleva.onboarding.kyc;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.Test;

class ResidenceHistoryTest {

  private static final Instant REQUESTED_AT = Instant.parse("2026-08-27T19:19:35Z");
  private static final Instant THIRTY_DAYS_BEFORE = daysBefore(30);

  @Test
  void asOf_leavesOutWhatWasDeclaredAfterTheMoment() {
    var history =
        new ResidenceHistory(
            List.of(declared("EE", daysBefore(400)), declared("FI", REQUESTED_AT.plusSeconds(1))));

    assertThat(history.asOf(REQUESTED_AT))
        .isEqualTo(new ResidenceHistory(List.of(declared("EE", daysBefore(400)))));
  }

  @Test
  void asOf_keepsWhatWasDeclaredAtTheMomentItself() {
    var history = new ResidenceHistory(List.of(declared("EE", REQUESTED_AT)));

    assertThat(history.asOf(REQUESTED_AT)).isEqualTo(history);
  }

  @Test
  void latestCountry_isTheCountryDeclaredLastWhateverTheOrderTheDeclarationsCameIn() {
    var history =
        new ResidenceHistory(
            List.of(declared("FI", daysBefore(10)), declared("EE", daysBefore(400))));

    assertThat(history.latestCountry()).contains("FI");
  }

  @Test
  void latestCountry_isEmptyWhenNothingWasDeclared() {
    assertThat(new ResidenceHistory(List.of()).latestCountry()).isEmpty();
  }

  @Test
  void latestCountry_skipsLaterDeclarationsNamingNoCountry() {
    var history =
        new ResidenceHistory(
            List.of(
                declared("EE", daysBefore(400)),
                new ResidenceDeclaration(daysBefore(10), " "),
                new ResidenceDeclaration(daysBefore(5), null)));

    assertThat(history.latestCountry()).contains("EE");
  }

  @Test
  void latestCountry_isEmptyWhenNoDeclarationNamesACountry() {
    var history =
        new ResidenceHistory(
            List.of(
                new ResidenceDeclaration(daysBefore(400), null),
                new ResidenceDeclaration(daysBefore(10), " ")));

    assertThat(history.latestCountry()).isEmpty();
  }

  @Test
  void latestCountry_isInUpperCase() {
    var history = new ResidenceHistory(List.of(declared("ee", daysBefore(400))));

    assertThat(history.latestCountry()).contains("EE");
  }

  @Test
  void changedSince_whenACountryDeclaredSinceDiffersFromTheOneStandingBefore() {
    var history =
        new ResidenceHistory(
            List.of(declared("EE", daysBefore(400)), declared("FI", daysBefore(10))));

    assertThat(history.changedSince(THIRTY_DAYS_BEFORE)).isTrue();
  }

  @Test
  void changedSince_notWhenTheChangeCameBefore() {
    var history =
        new ResidenceHistory(
            List.of(declared("EE", daysBefore(400)), declared("FI", daysBefore(40))));

    assertThat(history.changedSince(THIRTY_DAYS_BEFORE)).isFalse();
  }

  @Test
  void changedSince_notWhenTheChangeWasDeclaredAtTheMomentItself() {
    var history =
        new ResidenceHistory(
            List.of(declared("EE", daysBefore(400)), declared("FI", THIRTY_DAYS_BEFORE)));

    assertThat(history.changedSince(THIRTY_DAYS_BEFORE)).isFalse();
  }

  @Test
  void changedSince_notForTheFirstCountryEverDeclared() {
    var history = new ResidenceHistory(List.of(declared("EE", daysBefore(5))));

    assertThat(history.changedSince(THIRTY_DAYS_BEFORE)).isFalse();
  }

  @Test
  void changedSince_whenTheDeclarationsSinceNameTwoCountries() {
    var history =
        new ResidenceHistory(
            List.of(declared("FI", daysBefore(10)), declared("EE", daysBefore(5))));

    assertThat(history.changedSince(THIRTY_DAYS_BEFORE)).isTrue();
  }

  @Test
  void changedSince_notWhenTheSameCountryIsDeclaredAgainInAnotherCase() {
    var history =
        new ResidenceHistory(
            List.of(declared("EE", daysBefore(400)), declared("ee", daysBefore(10))));

    assertThat(history.changedSince(THIRTY_DAYS_BEFORE)).isFalse();
  }

  @Test
  void changedSince_notByADeclarationNamingNoCountry() {
    var history =
        new ResidenceHistory(
            List.of(
                declared("EE", daysBefore(400)), new ResidenceDeclaration(daysBefore(10), null)));

    assertThat(history.changedSince(THIRTY_DAYS_BEFORE)).isFalse();
  }

  @Test
  void changedSince_comparesOnlyWithTheCountryStandingJustBefore() {
    var history =
        new ResidenceHistory(
            List.of(
                declared("FI", daysBefore(400)),
                declared("EE", daysBefore(100)),
                declared("EE", daysBefore(10))));

    assertThat(history.changedSince(THIRTY_DAYS_BEFORE)).isFalse();
  }

  @Test
  void changedSince_comparesWithTheLastCountryNamedBeforeEvenWhenALaterDeclarationNamedNone() {
    var history =
        new ResidenceHistory(
            List.of(
                declared("EE", daysBefore(400)),
                new ResidenceDeclaration(daysBefore(40), null),
                declared("FI", daysBefore(10))));

    assertThat(history.changedSince(THIRTY_DAYS_BEFORE)).isTrue();
  }

  @Test
  void firstNamedSince_whenTheFirstCountryEverNamedIsDeclaredSince() {
    var history = new ResidenceHistory(List.of(declared("EE", daysBefore(5))));

    assertThat(history.firstNamedSince(THIRTY_DAYS_BEFORE)).isTrue();
  }

  @Test
  void firstNamedSince_whenTheDeclarationsBeforeNamedNoCountry() {
    var history =
        new ResidenceHistory(
            List.of(
                new ResidenceDeclaration(daysBefore(400), null), declared("EE", daysBefore(5))));

    assertThat(history.firstNamedSince(THIRTY_DAYS_BEFORE)).isTrue();
  }

  @Test
  void firstNamedSince_notWhenACountryWasNamedBefore() {
    var history =
        new ResidenceHistory(
            List.of(declared("EE", daysBefore(400)), declared("FI", daysBefore(10))));

    assertThat(history.firstNamedSince(THIRTY_DAYS_BEFORE)).isFalse();
  }

  @Test
  void firstNamedSince_notWhenNoCountryIsNamedSince() {
    var history = new ResidenceHistory(List.of(new ResidenceDeclaration(daysBefore(5), null)));

    assertThat(history.firstNamedSince(THIRTY_DAYS_BEFORE)).isFalse();
    assertThat(new ResidenceHistory(List.of()).firstNamedSince(THIRTY_DAYS_BEFORE)).isFalse();
  }

  @Test
  void orElse_takesTheOwnCountryAtEveryDeclarationOfEitherOnceOneIsNamed() {
    var own =
        new ResidenceHistory(
            List.of(declared("EE", daysBefore(400)), declared("FI", daysBefore(5))));
    var fallback = new ResidenceHistory(List.of(declared("LV", daysBefore(100))));

    assertThat(own.orElse(fallback))
        .isEqualTo(
            new ResidenceHistory(
                List.of(
                    declared("EE", daysBefore(400)),
                    declared("EE", daysBefore(100)),
                    declared("FI", daysBefore(5)))));
  }

  @Test
  void orElse_takesTheFallbackCountryWhileNothingOwnNamesOne() {
    var own =
        new ResidenceHistory(
            List.of(
                new ResidenceDeclaration(daysBefore(300), null), declared("FI", daysBefore(5))));
    var fallback = new ResidenceHistory(List.of(declared("EE", daysBefore(200))));

    assertThat(own.orElse(fallback))
        .isEqualTo(
            new ResidenceHistory(
                List.of(
                    new ResidenceDeclaration(daysBefore(300), null),
                    declared("EE", daysBefore(200)),
                    declared("FI", daysBefore(5)))));
  }

  @Test
  void orElse_keepsAHistoryWithoutAFallbackAsItsOwnCountries() {
    var own =
        new ResidenceHistory(
            List.of(
                declared("EE", daysBefore(400)), new ResidenceDeclaration(daysBefore(5), null)));

    assertThat(own.orElse(new ResidenceHistory(List.of())).latestCountry()).contains("EE");
    assertThat(own.orElse(new ResidenceHistory(List.of())).changedSince(THIRTY_DAYS_BEFORE))
        .isFalse();
  }

  @Test
  void declaredAnythingBy_whenADeclarationCameAtOrBeforeTheMomentWhateverItNamed() {
    var history =
        new ResidenceHistory(
            List.of(
                new ResidenceDeclaration(THIRTY_DAYS_BEFORE, null), declared("EE", daysBefore(5))));

    assertThat(history.declaredAnythingBy(THIRTY_DAYS_BEFORE)).isTrue();
    assertThat(history.declaredAnythingBy(THIRTY_DAYS_BEFORE.minusSeconds(1))).isFalse();
  }

  private static ResidenceDeclaration declared(String countryCode, Instant declaredAt) {
    return new ResidenceDeclaration(declaredAt, countryCode);
  }

  private static Instant daysBefore(int days) {
    return REQUESTED_AT.minus(Duration.ofDays(days));
  }
}
