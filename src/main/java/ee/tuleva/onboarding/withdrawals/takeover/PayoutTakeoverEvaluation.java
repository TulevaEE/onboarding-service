package ee.tuleva.onboarding.withdrawals.takeover;

import ee.tuleva.onboarding.withdrawals.takeover.MandateBatchTakeoverCheck.MandateBatchTakeoverCheckBuilder;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;

record PayoutTakeoverEvaluation(
    SignedPayoutBatch batch,
    Instant evaluatedAt,
    Set<TakeoverSignal> signals,
    PayoutTakeoverVerdict verdict,
    Map<TakeoverSignal, CheckFailure> failedChecks,
    Map<TakeoverSignal, Long> checkDurationsMs,
    List<SignalMeasurement> measurements) {

  MandateBatchTakeoverCheck toRow() {
    MandateBatchTakeoverCheckBuilder row =
        MandateBatchTakeoverCheck.builder()
            .mandateBatchId(batch.mandateBatchId())
            .userId(batch.userId())
            .signedAt(batch.signedAt())
            .evaluatedAt(evaluatedAt)
            .requestOrigin(batch.signedFrom())
            .locale(batch.locale())
            .signals(signals)
            .verdict(verdict)
            .failedChecks(failedChecks)
            .checkDurationsMs(checkDurationsMs);
    measurements.forEach(measurement -> measurement.recordIn(row));
    return row.build();
  }
}
