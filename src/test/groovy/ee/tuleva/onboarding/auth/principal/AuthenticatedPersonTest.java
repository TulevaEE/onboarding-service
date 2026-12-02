package ee.tuleva.onboarding.auth.principal;

import static ee.tuleva.onboarding.auth.AuthenticatedPersonFixture.sampleAuthenticatedPersonAndMember;
import static ee.tuleva.onboarding.auth.AuthenticatedPersonFixture.sampleAuthenticatedPersonLegalEntity;
import static ee.tuleva.onboarding.auth.role.RoleType.LEGAL_ENTITY;
import static ee.tuleva.onboarding.auth.role.RoleType.PERSON;
import static org.assertj.core.api.Assertions.assertThat;

import ee.tuleva.onboarding.auth.role.Role;
import java.time.LocalDate;
import org.junit.jupiter.api.Test;

class AuthenticatedPersonTest {

  private static final String MINOR_PERSONAL_CODE = "61506150006";
  private static final String ADULT_PERSONAL_CODE = "38501010002";

  @Test
  void roleIsNullWhenNotSetInBuilder() {
    var person = AuthenticatedPerson.builder().personalCode("38501010002").build();

    assertThat(person.getRole()).isNull();
  }

  @Test
  void roleCanBeSetToCompany() {
    var person = sampleAuthenticatedPersonLegalEntity().build();

    assertThat(person.getRole()).isEqualTo(new Role(LEGAL_ENTITY, "12345678", "Acme OÜ"));
    assertThat(person.getRoleCode()).isEqualTo("12345678");
    assertThat(person.getRoleType()).isEqualTo(LEGAL_ENTITY);
  }

  @Test
  void toStringShowsRoleContext() {
    var person = sampleAuthenticatedPersonAndMember().build();
    assertThat(person.toString()).isEqualTo(person.getPersonalCode());

    var legalEntity = sampleAuthenticatedPersonLegalEntity().build();
    assertThat(legalEntity.toString()).contains(legalEntity.getPersonalCode()).contains("12345678");
  }

  @Test
  void toStringWorksWithoutRole() {
    var person = AuthenticatedPerson.builder().personalCode("1212").build();

    assertThat(person.toString()).isEqualTo("1212");
  }

  @Test
  void isActingAsSelfWhenRoleMatchesPersonalCode() {
    var person = sampleAuthenticatedPersonAndMember().build();

    assertThat(person.isActingAsSelf()).isTrue();
  }

  @Test
  void isNotActingAsSelfWhenRepresentingLegalEntity() {
    var person = sampleAuthenticatedPersonLegalEntity().build();

    assertThat(person.isActingAsSelf()).isFalse();
  }

  @Test
  void isNotActingAsSelfWhenRepresentingAnotherPerson() {
    var person =
        sampleAuthenticatedPersonAndMember()
            .role(new Role(PERSON, "61506150006", "Child Name"))
            .build();

    assertThat(person.isActingAsSelf()).isFalse();
  }

  @Test
  void representsAnotherPersonWhenTheRoleIsAnotherPerson() {
    var person =
        sampleAuthenticatedPersonAndMember()
            .role(new Role(PERSON, "61506150006", "Child Name"))
            .build();

    assertThat(person.isRepresentingAnotherPerson()).isTrue();
  }

  @Test
  void representsNoOtherPersonAsThemselvesForACompanyOrWithoutARole() {
    assertThat(sampleAuthenticatedPersonAndMember().build().isRepresentingAnotherPerson())
        .isFalse();
    assertThat(sampleAuthenticatedPersonLegalEntity().build().isRepresentingAnotherPerson())
        .isFalse();
    assertThat(
            AuthenticatedPerson.builder()
                .personalCode("38501010002")
                .build()
                .isRepresentingAnotherPerson())
        .isFalse();
  }

  @Test
  void isActingAsSelfWhenRoleIsNull() {
    var person = AuthenticatedPerson.builder().personalCode("38501010002").build();

    assertThat(person.isActingAsSelf()).isTrue();
  }

