package ee.tuleva.onboarding.kyc;

import static ee.tuleva.onboarding.auth.UserFixture.sampleUser;
import static java.time.ZoneOffset.UTC;
import static org.assertj.core.api.Assertions.assertThat;

import ee.tuleva.onboarding.kyc.survey.KycSurvey;
import ee.tuleva.onboarding.kyc.survey.KycSurveyRepository;
import ee.tuleva.onboarding.kyc.survey.KycSurveyResponse;
import ee.tuleva.onboarding.kyc.survey.KycSurveyResponseItem.Address;
import ee.tuleva.onboarding.kyc.survey.KycSurveyResponseItem.AddressDetails;
import ee.tuleva.onboarding.kyc.survey.KycSurveyResponseItem.AddressValue;
import ee.tuleva.onboarding.user.User;
import ee.tuleva.onboarding.user.UserRepository;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.boot.jpa.test.autoconfigure.TestEntityManager;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;

@DataJpaTest
@Import(ResidenceHistoryRepository.class)
class ResidenceHistoryRepositoryTest {

  private static final Instant A_YEAR_AGO = Instant.parse("2025-08-27T10:00:00Z");
  private static final Instant LAST_WEEK = Instant.parse("2026-08-20T10:00:00Z");
  private static final String PLANNED_CONTRIBUTION_NO_LONGER_OFFERED =
      """
      {"type":"PLANNED_CONTRIBUTION","value":{"type":"OPTION","value":"UP_TO_50"}}""";
  private static final String EMAIL =
      """
      {"type":"EMAIL","value":{"type":"TEXT","value":"person@example.com"}}""";
  private static final String ADDRESS_WITHOUT_A_COUNTRY =
      """
      {"type":"ADDRESS","value":{"type":"ADDRESS","value":{"street":"Street 1","city":"Tallinn",\
      "postalCode":"12345"}}}""";

  @Autowired private ResidenceHistoryRepository residenceHistoryRepository;
  @Autowired private KycSurveyRepository kycSurveyRepository;
  @Autowired private UserRepository userRepository;
  @Autowired private TestEntityManager entityManager;
  @Autowired private JdbcClient jdbcClient;

  @Test
  void findByUserId_declaresTheAddressCountryOfEachOwnSurveyWhenItWasSubmitted() {
    var user = savedUser("38812121215", "residence-own@example.com");
    stored(user, user, LAST_WEEK, surveyAnswering(address("FI")));
    stored(user, user, A_YEAR_AGO, surveyAnswering(address("EE")));

    assertThat(residenceHistoryRepository.findByUserId(user.getId()))
        .isEqualTo(
            new ResidenceHistory(
                List.of(
                    new ResidenceDeclaration(A_YEAR_AGO, "EE"),
                    new ResidenceDeclaration(LAST_WEEK, "FI"))));
  }

  @Test
  void findByUserId_readsTheAddressOfASurveyWhoseOtherAnswersTheFormNoLongerOffers() {
    var user = savedUser("38812121215", "residence-legacy@example.com");
    stored(
        user,
        user,
        A_YEAR_AGO,
        surveyAnswering(address("EE"), PLANNED_CONTRIBUTION_NO_LONGER_OFFERED));

    assertThat(residenceHistoryRepository.findByUserId(user.getId()))
        .isEqualTo(new ResidenceHistory(List.of(new ResidenceDeclaration(A_YEAR_AGO, "EE"))));
  }

  @Test
  void findByUserId_declaresNoCountryForASurveyWithoutAnAddressAnswer() {
    var user = savedUser("38812121215", "residence-no-address@example.com");
    stored(user, user, LAST_WEEK, surveyAnswering(EMAIL));

    assertThat(residenceHistoryRepository.findByUserId(user.getId()))
        .isEqualTo(new ResidenceHistory(List.of(new ResidenceDeclaration(LAST_WEEK, null))));
  }

  @Test
  void findByUserId_declaresNoCountryForAnAddressWithoutACountryCode() {
    var user = savedUser("38812121215", "residence-no-country@example.com");
    stored(user, user, LAST_WEEK, surveyAnswering(ADDRESS_WITHOUT_A_COUNTRY));

    assertThat(residenceHistoryRepository.findByUserId(user.getId()))
        .isEqualTo(new ResidenceHistory(List.of(new ResidenceDeclaration(LAST_WEEK, null))));
  }

  @Test
  void findByUserId_readsASurveySavedThroughTheEntity() {
    var user = savedUser("38812121215", "residence-entity@example.com");
    kycSurveyRepository.save(
        KycSurvey.builder()
            .userId(user.getId())
            .submittedByUserId(user.getId())
            .survey(
                new KycSurveyResponse(
                    List.of(
                        new Address(
                            new AddressValue(
                                "ADDRESS",
                                new AddressDetails("Street 1", "Helsinki", "00100", "FI"))))))
            .build());
    entityManager.flush();

    assertThat(residenceHistoryRepository.findByUserId(user.getId()).latestCountry())
        .contains("FI");
  }

  private User savedUser(String personalCode, String email) {
    return userRepository.save(
        sampleUser().id(null).member(null).personalCode(personalCode).email(email).build());
  }

  private void stored(User subject, User submitter, Instant createdTime, String survey) {
    jdbcClient
        .sql(
            """
            INSERT INTO kyc_survey (id, user_id, submitted_by_user_id, survey, created_time)
            VALUES (:id, :userId, :submittedByUserId, CAST(:survey AS jsonb), :createdTime)
            """)
        .param("id", UUID.randomUUID())
        .param("userId", subject.getId())
        .param("submittedByUserId", submitter.getId())
        .param("survey", survey)
        .param("createdTime", OffsetDateTime.ofInstant(createdTime, UTC))
        .update();
  }

  private static String surveyAnswering(String... answers) {
    return """
        {"answers":[%s],"purpose":"PERSONAL_ONBOARDING"}"""
        .formatted(String.join(",", answers));
  }

  private static String address(String countryCode) {
    return """
        {"type":"ADDRESS","value":{"type":"ADDRESS","value":{"street":"Street 1",\
        "city":"Tallinn","postalCode":"12345","countryCode":"%s"}}}"""
        .formatted(countryCode);
  }
}
