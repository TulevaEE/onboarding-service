package ee.tuleva.onboarding.withdrawals.takeover;

import static ee.tuleva.onboarding.mandate.batch.MandateBatchStatus.SIGNED;
import static ee.tuleva.onboarding.withdrawals.takeover.CheckFailure.TIMED_OUT;
import static ee.tuleva.onboarding.withdrawals.takeover.PayoutTakeoverVerdict.WOULD_HOLD;
import static ee.tuleva.onboarding.withdrawals.takeover.PayoutTakeoverVerdict.WOULD_SEND;
import static ee.tuleva.onboarding.withdrawals.takeover.SignedPayoutBatchFixture.SIGNED_AT;
import static ee.tuleva.onboarding.withdrawals.takeover.SignedPayoutBatchFixture.SIGNED_FROM_ESTONIA;
import static ee.tuleva.onboarding.withdrawals.takeover.TakeoverSignal.CONTACT_CHANGED;
import static ee.tuleva.onboarding.withdrawals.takeover.TakeoverSignal.FOREIGN_COUNTRY;
import static ee.tuleva.onboarding.withdrawals.takeover.TakeoverSignal.LARGE_PAYOUT;
import static ee.tuleva.onboarding.withdrawals.takeover.TakeoverSignal.NEW_IBAN;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.InstanceOfAssertFactories.MAP;

import ee.tuleva.onboarding.auth.ClientOrigin;
import ee.tuleva.onboarding.mandate.batch.MandateBatch;
import ee.tuleva.onboarding.user.User;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.boot.jpa.test.autoconfigure.TestEntityManager;
import org.springframework.dao.DataIntegrityViolationException;

@DataJpaTest
class MandateBatchTakeoverCheckRepositoryIT {

  @Autowired MandateBatchTakeoverCheckRepository repository;
  @Autowired TestEntityManager entityManager;

  @Test
  void aVerdictReadsBackAsRecorded() {
    var user = persistedUser();
    var batch = persistedSignedBatch();
    var check =
        MandateBatchTakeoverCheck.builder()
            .mandateBatchId(batch.getId())
            .userId(user.getId())
            .signedAt(SIGNED_AT)
            .evaluatedAt(SIGNED_AT.plusMillis(1500))
            .requestOrigin(new ClientOrigin("192.0.2.20", null, null))
            .locale(Locale.of("et"))
            .signals(Set.of(LARGE_PAYOUT, NEW_IBAN, CONTACT_CHANGED))
            .verdict(WOULD_HOLD)
            .maxWithdrawalPercentage(90)
            .payoutIbanSightings(
                Map.of(
                    11L,
                    new PayoutIbanSighting(
                        SIGNED_AT.minus(Duration.ofDays(2)), SIGNED_AT.minus(Duration.ofDays(400))),
                    12L,
                    new PayoutIbanSighting(null, SIGNED_AT.minus(Duration.ofDays(400)))))
            .latestContactChangeAt(SIGNED_AT.minus(Duration.ofDays(90)))
            .failedChecks(Map.of(FOREIGN_COUNTRY, TIMED_OUT))
            .checkDurationsMs(
                Map.of(
                    LARGE_PAYOUT,
                    120L,
                    NEW_IBAN,
                    40L,
                    CONTACT_CHANGED,
                    7L,
                    FOREIGN_COUNTRY,
                    10000L))
            .build();

    var saved = repository.save(check);
    entityManager.flush();
    entityManager.clear();

    assertThat(repository.findById(entityManager.getId(saved, Long.class)))
        .get()
        .usingRecursiveComparison()
        .isEqualTo(saved);
  }

  @Test
  void aVerdictWithNothingMeasuredAndNoSigningOriginReadsBackAsRecorded() {
    var user = persistedUser();
    var batch = persistedSignedBatch();
    var check =
        MandateBatchTakeoverCheck.builder()
            .mandateBatchId(batch.getId())
            .userId(user.getId())
            .signedAt(SIGNED_AT)
            .evaluatedAt(SIGNED_AT)
            .locale(Locale.ENGLISH)
            .signals(Set.of())
            .verdict(WOULD_SEND)
            .failedChecks(Map.of())
            .checkDurationsMs(Map.of())
            .build();

    var saved = repository.save(check);
    entityManager.flush();
    entityManager.clear();

    assertThat(repository.findById(entityManager.getId(saved, Long.class)))
        .get()
        .usingRecursiveComparison()
        .isEqualTo(saved);
  }

  @Test
  void aSightingReadsBackToTheMicrosecond() {
    var user = persistedUser();
    var batch = persistedSignedBatch();
    var lastMicrosecondOfADay = Instant.parse("2026-11-19T21:59:59.999999Z");
    var sightings =
        Map.of(11L, new PayoutIbanSighting(lastMicrosecondOfADay, lastMicrosecondOfADay));
    var check =
        MandateBatchTakeoverCheck.builder()
            .mandateBatchId(batch.getId())
            .userId(user.getId())
            .signedAt(SIGNED_AT)
            .evaluatedAt(SIGNED_AT)
            .locale(Locale.ENGLISH)
            .signals(Set.of())
            .verdict(WOULD_SEND)
            .payoutIbanSightings(sightings)
            .failedChecks(Map.of())
            .checkDurationsMs(Map.of())
            .build();

    var saved = repository.save(check);
    entityManager.flush();
    entityManager.clear();

    assertThat(repository.findById(entityManager.getId(saved, Long.class)))
        .get()
        .extracting("payoutIbanSightings", MAP)
        .isEqualTo(sightings);
  }

  @Test
  void aBatchHasOneVerdictAtMost() {
    var user = persistedUser();
    var batch = persistedSignedBatch();
    repository.save(verdictFor(batch, user));
    entityManager.flush();

    assertThatThrownBy(() -> repository.save(verdictFor(batch, user)))
        .isInstanceOf(DataIntegrityViolationException.class);
  }

  private static MandateBatchTakeoverCheck verdictFor(MandateBatch batch, User user) {
    return MandateBatchTakeoverCheck.builder()
        .mandateBatchId(batch.getId())
        .userId(user.getId())
        .signedAt(SIGNED_AT)
        .evaluatedAt(SIGNED_AT)
        .requestOrigin(SIGNED_FROM_ESTONIA)
        .locale(Locale.ENGLISH)
        .signals(Set.of())
        .verdict(WOULD_SEND)
        .failedChecks(Map.of())
        .checkDurationsMs(Map.of())
        .build();
  }

  private User persistedUser() {
    return entityManager.persistAndFlush(
        User.builder().firstName("Test").lastName("Person").personalCode("38812121215").build());
  }

  private MandateBatch persistedSignedBatch() {
    return entityManager.persistAndFlush(
        MandateBatch.builder().status(SIGNED).mandates(new ArrayList<>()).build());
  }
}
