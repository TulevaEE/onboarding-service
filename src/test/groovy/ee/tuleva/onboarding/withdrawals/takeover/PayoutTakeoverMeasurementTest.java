package ee.tuleva.onboarding.withdrawals.takeover;

import static ee.tuleva.onboarding.auth.UserFixture.sampleUser;
import static ee.tuleva.onboarding.mandate.MandateFixture.aFundPensionOpeningMandateDetails;
import static ee.tuleva.onboarding.mandate.MandateFixture.aPartialWithdrawalMandateDetails;
import static ee.tuleva.onboarding.mandate.MandateFixture.sampleFundPensionOpeningMandate;
import static ee.tuleva.onboarding.mandate.MandateFixture.sampleMandateWithPaymentRate;
import static ee.tuleva.onboarding.mandate.MandateFixture.samplePartialWithdrawalMandate;
import static ee.tuleva.onboarding.mandate.MandateFixture.sampleSelectionMandate;
import static ee.tuleva.onboarding.mandate.batch.MandateBatchFixture.aSavedMandateBatch;
import static ee.tuleva.onboarding.withdrawals.takeover.PayoutTakeoverVerdict.WOULD_SEND;
import static ee.tuleva.onboarding.withdrawals.takeover.SignedPayoutBatchFixture.SIGNED_AT;
import static ee.tuleva.onboarding.withdrawals.takeover.SignedPayoutBatchFixture.SIGNED_FROM_ESTONIA;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.assertArg;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.then;
import static org.mockito.Mockito.after;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.timeout;

import ee.tuleva.onboarding.mandate.Mandate;
import ee.tuleva.onboarding.mandate.event.MandateBatchSignatureStored;
import ee.tuleva.onboarding.user.User;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

class PayoutTakeoverMeasurementTest {

  private static final long WAIT_MS = 5000;

  private final PayoutTakeoverEvaluator evaluator = mock(PayoutTakeoverEvaluator.class);
  private final MandateBatchTakeoverCheckRepository repository =
      mock(MandateBatchTakeoverCheckRepository.class);
  private final PayoutTakeoverExecutor executor =
      new PayoutTakeoverExecutor(PayoutTakeoverExecutor.bounded(1, 1));
  private final PayoutTakeoverMeasurement measurement =
      new PayoutTakeoverMeasurement(evaluator, repository, executor);

  private final User user = sampleUser().build();
  private final CountDownLatch evaluationsReleased = new CountDownLatch(1);

  @AfterEach
  void stopTheExecutor() {
    evaluationsReleased.countDown();
    executor.stop();
  }

  @Test
  void aSignedPayoutBatchIsEvaluatedOffTheSigningThreadAndItsVerdictRecorded() {
    var fundPension = sampleFundPensionOpeningMandate();
    fundPension.setId(124L);
    var signed =
        signed(
            List.of(samplePartialWithdrawalMandate(), fundPension, sampleMandateWithPaymentRate()));
    var batch =
        new SignedPayoutBatch(
            1L,
            user.getIdOrThrow(),
            user.getPersonalCode(),
            SIGNED_AT,
            SIGNED_FROM_ESTONIA,
            Locale.ENGLISH,
            Map.of(123L, aPartialWithdrawalMandateDetails),
            Map.of(
                123L,
                aPartialWithdrawalMandateDetails.getBankAccountDetails().accountIban(),
                124L,
                aFundPensionOpeningMandateDetails.getBankAccountDetails().accountIban()));
    var evaluation = evaluationOf(batch);
    var evaluatedOn = new AtomicReference<Thread>();
    given(evaluator.evaluate(batch))
        .willAnswer(
            invocation -> {
              evaluatedOn.set(Thread.currentThread());
              return evaluation;
            });

    measurement.measure(signed);

    then(repository)
        .should(timeout(WAIT_MS))
        .save(
            assertArg(
                row -> assertThat(row).usingRecursiveComparison().isEqualTo(evaluation.toRow())));
    assertThat(evaluatedOn.get()).isNotSameAs(Thread.currentThread());
    assertThat(evaluatedOn.get().getName()).startsWith("payout-takeover-");
  }

  @Test
  void aSignedBatchWithoutAPayoutIsNotEvaluated() {
    measurement.measure(signed(List.of(sampleSelectionMandate(), sampleMandateWithPaymentRate())));

    then(evaluator).should(after(200).never()).evaluate(any());
    then(repository).shouldHaveNoInteractions();
  }

  @Test
  void aMeasurementTheExecutorHasNoRoomForFailsNeitherTheSigningNorItsApplications() {
    var signed = signed(List.of(samplePartialWithdrawalMandate()));
    var batch = SignedPayoutBatch.of(signed).orElseThrow();
    given(evaluator.evaluate(batch))
        .willAnswer(
            invocation -> {
              evaluationsReleased.await();
              return evaluationOf(batch);
            });
    measurement.measure(signed);
    then(evaluator).should(timeout(WAIT_MS)).evaluate(batch);
    measurement.measure(signed);

    assertThatCode(() -> measurement.measure(signed)).doesNotThrowAnyException();

    evaluationsReleased.countDown();
    then(repository).should(timeout(WAIT_MS).times(2)).save(any());
    then(evaluator).should(after(200).times(2)).evaluate(batch);
  }

  @Test
  void aBatchThatCannotBeReadFailsNeitherTheSigningNorItsApplications() {
    var withoutId = samplePartialWithdrawalMandate();
    withoutId.setId(null);

    assertThatCode(() -> measurement.measure(signed(List.of(withoutId))))
        .doesNotThrowAnyException();
    then(evaluator).shouldHaveNoInteractions();
  }

  @Test
  void aFailedMeasurementIsNotRecordedAndTheNextOneStillIs() {
    var failing = signed(List.of(samplePartialWithdrawalMandate()));
    var fundPension = sampleFundPensionOpeningMandate();
    fundPension.setId(124L);
    var next = signed(List.of(fundPension));
    var nextBatch = SignedPayoutBatch.of(next).orElseThrow();
    given(evaluator.evaluate(SignedPayoutBatch.of(failing).orElseThrow()))
        .willThrow(new IllegalStateException());
    given(evaluator.evaluate(nextBatch)).willReturn(evaluationOf(nextBatch));

    measurement.measure(failing);
    measurement.measure(next);

    then(repository).should(timeout(WAIT_MS)).save(any());
    then(repository).should(after(200).times(1)).save(any());
  }

  private static PayoutTakeoverEvaluation evaluationOf(SignedPayoutBatch batch) {
    return new PayoutTakeoverEvaluation(
        batch, SIGNED_AT, Set.of(), WOULD_SEND, Map.of(), Map.of(), List.of());
  }

  private MandateBatchSignatureStored signed(List<Mandate> mandates) {
    return new MandateBatchSignatureStored(
        user, aSavedMandateBatch(mandates), Locale.ENGLISH, SIGNED_AT, SIGNED_FROM_ESTONIA);
  }
}
