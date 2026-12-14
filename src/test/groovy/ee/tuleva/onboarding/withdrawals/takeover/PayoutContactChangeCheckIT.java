package ee.tuleva.onboarding.withdrawals.takeover;

import static ee.tuleva.onboarding.user.ContactChangeSource.SELF_SERVICE;
import static ee.tuleva.onboarding.user.ContactField.EMAIL;
import static ee.tuleva.onboarding.user.ContactField.PHONE;
import static ee.tuleva.onboarding.withdrawals.takeover.SignedPayoutBatchFixture.SIGNED_AT;
import static ee.tuleva.onboarding.withdrawals.takeover.SignedPayoutBatchFixture.aSignedPayoutBatch;
import static java.time.temporal.ChronoUnit.HOURS;
import static org.assertj.core.api.Assertions.assertThat;

import ee.tuleva.onboarding.user.ContactChange;
import ee.tuleva.onboarding.user.ContactField;
import ee.tuleva.onboarding.user.ReplacedContacts;
import ee.tuleva.onboarding.user.User;
import ee.tuleva.onboarding.user.contact.ContactChangeRepository;
import ee.tuleva.onboarding.withdrawals.takeover.PayoutContactChangeCheck.ContactChangeMeasurement;
import java.time.Instant;
import java.util.List;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.boot.jpa.test.autoconfigure.TestEntityManager;
import org.springframework.context.annotation.Import;

@DataJpaTest
@Import({
  PayoutContactChangeCheck.class,
  ReplacedContacts.class,
  ContactChangeRepository.class,
  PayoutTakeoverConfiguration.class
})
class PayoutContactChangeCheckIT {

  @Autowired PayoutContactChangeCheck check;
  @Autowired ContactChangeRepository contactChangeRepository;
  @Autowired TestEntityManager entityManager;

  @Test
  void anEmailReplacedSeventyOneHoursBeforeSigningIsAContactChange() {
    var signer = persistedUser("38812121215");
    recordChange(
        signer, EMAIL, "old@change.example.com", "new@change.example.com", hoursBefore(71));

    assertThat(check.measure(signedBy(signer)))
        .isEqualTo(new ContactChangeMeasurement(hoursBefore(71), true));
  }

  @Test
  void aPhoneNumberReplacedExactlySeventyTwoHoursBeforeSigningIsStillAContactChange() {
    var signer = persistedUser("38812121215");
    recordChange(signer, PHONE, "+37255555555", "+37251111111", hoursBefore(72));

    assertThat(check.measure(signedBy(signer)))
        .isEqualTo(new ContactChangeMeasurement(hoursBefore(72), true));
  }

  @Test
  void aContactReplacedSeventyThreeHoursBeforeSigningIsRecordedButIsNoContactChange() {
    var signer = persistedUser("38812121215");
    recordChange(signer, PHONE, "+37255555555", "+37251111111", hoursBefore(73));

    assertThat(check.measure(signedBy(signer)))
        .isEqualTo(new ContactChangeMeasurement(hoursBefore(73), false));
  }

  @Test
  void aContactReplacedAfterSigningIsNotAContactChangeBeforeIt() {
    var signer = persistedUser("38812121215");
    recordChange(
        signer,
        EMAIL,
        "old@change.example.com",
        "new@change.example.com",
        SIGNED_AT.plus(1, HOURS));

    assertThat(check.measure(signedBy(signer)))
        .isEqualTo(new ContactChangeMeasurement(null, false));
  }

  @Test
  void anEmailWhoseLetterCaseAloneChangedIsNotAContactChange() {
    var signer = persistedUser("38812121215");
    recordChange(
        signer, EMAIL, "same@change.example.com", "Same@Change.Example.com", hoursBefore(1));

    assertThat(check.measure(signedBy(signer)))
        .isEqualTo(new ContactChangeMeasurement(null, false));
  }

  @Test
  void aFirstEverPhoneNumberIsNotAContactChange() {
    var signer = persistedUser("38812121215");
    recordChange(signer, PHONE, null, "+37251111111", hoursBefore(1));

    assertThat(check.measure(signedBy(signer)))
        .isEqualTo(new ContactChangeMeasurement(null, false));
  }

  @Test
  void anotherPersonsReplacedContactIsNotTheSignersContactChange() {
    var signer = persistedUser("38812121215");
    var other = persistedUser("38501010002");
    recordChange(other, PHONE, "+37255555555", "+37251111111", hoursBefore(1));

    assertThat(check.measure(signedBy(signer)))
        .isEqualTo(new ContactChangeMeasurement(null, false));
  }

  @Test
  void theLatestReplacementBeforeSigningIsRecorded() {
    var row = MandateBatchTakeoverCheck.builder();

    new ContactChangeMeasurement(hoursBefore(5), true).recordIn(row);

    assertThat(row.build())
        .usingRecursiveComparison()
        .isEqualTo(
            MandateBatchTakeoverCheck.builder().latestContactChangeAt(hoursBefore(5)).build());
  }

  private static Instant hoursBefore(int hours) {
    return SIGNED_AT.minus(hours, HOURS);
  }

  private static SignedPayoutBatch signedBy(User signer) {
    return aSignedPayoutBatch()
        .userId(signer.getIdOrThrow())
        .personalCode(signer.getPersonalCode())
        .build();
  }

  private User persistedUser(String personalCode) {
    return entityManager.persistAndFlush(
        User.builder().firstName("Test").lastName("Person").personalCode(personalCode).build());
  }

  private void recordChange(
      User user,
      ContactField field,
      @Nullable String oldValue,
      @Nullable String newValue,
      Instant changedAt) {
    contactChangeRepository.saveAll(
        user.getIdOrThrow(),
        SELF_SERVICE,
        List.of(new ContactChange(field, oldValue, newValue, changedAt)));
  }
}
