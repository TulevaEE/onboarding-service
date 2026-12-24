package ee.tuleva.onboarding.user.death;

import static java.util.stream.Collectors.toSet;

import java.time.LocalDate;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

@Repository
@RequiredArgsConstructor
class MemberDeathDateRepository {

  private final JdbcClient jdbcClient;

  Set<String> memberPersonalCodes() {
    return jdbcClient
        .sql("SELECT u.personal_code FROM member m JOIN users u ON u.id = m.user_id")
        .query(String.class)
        .list()
        .stream()
        .map(Objects::requireNonNull)
        .collect(toSet());
  }

  @Transactional
  void saveDatesOfDeath(Map<String, LocalDate> datesOfDeath) {
    datesOfDeath.forEach(this::saveDateOfDeath);
  }

  private void saveDateOfDeath(String personalCode, LocalDate dateOfDeath) {
    jdbcClient
        .sql(
            """
            UPDATE user_profile SET date_of_death = :dateOfDeath
            WHERE user_id IN (
              SELECT m.user_id FROM member m JOIN users u ON u.id = m.user_id
              WHERE u.personal_code = :personalCode)
            """)
        .param("dateOfDeath", dateOfDeath)
        .param("personalCode", personalCode)
        .update();
    jdbcClient
        .sql(
            """
            INSERT INTO user_profile (user_id, date_of_death)
            SELECT m.user_id, CAST(:dateOfDeath AS DATE)
            FROM member m JOIN users u ON u.id = m.user_id
            WHERE u.personal_code = :personalCode
              AND NOT EXISTS (SELECT 1 FROM user_profile p WHERE p.user_id = m.user_id)
            """)
        .param("dateOfDeath", dateOfDeath)
        .param("personalCode", personalCode)
        .update();
  }
}
