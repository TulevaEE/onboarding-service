package ee.tuleva.onboarding.withdrawals.takeover;

import ee.tuleva.onboarding.mandate.event.MandateBatchSignatureStored;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

@Slf4j
@Component
@RequiredArgsConstructor
class PayoutTakeoverMeasurement {

  private final PayoutTakeoverEvaluator evaluator;
  private final MandateBatchTakeoverCheckRepository repository;
  private final PayoutTakeoverExecutor executor;

  @EventListener
  public void measure(MandateBatchSignatureStored signed) {
    try {
      SignedPayoutBatch.of(signed).ifPresent(batch -> executor.execute(() -> record(batch)));
    } catch (RuntimeException e) {
      log.error(
          "Payout takeover measurement not started: mandateBatchId={}, userId={}",
          signed.mandateBatchId(),
          signed.user().getId(),
          e);
    }
  }

  private void record(SignedPayoutBatch batch) {
    try {
      PayoutTakeoverEvaluation evaluation = evaluator.evaluate(batch);
      repository.save(evaluation.toRow());
      log.info(
          "Payout takeover verdict: mandateBatchId={}, userId={}, verdict={}, signals={},"
              + " failedChecks={}",
          batch.mandateBatchId(),
          batch.userId(),
          evaluation.verdict(),
          evaluation.signals(),
          evaluation.failedChecks());
    } catch (RuntimeException e) {
      log.error(
          "Payout takeover measurement failed: mandateBatchId={}, userId={}",
          batch.mandateBatchId(),
          batch.userId(),
          e);
    }
  }
}