  @Test
  void representedPersonalCodeIsTheOwnPersonalCodeWhenActingAsSelf() {
    var person = sampleAuthenticatedPersonAndMember().build();

    assertThat(person.getRepresentedPersonalCode()).isEqualTo(person.getPersonalCode());
  }

  @Test
  void representedPersonalCodeIsTheRoleCodeWhenRepresentingAnotherPerson() {
    var person =
        sampleAuthenticatedPersonAndMember()
            .role(new Role(PERSON, "61506150006", "Child Name"))
            .build();

    assertThat(person.getRepresentedPersonalCode()).isEqualTo("61506150006");
  }

  @Test
  void representedPersonalCodeFallsBackToTheOwnPersonalCodeForALegalEntityRole() {
    var person = sampleAuthenticatedPersonLegalEntity().build();

    assertThat(person.getRepresentedPersonalCode()).isEqualTo(person.getPersonalCode());
  }

  @Test
  void representedPersonalCodeIsTheOwnPersonalCodeWhenRoleIsNull() {
    var person = AuthenticatedPerson.builder().personalCode("38501010002").build();

    assertThat(person.getRepresentedPersonalCode()).isEqualTo("38501010002");
  }

  @Test
  void isLegalEntityWhenRepresentingCompany() {
    var person = sampleAuthenticatedPersonLegalEntity().build();

    assertThat(person.isLegalEntity()).isTrue();
  }

  @Test
  void isNotLegalEntityWhenActingAsPerson() {
    var person = sampleAuthenticatedPersonAndMember().build();

    assertThat(person.isLegalEntity()).isFalse();
  }

  @Test
  void isNotLegalEntityWhenRoleIsNull() {
    var person = AuthenticatedPerson.builder().personalCode("38501010002").build();

    assertThat(person.isLegalEntity()).isFalse();
  }

  @Test
  void isAMinorActingAsSelfWhenAPersonUnder18ActsInTheirOwnRole() {
    var person =
        AuthenticatedPerson.builder()
            .personalCode(MINOR_PERSONAL_CODE)
            .role(new Role(PERSON, MINOR_PERSONAL_CODE, "Mari Maasikas"))
            .build();

    assertThat(person.isMinorActingAsSelf(LocalDate.parse("2026-05-22"))).isTrue();
  }

  @Test
  void isAMinorActingAsSelfWhenAPersonUnder18HasNoRole() {
    var person = AuthenticatedPerson.builder().personalCode(MINOR_PERSONAL_CODE).build();

    assertThat(person.isMinorActingAsSelf(LocalDate.parse("2026-05-22"))).isTrue();
  }

  @Test
  void isStillAMinorOnTheDayBeforeTheir18thBirthday() {
    var person = AuthenticatedPerson.builder().personalCode(MINOR_PERSONAL_CODE).build();

    assertThat(person.isMinorActingAsSelf(LocalDate.parse("2033-06-14"))).isTrue();
  }

  @Test
  void isNoLongerAMinorOnTheir18thBirthday() {
    var person = AuthenticatedPerson.builder().personalCode(MINOR_PERSONAL_CODE).build();

    assertThat(person.isMinorActingAsSelf(LocalDate.parse("2033-06-15"))).isFalse();
  }

  @Test
  void isNotAMinorActingAsSelfWhenAnAdultActsInTheirOwnRole() {
    var person =
        AuthenticatedPerson.builder()
            .personalCode(ADULT_PERSONAL_CODE)
            .role(new Role(PERSON, ADULT_PERSONAL_CODE, "Aadu Kadakas"))
            .build();

    assertThat(person.isMinorActingAsSelf(LocalDate.parse("2026-05-22"))).isFalse();
  }

  @Test
  void isNotAMinorActingAsSelfWhenAnAdultRepresentsAMinorChild() {
    var person =
        AuthenticatedPerson.builder()
            .personalCode(ADULT_PERSONAL_CODE)
            .role(new Role(PERSON, MINOR_PERSONAL_CODE, "Mari Maasikas"))
            .build();

    assertThat(person.isMinorActingAsSelf(LocalDate.parse("2026-05-22"))).isFalse();
  }
}
