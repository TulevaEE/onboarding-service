package ee.tuleva.onboarding.savings.fund;

import static ee.tuleva.onboarding.party.PartyId.Type.PERSON;
import static ee.tuleva.onboarding.savings.SavingFundPayment.Status.CREATED;
import static ee.tuleva.onboarding.savings.SavingFundPayment.Status.ISSUED;
import static ee.tuleva.onboarding.savings.SavingFundPayment.Status.PROCESSED;
import static ee.tuleva.onboarding.savings.SavingFundPayment.Status.RECEIVED;
import static ee.tuleva.onboarding.savings.SavingFundPayment.Status.RESERVED;
import static ee.tuleva.onboarding.savings.SavingFundPayment.Status.TO_BE_RETURNED;
import static ee.tuleva.onboarding.savings.SavingFundPayment.Status.VERIFIED;
import static java.time.temporal.ChronoUnit.SECONDS;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.within;
import static org.junit.jupiter.params.provider.EnumSource.Mode.EXCLUDE;

import ee.tuleva.onboarding.party.PartyId;
import ee.tuleva.onboarding.savings.SavingFundPayment;
import ee.tuleva.onboarding.savings.SavingFundPayment.Status;
import ee.tuleva.onboarding.time.ClockConfig;
import ee.tuleva.onboarding.user.User;
import ee.tuleva.onboarding.user.UserRepository;
import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;

@DataJpaTest
@Import({SavingFundPaymentRepository.class, ClockConfig.class})
class SavingFundPaymentRepositoryTest {

  private static final String CALLBACK_DESCRIPTION = "38888888888, 1791803138";
  private static final PartyId CALLBACK_RECIPIENT = new PartyId(PERSON, "38888888888");

  @Autowired SavingFundPaymentRepository repository;
  @Autowired NamedParameterJdbcTemplate jdbcTemplate;
  @Autowired UserRepository userRepository;

  @Test
  void savePaymentData() {
    var payment = createPayment().build();

    var id = repository.savePaymentData(payment);

    var payments = repository.findPaymentsWithStatus(CREATED);
    assertThat(payments).hasSize(1);

    var savedPayment = payments.getFirst();
    assertThat(savedPayment)
        .usingRecursiveComparison()
        .ignoringFields("id", "createdAt", "statusChangedAt")
        .isEqualTo(payment);
    assertThat(savedPayment.getId()).isEqualTo(id);
    assertThat(savedPayment.getCreatedAt()).isCloseTo(Instant.now(), within(10, SECONDS));
    assertThat(savedPayment.getStatusChangedAt()).isEqualTo(savedPayment.getCreatedAt());
  }

  @Test
  void savePaymentDataOnce_savesTheCallbackPaymentWithItsPartyAsCreated() {
    var payment = callbackPayment();

    var saved = repository.savePaymentDataOnce(UUID.randomUUID(), payment, CALLBACK_RECIPIENT);

    assertThat(saved).isTrue();
    assertThat(repository.findRecentPayments(CALLBACK_DESCRIPTION))
        .usingRecursiveFieldByFieldElementComparatorIgnoringFields(
            "id", "createdAt", "statusChangedAt")
        .containsExactly(payment.toBuilder().partyId(CALLBACK_RECIPIENT).status(CREATED).build());
  }

  @Test
  void savePaymentDataOnce_aSecondCallbackForTheSamePaymentLinkSavesNothing() {
    var paymentLink = UUID.randomUUID();
    var firstCallback =
        repository.savePaymentDataOnce(paymentLink, callbackPayment(), CALLBACK_RECIPIENT);

    var secondCallback =
        repository.savePaymentDataOnce(paymentLink, callbackPayment(), CALLBACK_RECIPIENT);

    assertThat(List.of(firstCallback, secondCallback)).containsExactly(true, false);
    assertThat(repository.findRecentPayments(CALLBACK_DESCRIPTION)).hasSize(1);
  }

