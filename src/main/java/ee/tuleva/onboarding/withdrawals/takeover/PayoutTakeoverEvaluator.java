package ee.tuleva.onboarding.withdrawals.takeover;

import static ee.tuleva.onboarding.withdrawals.takeover.CheckFailure.FAILED;
import static ee.tuleva.onboarding.withdrawals.takeover.CheckFailure.NOT_DETERMINABLE;
import static ee.tuleva.onboarding.withdrawals.takeover.CheckFailure.TIMED_OUT;
import static java.util.Objects.requireNonNull;
import static java.util.stream.Collectors.toCollection;
import static java.util.stream.Collectors.toMap;

import java.sql.SQLException;
import java.sql.SQLTimeoutException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.Nullable;
import org.springframework.dao.QueryTimeoutException;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionTimedOutException;
import org.springframework.transaction.support.TransactionTemplate;

@Slf4j
@Component
class PayoutTakeoverEvaluator {

  private static final String POSTGRESQL_QUERY_CANCELED = "57014";

  private final Map<TakeoverSignal, PayoutSignalCheck> checks;
  private final PayoutTakeoverProperties properties;
  private final Clock clock;
  private final TransactionTemplate checkTransaction;

  PayoutTakeoverEvaluator(
      final Map<TakeoverSignal, PayoutSignalCheck> checks,
      final PayoutTakeoverProperties properties,
      final Clock clock,
      final PlatformTransactionManager transactionManager) {
    this.checks = new EnumMap<>(checks);
    this.properties = properties;
    this.clock = clock;
    this.checkTransaction = new TransactionTemplate(transactionManager);
    checkTransaction.setReadOnly(true);
    checkTransaction.setTimeout(properties.checkTimeoutSeconds());
  }

  private record CheckRun(
      TakeoverSignal signal,
      boolean fired,
      @Nullable CheckFailure failure,
      List<SignalMeasurement> measurements,
      Duration took) {

    static CheckRun measured(TakeoverSignal signal, SignalMeasurement measurement, Duration took) {
      boolean answered = measurement.fires() || measurement.determinable();
      return new CheckRun(
          signal,
          measurement.fires(),
          answered ? null : NOT_DETERMINABLE,
          List.of(measurement),
          took);
    }

    static CheckRun unanswered(TakeoverSignal signal, CheckFailure failure, Duration took) {
      return new CheckRun(signal, false, failure, List.of(), took);
    }
  }

  PayoutTakeoverEvaluation evaluate(SignedPayoutBatch batch) {
    List<CheckRun> runs =
        checks.entrySet().stream()
            .map(check -> run(check.getKey(), check.getValue(), batch))
            .toList();
    Instant evaluatedAt = clock.instant();
    Set<TakeoverSignal> fired =
        runs.stream()
            .filter(CheckRun::fired)
            .map(CheckRun::signal)
            .collect(toCollection(() -> EnumSet.noneOf(TakeoverSignal.class)));
    Map<TakeoverSignal, CheckFailure> unanswered = new EnumMap<>(TakeoverSignal.class);
    for (CheckRun run : runs) {
      CheckFailure failure = run.failure();
      if (failure != null) {
        unanswered.put(run.signal(), failure);
      }
    }
    return new PayoutTakeoverEvaluation(
        batch,
        evaluatedAt,
        fired,
        PayoutTakeoverVerdict.of(fired, unanswered.keySet(), properties.signalsThatHold()),
        unanswered,
        runs.stream()
            .collect(
                toMap(
                    CheckRun::signal,
                    run -> run.took().toMillis(),
                    (first, second) -> second,
                    () -> new EnumMap<>(TakeoverSignal.class))),
        runs.stream().flatMap(run -> run.measurements().stream()).toList());
  }

  private CheckRun run(TakeoverSignal signal, PayoutSignalCheck check, SignedPayoutBatch batch) {
    Instant startedAt = clock.instant();
    try {
      SignalMeasurement measurement =
          requireNonNull(checkTransaction.execute(status -> check.measure(batch)));
      CheckRun run =
          CheckRun.measured(signal, measurement, Duration.between(startedAt, clock.instant()));
      if (run.failure() != null) {
        log.info(
            "Payout takeover check not determinable: mandateBatchId={}, check={}",
            batch.mandateBatchId(),
            signal);
      }
      return run;
    } catch (RuntimeException e) {
      Duration took = Duration.between(startedAt, clock.instant());
      if (isTimeout(e)) {
        log.warn(
            "Payout takeover check timed out: mandateBatchId={}, check={}, tookMs={}",
            batch.mandateBatchId(),
            signal,
            took.toMillis());
        return CheckRun.unanswered(signal, TIMED_OUT, took);
      }
      log.warn(
          "Payout takeover check failed: mandateBatchId={}, check={}",
          batch.mandateBatchId(),
          signal,
          e);
      return CheckRun.unanswered(signal, FAILED, took);
    }
  }

  private static boolean isTimeout(Throwable exception) {
    for (@Nullable Throwable cause = exception; cause != null; cause = cause.getCause()) {
      if (cause instanceof QueryTimeoutException
          || cause instanceof TransactionTimedOutException
          || cause instanceof SQLTimeoutException
          || (cause instanceof SQLException sqlException
              && POSTGRESQL_QUERY_CANCELED.equals(sqlException.getSQLState()))) {
        return true;
      }
    }
    return false;
  }
}
