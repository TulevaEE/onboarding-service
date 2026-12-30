package ee.tuleva.onboarding.withdrawals.takeover;

import static ee.tuleva.onboarding.withdrawals.takeover.CheckFailure.FAILED;
import static ee.tuleva.onboarding.withdrawals.takeover.CheckFailure.NOT_DETERMINABLE;
import static ee.tuleva.onboarding.withdrawals.takeover.CheckFailure.TIMED_OUT;
import static ee.tuleva.onboarding.withdrawals.takeover.PayoutCountryCheck.CountryMeasurement.ORIGIN_UNKNOWN;
import static ee.tuleva.onboarding.withdrawals.takeover.PayoutTakeoverVerdict.INCOMPLETE;
import static ee.tuleva.onboarding.withdrawals.takeover.PayoutTakeoverVerdict.WOULD_HOLD;
import static ee.tuleva.onboarding.withdrawals.takeover.PayoutTakeoverVerdict.WOULD_SEND;
import static ee.tuleva.onboarding.withdrawals.takeover.SignedPayoutBatchFixture.SIGNED_AT;
import static ee.tuleva.onboarding.withdrawals.takeover.SignedPayoutBatchFixture.SIGNED_FROM_ESTONIA;
import static ee.tuleva.onboarding.withdrawals.takeover.SignedPayoutBatchFixture.aSignedPayoutBatch;
import static ee.tuleva.onboarding.withdrawals.takeover.TakeoverSignal.CONTACT_CHANGED;
import static ee.tuleva.onboarding.withdrawals.takeover.TakeoverSignal.FOREIGN_COUNTRY;
import static ee.tuleva.onboarding.withdrawals.takeover.TakeoverSignal.LARGE_PAYOUT;
import static ee.tuleva.onboarding.withdrawals.takeover.TakeoverSignal.NEW_IBAN;
import static java.time.ZoneOffset.UTC;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.then;
import static org.mockito.Mockito.mock;

import ee.tuleva.onboarding.withdrawals.takeover.MandateBatchTakeoverCheck.MandateBatchTakeoverCheckBuilder;
import ee.tuleva.onboarding.withdrawals.takeover.PayoutContactChangeCheck.ContactChangeMeasurement;
import java.sql.SQLException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.springframework.dao.QueryTimeoutException;
import org.springframework.jdbc.UncategorizedSQLException;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionTimedOutException;

class PayoutTakeoverEvaluatorTest {

  private static final Instant EVALUATED_AT = SIGNED_AT.plusSeconds(1);
  private static final PayoutTakeoverProperties PROPERTIES =
      new PayoutTakeoverProperties(
          Duration.ofHours(36), Duration.ofDays(45), 60, 3, Duration.ofSeconds(5), 1, 10);

  private final SignedPayoutBatch batch = aSignedPayoutBatch().build();
  private final PlatformTransactionManager transactionManager =
      mock(PlatformTransactionManager.class);

  @Test
  void asManyFiredSignalsAsHoldAPayoutWouldHoldIt() {
    var evaluator =
        evaluator(
            Map.of(
                LARGE_PAYOUT, measuring(true),
                NEW_IBAN, measuring(true),
                CONTACT_CHANGED, measuring(true),
                FOREIGN_COUNTRY, measuring(false)));

    assertThat(evaluator.evaluate(batch).toRow())
        .usingRecursiveComparison()
        .isEqualTo(
            row(
                    Set.of(LARGE_PAYOUT, NEW_IBAN, CONTACT_CHANGED),
                    WOULD_HOLD,
                    Map.of(),
                    Map.of(
                        LARGE_PAYOUT, 0L, NEW_IBAN, 0L, CONTACT_CHANGED, 0L, FOREIGN_COUNTRY, 0L))
                .build());
  }

