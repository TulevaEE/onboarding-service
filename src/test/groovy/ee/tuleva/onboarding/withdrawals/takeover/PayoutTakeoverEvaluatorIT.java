package ee.tuleva.onboarding.withdrawals.takeover;

import static ee.tuleva.onboarding.withdrawals.takeover.CheckFailure.TIMED_OUT;
import static ee.tuleva.onboarding.withdrawals.takeover.SignedPayoutBatchFixture.aSignedPayoutBatch;
import static ee.tuleva.onboarding.withdrawals.takeover.TakeoverSignal.CONTACT_CHANGED;
import static ee.tuleva.onboarding.withdrawals.takeover.TakeoverSignal.NEW_IBAN;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.transaction.annotation.Propagation.NOT_SUPPORTED;

import java.time.Clock;
import java.time.Duration;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;

@DataJpaTest
@Transactional(propagation = NOT_SUPPORTED)
class PayoutTakeoverEvaluatorIT {

  private static final String SLOW_QUERY =
      """
      WITH RECURSIVE numbers (n) AS (
        SELECT 1 UNION ALL SELECT n + 1 FROM numbers WHERE n < 1000000000
      )
      SELECT COUNT(*) FROM numbers
      """;

  @Autowired PlatformTransactionManager transactionManager;
  @Autowired JdbcClient jdbcClient;

  @Test
  void aCheckWhoseQueryOutlastsTheCheckTimeoutIsCutOffAndTheNextCheckStillRuns() {
    PayoutSignalCheck slowCheck =
        batch -> {
          jdbcClient.sql(SLOW_QUERY).query(Long.class).single();
          return () -> true;
        };
    PayoutSignalCheck quickCheck =
        batch -> {
          jdbcClient.sql("SELECT 1").query(Integer.class).single();
          return () -> true;
        };
    var evaluator =
        new PayoutTakeoverEvaluator(
            Map.of(NEW_IBAN, slowCheck, CONTACT_CHANGED, quickCheck),
            withCheckTimeout(Duration.ofSeconds(1)),
            Clock.systemUTC(),
            transactionManager);

    var evaluation = evaluator.evaluate(aSignedPayoutBatch().build());

    assertThat(evaluation.failedChecks()).isEqualTo(Map.of(NEW_IBAN, TIMED_OUT));
    assertThat(evaluation.signals()).containsExactly(CONTACT_CHANGED);
    assertThat(evaluation.checkDurationsMs().get(NEW_IBAN)).isBetween(900L, 5000L);
  }

  private static PayoutTakeoverProperties withCheckTimeout(Duration checkTimeout) {
    return new PayoutTakeoverProperties(
        Duration.ofHours(72), Duration.ofDays(30), 80, 2, checkTimeout, 1, 10);
  }
}
