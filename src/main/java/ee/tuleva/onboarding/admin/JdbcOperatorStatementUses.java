package ee.tuleva.onboarding.admin;

import static java.time.ZoneOffset.UTC;

import java.time.Clock;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
class JdbcOperatorStatementUses {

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
}