  @Test
  void savePaymentDataOnce_onlyThePaymentLinkConflictsSoTwoLinksWithOneDescriptionAreBothSaved() {
    var firstLink =
        repository.savePaymentDataOnce(UUID.randomUUID(), callbackPayment(), CALLBACK_RECIPIENT);

    var secondLink =
        repository.savePaymentDataOnce(UUID.randomUUID(), callbackPayment(), CALLBACK_RECIPIENT);

    assertThat(List.of(firstLink, secondLink)).containsExactly(true, true);
    assertThat(repository.findRecentPayments(CALLBACK_DESCRIPTION)).hasSize(2);
  }

  @Test
  void updatePaymentData() {
    var originalPayment =
        SavingFundPayment.builder()
            .remitterName("John")
            .remitterIban("IBAN-1")
            .beneficiaryName("Jane")
            .beneficiaryIban("IBAN-2")
            .amount(new BigDecimal("100.70"))
            .description("my money")
            .build();
    var id = repository.savePaymentData(originalPayment);

    var payments1 = repository.findPaymentsWithStatus(CREATED);

    var updatedPayment = createPayment().build();
    repository.updatePaymentData(id, updatedPayment);

    var payments2 = repository.findPaymentsWithStatus(CREATED);
    assertThat(payments2).hasSize(1);

    var savedPayment = payments2.getFirst();
    assertThat(savedPayment)
        .usingRecursiveComparison()
        .ignoringFields("id", "createdAt", "statusChangedAt")
        .isEqualTo(updatedPayment);
    assertThat(savedPayment.getId()).isEqualTo(id);
    assertThat(savedPayment.getCreatedAt()).isCloseTo(Instant.now(), within(10, SECONDS));
    assertThat(savedPayment.getCreatedAt()).isEqualTo(payments1.getFirst().getCreatedAt());
  }

  @Test
  void changeStatus() {
    var id1 = repository.savePaymentData(createPayment().externalId("11").build());
    var id2 = repository.savePaymentData(createPayment().externalId("22").build());

    assertThat(repository.findPaymentsWithStatus(CREATED)).hasSize(2);
    assertThat(repository.findPaymentsWithStatus(RECEIVED)).hasSize(0);
    assertThat(repository.findPaymentsWithStatus(RESERVED)).hasSize(0);

    repository.changeStatus(id1, RECEIVED);

    assertThat(repository.findPaymentsWithStatus(CREATED)).hasSize(1);
    assertThat(repository.findPaymentsWithStatus(RECEIVED)).hasSize(1);
    assertThat(repository.findPaymentsWithStatus(VERIFIED)).hasSize(0);

    repository.changeStatus(id1, VERIFIED);
    repository.changeStatus(id2, RECEIVED);

    assertThat(repository.findPaymentsWithStatus(CREATED)).hasSize(0);
    assertThat(repository.findPaymentsWithStatus(RECEIVED)).hasSize(1);
    assertThat(repository.findPaymentsWithStatus(VERIFIED)).hasSize(1);
  }

  @ParameterizedTest
  @CsvSource({
    "CREATED, RECEIVED|PROCESSED|TO_BE_RETURNED",
    "RECEIVED, VERIFIED|FROZEN|TO_BE_RETURNED",
    "VERIFIED, RESERVED|TO_BE_RETURNED",
    "RESERVED, ISSUED",
    "ISSUED, PROCESSED",
    "PROCESSED, -",
    "FROZEN, -",
    "TO_BE_RETURNED, RETURNED|FROZEN",
    "RETURNED, -",
  })
  void permittedStatusChanges(Status initialStatus, String permittedNextStatusesString) {
    var id = repository.savePaymentData(createPayment().build());
    var permittedNextStatuses =
        permittedNextStatusesString.equals("-")
            ? List.of()
            : Arrays.stream(permittedNextStatusesString.split("\\|")).map(Status::valueOf).toList();
    for (Status status : Status.values()) {
      updatePaymentStatus(id, initialStatus);
      if (permittedNextStatuses.contains(status))
        assertThatCode(() -> repository.changeStatus(id, status))
            .withFailMessage(initialStatus + " -> " + status + " should be allowed")
            .doesNotThrowAnyException();
      else
        assertThatThrownBy(
                () -> repository.changeStatus(id, status),
                initialStatus + " -> " + status + " should not be allowed")
            .isInstanceOf(RuntimeException.class);
    }
  }

