package ee.tuleva.onboarding.admin;

import static java.time.ZoneOffset.UTC;
import static java.time.temporal.ChronoUnit.HOURS;
import static org.assertj.core.api.Assertions.assertThat;

import java.time.Clock;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.jdbc.test.autoconfigure.JdbcTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.annotation.Transactional;

@JdbcTest
@Import({JdbcOperatorStatementUses.class, JdbcOperatorStatementUsesIT.FixedClockConfig.class})
@Transactional
class JdbcOperatorStatementUsesIT {

  private static final Instant NOW = Instant.parse("2026-12-02T09:30:00Z");
  private static final String JTI = "0b7f0c7e-3d0f-4c55-9d43-6f4f8a1c2b10";

  @TestConfiguration
  static class FixedClockConfig {
    @Bean
    Clock clock() {
      return Clock.fixed(NOW, UTC);
    }
  }

  @Autowired private JdbcOperatorStatementUses uses;
  @Autowired private JdbcClient jdbcClient;

  @Test
  void aJtiIsAFirstUseOnlyOnce() {
    assertThat(uses.firstUse(JTI)).isTrue();
    assertThat(uses.firstUse(JTI)).isFalse();
  }

  @Test
  void anotherJtiIsItsOwnFirstUse() {
    uses.firstUse(JTI);

    assertThat(uses.firstUse("5d2c1a9e-8b7f-4e6d-a5c4-3b2a1f0e9d8c")).isTrue();
  }

  @Test
  void aFirstUseIsRecordedWithItsTime() {
    uses.firstUse(JTI);

    assertThat(spentStatements()).containsExactly(new SpentStatement(JTI, NOW));
  }

  @Test
  void spentStatementsOlderThanADayAreForgottenAndYoungerOnesKept() {
    spent("spent-25-hours-ago", NOW.minus(25, HOURS));
    spent("spent-23-hours-ago", NOW.minus(23, HOURS));

    uses.forgetSpentStatements();

    assertThat(spentStatements())
        .containsExactly(new SpentStatement("spent-23-hours-ago", NOW.minus(23, HOURS)));
  }

  private void spent(String jti, Instant spentAt) {
    jdbcClient
        .sql("INSERT INTO admin_spent_operator_statement (jti, spent_at) VALUES (:jti, :spentAt)")
        .param("jti", jti)
        .param("spentAt", spentAt.atOffset(UTC))
        .update();
  }

  private record SpentStatement(String jti, Instant spentAt) {}

  private List<SpentStatement> spentStatements() {
    return jdbcClient
        .sql("SELECT jti, spent_at FROM admin_spent_operator_statement")
        .query(
            (rs, rowNum) ->
                new SpentStatement(
                    rs.getString("jti"),
                    rs.getObject("spent_at", OffsetDateTime.class).toInstant()))
        .list();
  }
}
