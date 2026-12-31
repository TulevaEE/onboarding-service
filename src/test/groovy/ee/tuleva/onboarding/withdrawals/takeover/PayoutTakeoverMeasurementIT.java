package ee.tuleva.onboarding.withdrawals.takeover;

import static ee.tuleva.onboarding.mandate.batch.MandateBatchStatus.SIGNED;
import static ee.tuleva.onboarding.mandate.details.BankAccountDetails.BankAccountType.ESTONIAN;
import static ee.tuleva.onboarding.pillar.Pillar.THIRD;
import static ee.tuleva.onboarding.withdrawals.takeover.CheckFailure.NOT_DETERMINABLE;
import static ee.tuleva.onboarding.withdrawals.takeover.PayoutTakeoverVerdict.INCOMPLETE;
import static ee.tuleva.onboarding.withdrawals.takeover.PayoutTakeoverVerdict.WOULD_HOLD;
import static ee.tuleva.onboarding.withdrawals.takeover.SignedPayoutBatchFixture.SIGNED_AT;
import static ee.tuleva.onboarding.withdrawals.takeover.TakeoverSignal.CONTACT_CHANGED;
import static ee.tuleva.onboarding.withdrawals.takeover.TakeoverSignal.FOREIGN_COUNTRY;
import static ee.tuleva.onboarding.withdrawals.takeover.TakeoverSignal.LARGE_PAYOUT;
import static ee.tuleva.onboarding.withdrawals.takeover.TakeoverSignal.NEW_IBAN;
import static java.time.temporal.ChronoUnit.DAYS;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.InstanceOfAssertFactories.COLLECTION;
import static org.assertj.core.api.InstanceOfAssertFactories.MAP;

import ee.tuleva.onboarding.auth.ClientOrigin;
import ee.tuleva.onboarding.country.Country;
import ee.tuleva.onboarding.mandate.Mandate;
import ee.tuleva.onboarding.mandate.batch.MandateBatch;
import ee.tuleva.onboarding.mandate.details.BankAccountDetails;
import ee.tuleva.onboarding.mandate.details.FundPensionOpeningMandateDetails;
import ee.tuleva.onboarding.mandate.details.FundPensionOpeningMandateDetails.FundPensionDuration;
import ee.tuleva.onboarding.mandate.details.MandateDetails;
import ee.tuleva.onboarding.mandate.details.PartialWithdrawalMandateDetails;
import ee.tuleva.onboarding.mandate.details.PartialWithdrawalMandateDetails.FundWithdrawalAmount;
import ee.tuleva.onboarding.mandate.event.MandateBatchSignatureStored;
import ee.tuleva.onboarding.savings.SavingsFundIbans;
import ee.tuleva.onboarding.savings.fund.OwnDepositHistory;
import ee.tuleva.onboarding.time.ClockConfig;
import ee.tuleva.onboarding.user.ReplacedContacts;
import ee.tuleva.onboarding.user.User;
import ee.tuleva.onboarding.user.contact.ContactChangeRepository;
import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.boot.jpa.test.autoconfigure.TestEntityManager;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;

@DataJpaTest
@Import({
  PayoutTakeoverMeasurement.class,
  PayoutTakeoverEvaluator.class,
  PayoutTakeoverConfiguration.class,
  PayoutSignalCheckConfiguration.class,
  PayoutLargePayoutCheck.class,
  PayoutNewIbanCheck.class,
  PayoutContactChangeCheck.class,
  PayoutCountryCheck.class,
  EarlierPayoutIbans.class,
  SavingsFundIbans.class,
  OwnDepositHistory.class,
  ThirdPillarTransactionIbans.class,
  ReplacedContacts.class,
  ContactChangeRepository.class,
  ClockConfig.class,
  PayoutTakeoverMeasurementIT.OnTheSigningThread.class
})
class PayoutTakeoverMeasurementIT {

  private static final String SIGNER_CODE = "38812121215";
  private static final String PAYOUT_IBAN = "EE471000001020145685";
  private static final String EARLIER_IBAN = "EE442200221092874625";
  private static final String THIRD_PILLAR = "EE3600001707";
  private static final Instant A_YEAR_BEFORE = SIGNED_AT.minus(365, DAYS);
  private static final ClientOrigin SIGNED_FROM_FINLAND =
      new ClientOrigin("192.0.2.30", "FI", "Mozilla/5.0 (test)");

  @TestConfiguration
  static class OnTheSigningThread {

    @Bean
    PayoutTakeoverExecutor payoutTakeoverExecutor() {
      return new PayoutTakeoverExecutor(Runnable::run);
    }
  }

  @Autowired ApplicationEventPublisher eventPublisher;
  @Autowired MandateBatchTakeoverCheckRepository repository;
  @Autowired TestEntityManager entityManager;
  @Autowired JdbcClient jdbcClient;