  @Test
  void statusChangedAt() {
    var id = repository.savePaymentData(createPayment().build());
    jdbcTemplate.update(
        "update saving_fund_payment set status_changed_at='2020-01-01'::date", Map.of());

    repository.changeStatus(id, RECEIVED);

    var payments = repository.findPaymentsWithStatus(RECEIVED);

    assertThat(payments.getFirst().getStatusChangedAt())
        .isCloseTo(Instant.now(), within(10, SECONDS));
  }

  @Test
  void findStuckPayments_includesCancelledPaymentsStillWaitingForTheirReturn() {
    var stuck = repository.savePaymentData(createPayment().externalId("1").build());
    var fresh = repository.savePaymentData(createPayment().externalId("2").build());
    jdbcTemplate.update(
        "update saving_fund_payment set status_changed_at='2020-01-01'::date where id=:id",
        Map.of("id", stuck));
    repository.cancel(stuck, "Kasutaja soovil");
    updatePaymentStatus(stuck, TO_BE_RETURNED);
    updatePaymentStatus(fresh, TO_BE_RETURNED);

    var payments =
        repository.findStuckPayments(Instant.now().minus(Duration.ofMinutes(30)), TO_BE_RETURNED);

    assertThat(payments).extracting(SavingFundPayment::getId).containsExactly(stuck);
  }

  @Test
  void
      findVerifiedPaymentsNotReserved_returnsUncancelledVerifiedPaymentsReceivedBeforeTheCutoffAndVerifiedLongAgo() {
    var cutoff = Instant.parse("2025-10-01T13:00:00Z");
    var verifiedBefore = Instant.parse("2025-10-01T13:30:00Z");
    var notReserved = repository.savePaymentData(createPayment().externalId("1").build());
    var receivedAfterTheCutoff =
        repository.savePaymentData(createPayment().externalId("2").build());
    var verifiedJustNow = repository.savePaymentData(createPayment().externalId("3").build());
    var cancelled = repository.savePaymentData(createPayment().externalId("4").build());
    var reserved = repository.savePaymentData(createPayment().externalId("5").build());
    setReceivedAndStatusChanged(
        List.of(notReserved, cancelled, reserved),
        cutoff.minus(Duration.ofHours(3)),
        cutoff.minus(Duration.ofHours(2)));
    setReceivedAndStatusChanged(
        List.of(receivedAfterTheCutoff), cutoff.plusSeconds(1), cutoff.plus(Duration.ofMinutes(1)));
    setReceivedAndStatusChanged(
        List.of(verifiedJustNow), cutoff.minus(Duration.ofHours(3)), verifiedBefore.plusSeconds(1));
    List.of(notReserved, receivedAfterTheCutoff, verifiedJustNow, cancelled)
        .forEach(id -> updatePaymentStatus(id, VERIFIED));
    updatePaymentStatus(reserved, RESERVED);
    jdbcTemplate.update(
        "update saving_fund_payment set cancelled_at=:cancelled_at where id=:id",
        Map.of("id", cancelled, "cancelled_at", Timestamp.from(cutoff)));

    var payments = repository.findVerifiedPaymentsNotReserved(cutoff, verifiedBefore);

    assertThat(payments).extracting(SavingFundPayment::getId).containsExactly(notReserved);
  }

  private void setReceivedAndStatusChanged(
      List<UUID> ids, Instant receivedBefore, Instant statusChangedAt) {
    jdbcTemplate.update(
        "update saving_fund_payment set received_before=:received_before,"
            + " status_changed_at=:status_changed_at where id in (:ids)",
        Map.of(
            "ids",
            ids,
            "received_before",
            Timestamp.from(receivedBefore),
            "status_changed_at",
            Timestamp.from(statusChangedAt)));
  }

