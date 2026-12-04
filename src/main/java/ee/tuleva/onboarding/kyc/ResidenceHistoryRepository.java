package ee.tuleva.onboarding.kyc;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.OffsetDateTime;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

@Repository
@RequiredArgsConstructor
public class ResidenceHistoryRepository {

  private static final String ADDRESS_ANSWER = "ADDRESS";

  private static final String SURVEYS_ABOUT_THE_USER =
      """
      SELECT created_time, CAST(survey AS VARCHAR) AS survey
      FROM kyc_survey
      WHERE user_id = :userId
      ORDER BY created_time, id
      """;

  private final JdbcClient jdbcClient;

  public ResidenceHistory findByUserId(Long userId) {
    return new ResidenceHistory(
        jdbcClient
            .sql(SURVEYS_ABOUT_THE_USER)
            .param("userId", userId)
            .query(ResidenceHistoryRepository::declarationIn)
            .list());
  }

  private static ResidenceDeclaration declarationIn(ResultSet row, int rowNum) throws SQLException {
    return new ResidenceDeclaration(
        row.getObject("created_time", OffsetDateTime.class).toInstant(),
        addressCountryIn(row.getString("survey")));
  }

  private static @Nullable String addressCountryIn(String surveyJson) {
    return unwrapped(JsonMapper.shared().readTree(surveyJson))
        .path("answers")
        .valueStream()
        .filter(answer -> ADDRESS_ANSWER.equals(answer.path("type").asString(null)))
        .findFirst()
        .map(answer -> answer.path("value").path("value").path("countryCode").asString(null))
        .orElse(null);
  }

  private static JsonNode unwrapped(JsonNode survey) {
    return survey.isString() ? JsonMapper.shared().readTree(survey.stringValue()) : survey;
  }
}