  @Test
  void aSignedPayoutBatchGetsItsVerdictRecordedWithEveryMeasurement() {
    var user = persistedUser();
    var earlier = payoutMandate(user, withdrawalTo(EARLIER_IBAN, 10));
    acceptedByEpis(earlier, A_YEAR_BEFORE);
    var signing = payoutMandate(user, withdrawalTo(PAYOUT_IBAN, 90));

    signed(user, signing);

    assertThat(readBack())
        .usingRecursiveComparison()
        .ignoringFields("id", "evaluatedAt", "checkDurationsMs")
        .isEqualTo(
            MandateBatchTakeoverCheck.builder()
                .mandateBatchId(signing.getMandateBatch().getId())
                .userId(user.getId())
                .signedAt(SIGNED_AT)
                .requestOrigin(SIGNED_FROM_FINLAND)
                .locale(Locale.ENGLISH)
                .signals(Set.of(LARGE_PAYOUT, NEW_IBAN, FOREIGN_COUNTRY))
                .verdict(WOULD_HOLD)
                .maxWithdrawalPercentage(90)
                .payoutIbanSightings(
                    Map.of(signing.getIdOrThrow(), new PayoutIbanSighting(null, A_YEAR_BEFORE)))
                .failedChecks(Map.of())
                .build());
    assertThat(readBack())
        .extracting("checkDurationsMs", MAP)
        .containsOnlyKeys(LARGE_PAYOUT, NEW_IBAN, CONTACT_CHANGED, FOREIGN_COUNTRY);
  }

  @Test
  void aBatchWhoseSigningOriginWasNeverReadIsNotJudgedByItsCountry() {
    var user = persistedUser();
    var earlier = payoutMandate(user, withdrawalTo(EARLIER_IBAN, 10));
    acceptedByEpis(earlier, A_YEAR_BEFORE);
    var signing = payoutMandate(user, withdrawalTo(PAYOUT_IBAN, 90));

    signed(user, signing, null);

    assertThat(readBack())
        .usingRecursiveComparison()
        .comparingOnlyFields("requestOrigin", "signals", "verdict", "failedChecks")
        .isEqualTo(
            MandateBatchTakeoverCheck.builder()
                .signals(Set.of(LARGE_PAYOUT, NEW_IBAN))
                .verdict(INCOMPLETE)
                .failedChecks(Map.of(FOREIGN_COUNTRY, NOT_DETERMINABLE))
                .build());
  }

  @Test
  void aFundPensionOpeningIsNeverALargePayout() {
    var user = persistedUser();
    var opening = payoutMandate(user, fundPensionTo(PAYOUT_IBAN));

    signed(user, opening);

    var row = readBack();
    assertThat(row).extracting("signals", COLLECTION).doesNotContain(LARGE_PAYOUT);
    assertThat(row)
        .usingRecursiveComparison()
        .comparingOnlyFields("maxWithdrawalPercentage", "failedChecks")
        .isEqualTo(MandateBatchTakeoverCheck.builder().failedChecks(Map.of()).build());
  }

  @Test
  void aSignedBatchWithoutAPayoutGetsNoVerdict() {
    var user = persistedUser();
    var batch =
        entityManager.persistAndFlush(
            MandateBatch.builder().status(SIGNED).mandates(new ArrayList<>()).build());

    eventPublisher.publishEvent(
        new MandateBatchSignatureStored(
            user, batch, Locale.ENGLISH, SIGNED_AT, SIGNED_FROM_FINLAND));

    assertThat(repository.findAll()).isEmpty();
  }

  private void signed(User user, Mandate signing) {
    signed(user, signing, SIGNED_FROM_FINLAND);
  }

  private void signed(User user, Mandate signing, @Nullable ClientOrigin signedFrom) {
    eventPublisher.publishEvent(
        new MandateBatchSignatureStored(
            user, signing.getMandateBatch(), Locale.ENGLISH, SIGNED_AT, signedFrom));
    entityManager.flush();
    entityManager.clear();
  }

  private MandateBatchTakeoverCheck readBack() {
    var rows = repository.findAll();
    assertThat(rows).hasSize(1);
    return rows.iterator().next();
  }

  private User persistedUser() {
    return entityManager.persistAndFlush(
        User.builder().firstName("Test").lastName("Person").personalCode(SIGNER_CODE).build());
  }

  private static PartialWithdrawalMandateDetails withdrawalTo(String iban, int percentage) {
    return new PartialWithdrawalMandateDetails(
        THIRD,
        new BankAccountDetails(ESTONIAN, iban),
        List.of(new FundWithdrawalAmount(THIRD_PILLAR, percentage, BigDecimal.TEN)),
        "EST");
  }

  private static FundPensionOpeningMandateDetails fundPensionTo(String iban) {
    return new FundPensionOpeningMandateDetails(
        THIRD, new FundPensionDuration(20, true), new BankAccountDetails(ESTONIAN, iban));
  }

  private Mandate payoutMandate(User user, MandateDetails details) {
    var batch =
        entityManager.persist(
            MandateBatch.builder().status(SIGNED).mandates(new ArrayList<>()).build());
    var mandate =
        Mandate.builder()
            .user(user)
            .pillar(details.pillar().toInt())
            .details(details)
            .address(Country.builder().countryCode("EE").build())
            .metadata(Map.of())
            .fundTransferExchanges(List.of())
            .build();
    mandate.setMandateBatch(batch);
    batch.getMandates().add(mandate);
    entityManager.persistAndFlush(mandate);
    return mandate;
  }

  private void acceptedByEpis(Mandate mandate, Instant sentAt) {
    jdbcClient
        .sql(
            """
            INSERT INTO mandate_process (mandate_id, process_id, type, successful, created_date)
            VALUES (:mandateId, :processId, 'WITHDRAWAL_THIRD_PILLAR', TRUE, :createdDate)
            """)
        .param("mandateId", mandate.getIdOrThrow())
        .param("processId", UUID.randomUUID().toString())
        .param("createdDate", Timestamp.from(sentAt))
        .update();
  }
}