  @Test
  void findUnconfirmedPayments_returnsUncancelledCreatedPaymentsCreatedInsideTheReportingWindow() {
    var unconfirmed = repository.savePaymentData(createPayment().externalId("1").build());
    repository.savePaymentData(createPayment().externalId("2").build());
    var cancelled = repository.savePaymentData(createPayment().externalId("3").build());
    var received = repository.savePaymentData(createPayment().externalId("4").build());
    var olderThanTheWindow = repository.savePaymentData(createPayment().externalId("5").build());
    jdbcTemplate.update(
        "update saving_fund_payment set created_at=:created_at where id in (:ids)",
        Map.of(
            "created_at", Timestamp.from(Instant.now().minus(Duration.ofDays(2))),
            "ids", List.of(unconfirmed, cancelled, received)));
    jdbcTemplate.update(
        "update saving_fund_payment set created_at=:created_at where id=:id",
        Map.of(
            "created_at",
            Timestamp.from(Instant.now().minus(Duration.ofDays(10))),
            "id",
            olderThanTheWindow));
    repository.cancel(cancelled, "Kasutaja soovil");
    updatePaymentStatus(received, RECEIVED);

    var payments =
        repository.findUnconfirmedPayments(
            Instant.now().minus(Duration.ofDays(3)), Instant.now().minus(Duration.ofHours(36)));

    assertThat(payments).extracting(SavingFundPayment::getId).containsExactly(unconfirmed);
  }

  @Test
  void findRecentPayments() {
    var id1 =
        repository.savePaymentData(createPayment().externalId("1").description("abc").build());
    var id2 =
        repository.savePaymentData(createPayment().externalId("2").description("abc").build());
    var ignored =
        repository.savePaymentData(createPayment().externalId("3").description("def").build());

    jdbcTemplate.update(
        "update saving_fund_payment set created_at='2025-08-10'::date where id=:id",
        Map.of("id", id1));

    var recentPayments = repository.findRecentPayments("abc");

    assertThat(recentPayments).hasSize(1);
    assertThat(recentPayments).extracting("id").containsExactly(id2);
  }

  @ParameterizedTest
  @EnumSource(
      value = Status.class,
      names = {"CREATED", "RECEIVED", "VERIFIED"})
  void cancel(Status status) {
    var id = repository.savePaymentData(createPayment().build());
    updatePaymentStatus(id, status);

    repository.cancel(id, "Kasutaja soovil");

    var payments = repository.findPaymentsWithStatus(status);

    assertThat(payments).hasSize(1);
    assertThat(payments.getFirst().getCancelledAt()).isCloseTo(Instant.now(), within(10, SECONDS));
    assertThat(payments.getFirst().getReturnReason()).isEqualTo("Kasutaja soovil");
  }

  @Test
  void cancel_alreadyCancelled_refusesAndKeepsOriginalCancelledAt() {
    var id = repository.savePaymentData(createPayment().build());
    var originalCancelledAt = Instant.parse("2026-01-02T10:00:00Z");
    jdbcTemplate.update(
        "UPDATE saving_fund_payment SET cancelled_at=:cancelledAt WHERE id=:id",
        Map.of("id", id, "cancelledAt", Timestamp.from(originalCancelledAt)));

    assertThatThrownBy(() -> repository.cancel(id, "Kasutaja soovil"))
        .isInstanceOf(PaymentCancellationRefusedException.class);

    var stored = repository.findById(id).orElseThrow();
    assertThat(stored.getCancelledAt()).isEqualTo(originalCancelledAt);
    assertThat(stored.getReturnReason()).isNull();
  }

  @ParameterizedTest
  @EnumSource(
      value = Status.class,
      names = {"CREATED", "RECEIVED", "VERIFIED"},
      mode = EXCLUDE)
  void cancel_notAllowed(Status status) {
    var id = repository.savePaymentData(createPayment().build());
    updatePaymentStatus(id, status);

    assertThatThrownBy(() -> repository.cancel(id, "Kasutaja soovil"))
        .isInstanceOf(PaymentCancellationRefusedException.class);

    var payments = repository.findPaymentsWithStatus(status);

    assertThat(payments).hasSize(1);
    assertThat(payments.getFirst().getCancelledAt()).isNull();
    assertThat(payments.getFirst().getReturnReason()).isNull();
  }