  @Test
  void oneFiredSignalWithEveryCheckAnsweredWouldSendThePayout() {
    var evaluator =
        evaluator(Map.of(LARGE_PAYOUT, measuring(false), FOREIGN_COUNTRY, measuring(true)));

    assertThat(evaluator.evaluate(batch).toRow())
        .usingRecursiveComparison()
        .isEqualTo(
            row(
                    Set.of(FOREIGN_COUNTRY),
                    WOULD_SEND,
                    Map.of(),
                    Map.of(LARGE_PAYOUT, 0L, FOREIGN_COUNTRY, 0L))
                .build());
  }

  @Test
  void aCheckThatFailsIsRecordedAsFailedAndLeavesTheVerdictIncomplete() {
    var evaluator =
        evaluator(
            Map.of(
                LARGE_PAYOUT,
                throwing(new IllegalStateException()),
                NEW_IBAN,
                measuring(true),
                CONTACT_CHANGED,
                measuring(true)));

    assertThat(evaluator.evaluate(batch).toRow())
        .usingRecursiveComparison()
        .isEqualTo(
            row(
                    Set.of(NEW_IBAN, CONTACT_CHANGED),
                    INCOMPLETE,
                    Map.of(LARGE_PAYOUT, FAILED),
                    Map.of(LARGE_PAYOUT, 0L, NEW_IBAN, 0L, CONTACT_CHANGED, 0L))
                .build());
  }

  @Test
  void aCheckWhoseQueryTimedOutIsRecordedAsTimedOut() {
    var evaluator =
        evaluator(
            Map.of(
                NEW_IBAN,
                throwing(new QueryTimeoutException("Query cancelled")),
                CONTACT_CHANGED,
                measuring(false)));

    assertThat(evaluator.evaluate(batch).failedChecks()).isEqualTo(Map.of(NEW_IBAN, TIMED_OUT));
  }

  @Test
  void aCheckThatRanOutOfItsTransactionTimeIsRecordedAsTimedOut() {
    var evaluator =
        evaluator(Map.of(NEW_IBAN, throwing(new TransactionTimedOutException("Deadline passed"))));

    assertThat(evaluator.evaluate(batch).failedChecks()).isEqualTo(Map.of(NEW_IBAN, TIMED_OUT));
  }

  @Test
  void aCheckWhoseStatementPostgresqlCancelledIsRecordedAsTimedOutHoweverSpringTranslatedIt() {
    var cancelled =
        new UncategorizedSQLException(
            "Payout takeover check",
            "SELECT 1",
            new SQLException("canceling statement due to user request", "57014"));
    var evaluator = evaluator(Map.of(NEW_IBAN, throwing(cancelled)));

    assertThat(evaluator.evaluate(batch).failedChecks()).isEqualTo(Map.of(NEW_IBAN, TIMED_OUT));
  }

  @Test
  void aCheckThatFailsWithAnotherSqlStateIsRecordedAsFailed() {
    var failed =
        new UncategorizedSQLException(
            "Payout takeover check", "SELECT 1", new SQLException("deadlock detected", "40P01"));
    var evaluator = evaluator(Map.of(NEW_IBAN, throwing(failed)));

    assertThat(evaluator.evaluate(batch).failedChecks()).isEqualTo(Map.of(NEW_IBAN, FAILED));
  }

  @Test
  void aCheckThatCannotDetermineItsSignalLeavesTheVerdictIncomplete() {
    var countryCheck = mock(PayoutSignalCheck.class);
    given(countryCheck.measure(batch)).willReturn(ORIGIN_UNKNOWN);

    assertThat(
            evaluator(
                    Map.of(
                        FOREIGN_COUNTRY,
                        countryCheck,
                        NEW_IBAN,
                        measuring(true),
                        LARGE_PAYOUT,
                        measuring(true)))
                .evaluate(batch)
                .toRow())
        .usingRecursiveComparison()
        .isEqualTo(
            row(
                    Set.of(NEW_IBAN, LARGE_PAYOUT),
                    INCOMPLETE,
                    Map.of(FOREIGN_COUNTRY, NOT_DETERMINABLE),
                    Map.of(FOREIGN_COUNTRY, 0L, NEW_IBAN, 0L, LARGE_PAYOUT, 0L))
                .build());
  }

