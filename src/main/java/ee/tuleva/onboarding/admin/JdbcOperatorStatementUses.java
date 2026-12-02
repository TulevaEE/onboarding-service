package ee.tuleva.onboarding.admin;

import static java.time.ZoneOffset.UTC;

import java.time.Clock;
import java.time.Duration;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Slf4j
@Component
@RequiredArgsConstructor
class JdbcOperatorStatementUses {

  static final Duration SPENT_STATEMENT_RETENTION = Duration.ofDays(1);

  private final JdbcClient jdbcClient;
  private final Clock clock;

  boolean firstUse(String jti) {
    try {
      jdbcClient
          .sql("INSERT INTO admin_spent_operator_statement (jti, spent_at) VALUES (:jti, :spentAt)")
          .param("jti", jti)
          .param("spentAt", clock.instant().atOffset(UTC))
          .update();
      return true;
    } catch (DuplicateKeyException alreadySpent) {
      return false;
    }
  }

  @Scheduled(cron = "0 35 3 * * *", zone = "Europe/Tallinn")
  @SchedulerLock(
      name = "JdbcOperatorStatementUses_forgetSpentStatements",
      lockAtMostFor = "10m",
      lockAtLeastFor = "1m")
  void forgetSpentStatements() {
    int forgotten =
        jdbcClient
            .sql("DELETE FROM admin_spent_operator_statement WHERE spent_at < :retainedSince")
            .param("retainedSince", clock.instant().minus(SPENT_STATEMENT_RETENTION).atOffset(UTC))
            .update();
    log.info("Forgot spent operator statements: count={}", forgotten);
  }
}