  @ParameterizedTest
  @EnumSource(
      value = Status.class,
      names = {"CREATED", "RECEIVED"})
  void attachParty(Status status) {
    var user = createUser();
    var party = new PartyId(PERSON, user.getPersonalCode());

    var id = repository.savePaymentData(createPayment().build());
    updatePaymentStatus(id, status);

    repository.attachParty(id, party);

    var payments = repository.findPaymentsWithStatus(status);

    assertThat(payments).hasSize(1);
    assertThat(payments.getFirst().getPartyId()).isEqualTo(party);
  }

  @Test
  void attachParty_recordsTheThirdPartyDepositVerdict() {
    var user = createUser();
    var party = new PartyId(PERSON, user.getPersonalCode());

    var id = repository.savePaymentData(createPayment().build());
    updatePaymentStatus(id, RECEIVED);

    repository.attachParty(id, party, true);

    var payments = repository.findPaymentsWithStatus(RECEIVED);

    assertThat(payments).hasSize(1);
    assertThat(payments.getFirst().getPartyId()).isEqualTo(party);
    assertThat(payments.getFirst().getThirdPartyDeposit()).isTrue();
  }

  @Test
  void attachParty_withoutAVerdict_leavesTheThirdPartyDepositUndecided() {
    var user = createUser();
    var party = new PartyId(PERSON, user.getPersonalCode());

    var id = repository.savePaymentData(createPayment().build());
    updatePaymentStatus(id, RECEIVED);

    repository.attachParty(id, party);

    var payments = repository.findPaymentsWithStatus(RECEIVED);

    assertThat(payments).hasSize(1);
    assertThat(payments.getFirst().getPartyId()).isEqualTo(party);
    assertThat(payments.getFirst().getThirdPartyDeposit()).isNull();
  }

  @ParameterizedTest
  @EnumSource(
      value = Status.class,
      names = {"CREATED", "RECEIVED"},
      mode = EXCLUDE)
  void attachParty_notAllowed(Status status) {
    var user = createUser();
    var party = new PartyId(PERSON, user.getPersonalCode());

    var id = repository.savePaymentData(createPayment().build());
    updatePaymentStatus(id, status);

    assertThatThrownBy(() -> repository.attachParty(id, party))
        .isInstanceOf(RuntimeException.class);

    var payments = repository.findPaymentsWithStatus(status);

    assertThat(payments).hasSize(1);
    assertThat(payments.getFirst().getPartyId()).isNull();
  }

  @ParameterizedTest
  @EnumSource(
      value = Status.class,
      names = {"TO_BE_RETURNED", "RETURNED"})
  void attributeManually(Status status) {
    var user = createUser();
    var party = new PartyId(PERSON, user.getPersonalCode());
    var id = repository.savePaymentData(createPayment().build());
    updatePaymentStatus(id, status);

    repository.attributeManually(id, party);

    var payments = repository.findPaymentsWithStatus(VERIFIED);
    assertThat(payments).hasSize(1);
    assertThat(payments.getFirst().getPartyId()).isEqualTo(party);
    assertThat(payments.getFirst().getStatus()).isEqualTo(VERIFIED);
  }

  @ParameterizedTest
  @EnumSource(
      value = Status.class,
      names = {"TO_BE_RETURNED", "RETURNED"},
      mode = EXCLUDE)
  void attributeManually_notAllowed(Status status) {
    var user = createUser();
    var party = new PartyId(PERSON, user.getPersonalCode());
    var id = repository.savePaymentData(createPayment().build());
    updatePaymentStatus(id, status);

    assertThatThrownBy(() -> repository.attributeManually(id, party))
        .isInstanceOf(RuntimeException.class);

    var payments = repository.findPaymentsWithStatus(status);
    assertThat(payments).hasSize(1);
    assertThat(payments.getFirst().getPartyId()).isNull();
  }

