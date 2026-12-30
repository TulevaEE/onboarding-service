package ee.tuleva.onboarding.aml;

import static ee.tuleva.onboarding.aml.AmlCheckType.DOCUMENT;
import static ee.tuleva.onboarding.aml.AmlCheckType.OCCUPATION;
import static ee.tuleva.onboarding.aml.AmlCheckType.POLITICALLY_EXPOSED_PERSON;
import static ee.tuleva.onboarding.aml.AmlCheckType.POLITICALLY_EXPOSED_PERSON_AUTO;
import static ee.tuleva.onboarding.aml.AmlCheckType.POLITICALLY_EXPOSED_PERSON_OVERRIDE;
import static ee.tuleva.onboarding.aml.AmlCheckType.RESIDENCY_AUTO;
import static ee.tuleva.onboarding.aml.AmlCheckType.SANCTION;
import static ee.tuleva.onboarding.aml.AmlCheckType.SANCTION_OVERRIDE;
import static ee.tuleva.onboarding.aml.AmlCheckType.SK_NAME;
import static ee.tuleva.onboarding.aml.MandateAmlGate.passes;
import static ee.tuleva.onboarding.aml.MandateAmlGate.passesPep;
import static ee.tuleva.onboarding.aml.MandateAmlGate.passesSanction;
import static org.assertj.core.api.Assertions.assertThat;

import ee.tuleva.onboarding.aml.MandateAmlGate.RecentChecks;
import java.time.Instant;
import java.util.List;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;

class MandateAmlGateTest {

  private static final Instant JUNE = Instant.parse("2026-06-01T09:00:00Z");
  private static final Instant NOVEMBER = Instant.parse("2026-11-01T09:00:00Z");

  @Test
  void passesTheSanctionLegWhereTheLatestSanctionCheckPassed() {
    assertThat(passesSanction(checks(failed(SANCTION, 1L, JUNE), passed(SANCTION, 2L, NOVEMBER))))
        .isTrue();
  }

  @Test
  void failsTheSanctionLegWhereTheLatestSanctionCheckFailed() {
    assertThat(passesSanction(checks(passed(SANCTION, 1L, JUNE), failed(SANCTION, 2L, NOVEMBER))))
        .isFalse();
  }

  @Test
  void failsTheSanctionLegOnASanctionOverrideAlone() {
    assertThat(passesSanction(checks(passed(SANCTION_OVERRIDE, 1L, JUNE)))).isFalse();
    assertThat(passesSanction(checks())).isFalse();
  }

  @Test
  void passesThePepLegWithAnyPepDeclaration() {
    assertThat(passesPep(checks(failed(POLITICALLY_EXPOSED_PERSON, 1L, JUNE)))).isTrue();
  }

  @Test
  void passesThePepLegWithAnyAutomaticPepCheckOrOverrideThatPassed() {
    assertThat(
            passesPep(
                checks(
                    passed(POLITICALLY_EXPOSED_PERSON_AUTO, 1L, JUNE),
                    failed(POLITICALLY_EXPOSED_PERSON_AUTO, 2L, NOVEMBER))))
        .isTrue();
    assertThat(passesPep(checks(passed(POLITICALLY_EXPOSED_PERSON_OVERRIDE, 1L, JUNE)))).isTrue();
  }

  @Test
  void failsThePepLegWithOnlyFailedAutomaticPepChecksAndOverrides() {
    assertThat(
            passesPep(
                checks(
                    failed(POLITICALLY_EXPOSED_PERSON_AUTO, 1L, JUNE),
                    failed(POLITICALLY_EXPOSED_PERSON_OVERRIDE, 2L, NOVEMBER))))
        .isFalse();
    assertThat(passesPep(checks())).isFalse();
  }

  @Test
  void keepsTheSanctionAndPepLegsApart() {
    RecentChecks sanctionClearPepHit =
        checks(passed(SANCTION, 1L, JUNE), failed(POLITICALLY_EXPOSED_PERSON_AUTO, 2L, JUNE));

    assertThat(passesSanction(sanctionClearPepHit)).isTrue();
    assertThat(passesPep(sanctionClearPepHit)).isFalse();
  }

  @Test
  void passesTheMandateOnlyWithBothScreeningLegsAndTheOtherChecksPassed() {
    assertThat(passes(withOtherChecksPassed(passed(SANCTION, 1L, JUNE)))).isFalse();
    assertThat(passes(withOtherChecksPassed(passed(POLITICALLY_EXPOSED_PERSON_AUTO, 1L, JUNE))))
        .isFalse();
    assertThat(
            passes(
                withOtherChecksPassed(
                    passed(SANCTION, 1L, JUNE), passed(POLITICALLY_EXPOSED_PERSON_AUTO, 2L, JUNE))))
        .isTrue();
  }

  private static RecentChecks withOtherChecksPassed(AmlCheck... screenings) {
    return RecentChecks.of(
        Stream.concat(
                Stream.of(
                    passed(SK_NAME, 10L, JUNE),
                    passed(DOCUMENT, 11L, JUNE),
                    passed(OCCUPATION, 12L, JUNE),
                    passed(RESIDENCY_AUTO, 13L, JUNE)),
                Stream.of(screenings))
            .toList());
  }

  private static RecentChecks checks(AmlCheck... checks) {
    return RecentChecks.of(List.of(checks));
  }

  private static AmlCheck passed(AmlCheckType type, Long id, Instant createdTime) {
    return check(type, id, createdTime).success(true).build();
  }

  private static AmlCheck failed(AmlCheckType type, Long id, Instant createdTime) {
    return check(type, id, createdTime).success(false).build();
  }

  private static AmlCheck.AmlCheckBuilder check(AmlCheckType type, Long id, Instant createdTime) {
    return AmlCheck.builder()
        .id(id)
        .personalCode("38888888888")
        .type(type)
        .createdTime(createdTime);
  }
}