  @Test
  void asManyFiredSignalsAsHoldAPayoutWouldHoldItEvenWhenAnotherCheckTimedOut() {
    var evaluator =
        evaluator(
            Map.of(
                LARGE_PAYOUT,
                measuring(true),
                NEW_IBAN,
                throwing(new QueryTimeoutException("Query cancelled")),
                CONTACT_CHANGED,
                measuring(true),
                FOREIGN_COUNTRY,
                measuring(true)));

    assertThat(evaluator.evaluate(batch).verdict()).isEqualTo(WOULD_HOLD);
  }

  @Test
  void eachCheckRecordsItsOwnMeasurementsInTheRow() {
    var latestChange = SIGNED_AT.minus(Duration.ofHours(5));
    var contactCheck = mock(PayoutSignalCheck.class);
    given(contactCheck.measure(batch)).willReturn(new ContactChangeMeasurement(latestChange, true));

    var row = evaluator(Map.of(CONTACT_CHANGED, contactCheck)).evaluate(batch).toRow();

    assertThat(row)
        .usingRecursiveComparison()
        .isEqualTo(
            row(Set.of(CONTACT_CHANGED), WOULD_SEND, Map.of(), Map.of(CONTACT_CHANGED, 0L))
                .latestContactChangeAt(latestChange)
                .build());
  }

  @Test
  void eachCheckRunsInAReadOnlyTransactionBoundByTheCheckTimeout() {
    evaluator(Map.of(NEW_IBAN, measuring(false))).evaluate(batch);

    then(transactionManager)
        .should()
        .getTransaction(
            argThat(definition -> definition.isReadOnly() && definition.getTimeout() == 5));
  }

  @Test
  void aCheckTakesAsLongAsTheClockSaysItRan() {
    var clock = mock(Clock.class);
    given(clock.instant())
        .willReturn(SIGNED_AT, SIGNED_AT.plusMillis(15), SIGNED_AT.plusMillis(20));

    var evaluation =
        new PayoutTakeoverEvaluator(
                Map.of(NEW_IBAN, measuring(false)), PROPERTIES, clock, transactionManager)
            .evaluate(batch);

    assertThat(evaluation.checkDurationsMs()).isEqualTo(Map.of(NEW_IBAN, 15L));
    assertThat(evaluation.evaluatedAt()).isEqualTo(SIGNED_AT.plusMillis(20));
  }

  private PayoutTakeoverEvaluator evaluator(Map<TakeoverSignal, PayoutSignalCheck> checks) {
    return new PayoutTakeoverEvaluator(
        checks, PROPERTIES, Clock.fixed(EVALUATED_AT, UTC), transactionManager);
  }

  private PayoutSignalCheck measuring(boolean fires) {
    var check = mock(PayoutSignalCheck.class);
    given(check.measure(batch)).willReturn(() -> fires);
    return check;
  }

  private PayoutSignalCheck throwing(RuntimeException exception) {
    var check = mock(PayoutSignalCheck.class);
    given(check.measure(batch)).willThrow(exception);
    return check;
  }

  private MandateBatchTakeoverCheckBuilder row(
      Set<TakeoverSignal> signals,
      PayoutTakeoverVerdict verdict,
      Map<TakeoverSignal, CheckFailure> failedChecks,
      Map<TakeoverSignal, Long> checkDurationsMs) {
    return MandateBatchTakeoverCheck.builder()
        .mandateBatchId(batch.mandateBatchId())
        .userId(batch.userId())
        .signedAt(SIGNED_AT)
        .evaluatedAt(EVALUATED_AT)
        .requestOrigin(SIGNED_FROM_ESTONIA)
        .locale(Locale.of("et"))
        .signals(signals)
        .verdict(verdict)
        .failedChecks(failedChecks)
        .checkDurationsMs(checkDurationsMs);
  }
}