  @Test
  void findPayments() {
    var id1 = repository.savePaymentData(createPayment().externalId("1").build());
    var id2 = repository.savePaymentData(createPayment().externalId("2").build());
    var id3 = repository.savePaymentData(createPayment().externalId("3").build());
    var ignoredId = repository.savePaymentData(createPayment().externalId("4").build());

    var user1 = createUser("37706154772");
    var user2 = createUser("36407145233");

    var party1 = new PartyId(PERSON, user1.getPersonalCode());
    var party2 = new PartyId(PERSON, user2.getPersonalCode());

    repository.attachParty(id1, party1);
    repository.attachParty(id2, party1);
    repository.attachParty(id3, party2);

    repository.changeStatus(id1, RECEIVED);

    assertThat(repository.findPayments(party1)).hasSize(2);
    assertThat(repository.findPayments(party1))
        .extracting("id")
        .containsExactlyInAnyOrder(id1, id2);
    assertThat(repository.findPayments(party2)).hasSize(1);
    assertThat(repository.findPayments(party2)).extracting("id").containsExactlyInAnyOrder(id3);
  }

  @Test
  void findAllById() {
    var id1 = repository.savePaymentData(createPayment().externalId("1").build());
    var id2 = repository.savePaymentData(createPayment().externalId("2").build());
    repository.savePaymentData(createPayment().externalId("3").build());

    assertThat(repository.findAllById(List.of(id1, id2, UUID.randomUUID())))
        .extracting("id")
        .containsExactlyInAnyOrder(id1, id2);
  }

  @Test
  void findAllByIdWithoutIds() {
    repository.savePaymentData(createPayment().build());

    assertThat(repository.findAllById(List.of())).isEmpty();
  }

  @Test
  void recordPayerNameScreening_storesTheOutcomeOnThePayment() {
    var id = repository.savePaymentData(createPayment().build());

    repository.recordPayerNameScreening(id, PaymentAcceptance.Screening.PEP_HIT);

    assertThat(
            jdbcTemplate.queryForObject(
                "select payer_name_screening from saving_fund_payment where id=:id",
                Map.of("id", id),
                String.class))
        .isEqualTo("PEP_HIT");
  }

  @Test
  void payerNameScreening_isNullUntilThePayerIsScreenedByName() {
    var id = repository.savePaymentData(createPayment().build());

    assertThat(
            jdbcTemplate.queryForObject(
                "select payer_name_screening from saving_fund_payment where id=:id",
                Map.of("id", id),
                String.class))
        .isNull();
  }

  @Test
  void returnReason() {
    var id = repository.savePaymentData(createPayment().build());

    repository.addReturnReason(id, "not ok");

    var payments = repository.findPaymentsWithStatus(CREATED);

    assertThat(payments).hasSize(1);
    assertThat(payments.getFirst().getReturnReason()).isEqualTo("not ok");
  }

  @Test
  void findByExternalId() {
    var id1 = repository.savePaymentData(createPayment().externalId("ext-123").build());
    var id2 = repository.savePaymentData(createPayment().externalId("ext-456").build());

    var result1 = repository.findByExternalId("ext-123");
    assertThat(result1).isPresent();
    assertThat(result1.get().getId()).isEqualTo(id1);
    assertThat(result1.get().getExternalId()).isEqualTo("ext-123");

    var result2 = repository.findByExternalId("ext-456");
    assertThat(result2).isPresent();
    assertThat(result2.get().getId()).isEqualTo(id2);

    var result3 = repository.findByExternalId("non-existent");
    assertThat(result3).isEmpty();
  }

  @Test
  void findAll() {
    assertThat(repository.findAll()).isEmpty();

    var id1 = repository.savePaymentData(createPayment().externalId("1").build());
    var id2 = repository.savePaymentData(createPayment().externalId("2").build());
    var id3 = repository.savePaymentData(createPayment().externalId("3").build());

    var allPayments = repository.findAll();
    assertThat(allPayments).hasSize(3);
    assertThat(allPayments).extracting("id").containsExactlyInAnyOrder(id1, id2, id3);
  }

  @Test
  void findWithdrawableIbans() {
    var user1 = createUser("37706154772");
    var user2 = createUser("36407145233");
    var code1 = user1.getPersonalCode();
    var code2 = user2.getPersonalCode();

    var id1 =
        repository.savePaymentData(
            createPayment()
                .externalId("1")
                .remitterIban("EE111111111111111111")
                .remitterIdCode(code1)
                .build());
    var id2 =
        repository.savePaymentData(
            createPayment()
                .externalId("2")
                .remitterIban("EE222222222222222222")
                .remitterIdCode(code1)
                .build());
    var id3 =
        repository.savePaymentData(
            createPayment()
                .externalId("3")
                .remitterIban("EE333333333333333333")
                .remitterIdCode(code1)
                .build());
    var id4 =
        repository.savePaymentData(
            createPayment()
                .externalId("4")
                .remitterIban("EE111111111111111111")
                .remitterIdCode(code1)
                .build());
    var id5 =
        repository.savePaymentData(
            createPayment()
                .externalId("5")
                .remitterIban("EE444444444444444444")
                .remitterIdCode(code1)
                .build());
    var id6 =
        repository.savePaymentData(
            createPayment()
                .externalId("6")
                .remitterIban("EE555555555555555555")
                .remitterIdCode(code2)
                .build());
    var id7 =
        repository.savePaymentData(
            createPayment()
                .externalId("7")
                .remitterIban("EE666666666666666666")
                .remitterIdCode(code1)
                .amount(new BigDecimal("-50.00"))
                .build());

    var party1 = new PartyId(PERSON, code1);
    var party2 = new PartyId(PERSON, code2);
    repository.attachParty(id1, party1);
    repository.attachParty(id2, party1);
    repository.attachParty(id3, party1);
    repository.attachParty(id4, party1);
    repository.attachParty(id5, party1);
    repository.attachParty(id6, party2);
    repository.attachParty(id7, party1);

    updatePaymentStatus(id1, RESERVED);
    updatePaymentStatus(id2, ISSUED);
    updatePaymentStatus(id3, PROCESSED);
    updatePaymentStatus(id4, RESERVED);
    updatePaymentStatus(id5, RECEIVED);
    updatePaymentStatus(id6, RESERVED);
    updatePaymentStatus(id7, PROCESSED);

    var result = repository.findWithdrawableIbans(party1);

    assertThat(result)
        .containsExactly("EE111111111111111111", "EE222222222222222222", "EE333333333333333333");
  }

  @Test
  void findWithdrawableIbansExcludesIbansDepositedByAnotherParty() {
    var child = createUser("37706154772");
    var childCode = child.getPersonalCode();
    var parentCode = "38812121215";

    var selfDeposit =
        repository.savePaymentData(
            createPayment()
                .externalId("self")
                .remitterIban("EE111111111111111111")
                .remitterIdCode(childCode)
                .build());
    var parentDeposit =
        repository.savePaymentData(
            createPayment()
                .externalId("parent")
                .remitterIban("EE222222222222222222")
                .remitterIdCode(parentCode)
                .build());

    var childParty = new PartyId(PERSON, childCode);
    repository.attachParty(selfDeposit, childParty);
    repository.attachParty(parentDeposit, childParty);

    updatePaymentStatus(selfDeposit, PROCESSED);
    updatePaymentStatus(parentDeposit, PROCESSED);

    var result = repository.findWithdrawableIbans(childParty);

    assertThat(result).containsExactly("EE111111111111111111");
  }

  private SavingFundPayment callbackPayment() {
    return SavingFundPayment.builder()
        .remitterName("First Last")
        .remitterIban("EE111111111111111111")
        .amount(new BigDecimal("1000.00"))
        .description(CALLBACK_DESCRIPTION)
        .build();
  }

  @Test
  void findOriginalPaymentByIbanAndAmount_onlyMatchesPaymentsThatLandedOnTheGivenAccount() {
    var onDepositAccount =
        repository.savePaymentData(
            createPayment().externalId("on-deposit").beneficiaryIban("DEPOSIT-IBAN").build());
    var onPayoutAccount =
        repository.savePaymentData(
            createPayment().externalId("on-payout").beneficiaryIban("PAYOUT-IBAN").build());
    updatePaymentStatus(onDepositAccount, TO_BE_RETURNED);
    updatePaymentStatus(onPayoutAccount, TO_BE_RETURNED);

    assertThat(
            repository.findOriginalPaymentByIbanAndAmount(
                "IBAN-1", new BigDecimal("-100.70"), "DEPOSIT-IBAN"))
        .map(SavingFundPayment::getId)
        .contains(onDepositAccount);
    assertThat(
            repository.findOriginalPaymentByIbanAndAmount(
                "IBAN-1", new BigDecimal("-100.70"), "OTHER-IBAN"))
        .isEmpty();
  }

  private SavingFundPayment.SavingFundPaymentBuilder createPayment() {
    return SavingFundPayment.builder()
        .remitterName("John Doe")
        .remitterIdCode("12345")
        .remitterIban("IBAN-1")
        .beneficiaryName("Jane Smith")
        .beneficiaryIdCode("67890")
        .beneficiaryIban("IBAN-2")
        .amount(new BigDecimal("100.70"))
        .description("my money")
        .externalId("abc123");
  }

  private int updatePaymentStatus(UUID paymentId, Status initialStatus) {
    return jdbcTemplate.update(
        "update saving_fund_payment set status=:status where id=:id",
        Map.of("status", initialStatus.name(), "id", paymentId));
  }

  private User createUser() {
    return createUser("48806046007");
  }

  private User createUser(String personalCode) {
    return userRepository.save(
        User.builder().firstName("John").lastName("Smith").personalCode(personalCode).build());
  }

  @Test
  void findUnmatchedOutgoingReturns_excludesInternalTransfers() {
    var regularReturn =
        repository.savePaymentData(
            createPayment()
                .externalId("regular-return")
                .remitterName("Tuleva Fondid AS")
                .beneficiaryName("Customer Name")
                .amount(new BigDecimal("-100.00"))
                .build());
    var internalTransfer =
        repository.savePaymentData(
            createPayment()
                .externalId("internal-transfer")
                .remitterName("Tuleva Fondid AS")
                .beneficiaryName("Tuleva Fondid AS")
                .amount(new BigDecimal("-530000.00"))
                .build());
    var incomingPayment =
        repository.savePaymentData(
            createPayment().externalId("incoming").amount(new BigDecimal("50.00")).build());

    updatePaymentStatus(regularReturn, PROCESSED);
    updatePaymentStatus(internalTransfer, PROCESSED);
    updatePaymentStatus(incomingPayment, PROCESSED);

    var unmatchedReturns = repository.findUnmatchedOutgoingReturns("IBAN-1");

    assertThat(unmatchedReturns).extracting("id").containsExactly(regularReturn);
  }

  @Test
  void findUnmatchedOutgoingReturns_filtersbyRemitterIban() {
    var depositIban = "EE111111111111111111";
    var withdrawalIban = "EE999999999999999999";
    var depositReturn =
        repository.savePaymentData(
            createPayment()
                .externalId("deposit-return")
                .remitterIban(depositIban)
                .remitterName("Tuleva Fondid AS")
                .beneficiaryName("Customer Name")
                .amount(new BigDecimal("-100.00"))
                .build());
    var withdrawalPayout =
        repository.savePaymentData(
            createPayment()
                .externalId("withdrawal-payout")
                .remitterIban(withdrawalIban)
                .remitterName("Tuleva Fondid AS")
                .beneficiaryName("Customer Name")
                .amount(new BigDecimal("-3663.21"))
                .build());

    updatePaymentStatus(depositReturn, PROCESSED);
    updatePaymentStatus(withdrawalPayout, PROCESSED);

    var unmatchedReturns = repository.findUnmatchedOutgoingReturns(depositIban);

    assertThat(unmatchedReturns).extracting("id").containsExactly(depositReturn);
  }
}
