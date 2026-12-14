package ee.tuleva.onboarding.withdrawals.takeover;

import static ee.tuleva.onboarding.mandate.batch.MandateBatchStatus.SIGNED;
import static ee.tuleva.onboarding.mandate.details.BankAccountDetails.BankAccountType.ESTONIAN;
import static ee.tuleva.onboarding.pillar.Pillar.THIRD;
import static ee.tuleva.onboarding.withdrawals.takeover.PayoutTakeoverVerdict.WOULD_HOLD;
import static ee.tuleva.onboarding.withdrawals.takeover.SignedPayoutBatchFixture.SIGNED_AT;
import static ee.tuleva.onboarding.withdrawals.takeover.TakeoverSignal.FOREIGN_COUNTRY;
import static ee.tuleva.onboarding.withdrawals.takeover.TakeoverSignal.LARGE_PAYOUT;
import static java.util.Objects.requireNonNull;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.springframework.transaction.annotation.Propagation.NOT_SUPPORTED;

import ee.tuleva.onboarding.auth.ClientOrigin;
import ee.tuleva.onboarding.country.Country;
import ee.tuleva.onboarding.mandate.Mandate;
import ee.tuleva.onboarding.mandate.batch.MandateBatch;
import ee.tuleva.onboarding.mandate.details.BankAccountDetails;
import ee.tuleva.onboarding.mandate.details.PartialWithdrawalMandateDetails;
import ee.tuleva.onboarding.mandate.details.PartialWithdrawalMandateDetails.FundWithdrawalAmount;
import ee.tuleva.onboarding.mandate.event.MandateBatchSignatureStored;
import ee.tuleva.onboarding.savings.SavingsFundIbans;
import ee.tuleva.onboarding.savings.fund.OwnDepositHistory;
import ee.tuleva.onboarding.time.ClockConfig;
import ee.tuleva.onboarding.user.ReplacedContacts;
import ee.tuleva.onboarding.user.User;
import ee.tuleva.onboarding.user.contact.ContactChangeRepository;
import jakarta.persistence.EntityManager;
import java.math.BigDecimal;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

@DataJpaTest
@Transactional(propagation = NOT_SUPPORTED)
@Import({
  PayoutTakeoverMeasurement.class,
  PayoutTakeoverExecutor.class,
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
  ClockConfig.class
})
class PayoutTakeoverMeasurementOffThreadIT {

  private static final String SIGNER_CODE = "38812121215";
  private static final String THIRD_PILLAR = "EE3600001707";
  private static final ClientOrigin SIGNED_FROM_FINLAND =
      new ClientOrigin("192.0.2.30", "FI", "Mozilla/5.0 (test)");

  @Autowired ApplicationEventPublisher eventPublisher;
  @Autowired MandateBatchTakeoverCheckRepository repository;
  @Autowired EntityManager entityManager;
  @Autowired PlatformTransactionManager transactionManager;
  @Autowired JdbcClient jdbcClient;

  private @Nullable Mandate signing;

  @AfterEach
  void removeWhatTheTestCommitted() {
    if (signing != null) {
      var batchId = signing.getMandateBatch().getId();
      var userId = signing.getUser().getId();
      jdbcClient
          .sql("DELETE FROM mandate_batch_takeover_check WHERE mandate_batch_id = :batchId")
          .param("batchId", batchId)
          .update();
      jdbcClient
          .sql("DELETE FROM mandate WHERE user_id = :userId")
          .param("userId", userId)
          .update();
      jdbcClient
          .sql("DELETE FROM mandate_batch WHERE id = :batchId")
          .param("batchId", batchId)
          .update();
      jdbcClient.sql("DELETE FROM users WHERE id = :userId").param("userId", userId).update();
    }
  }

  @Test
  void aSignedPayoutBatchIsMeasuredOnTheTakeoverThreadsAgainstTheDatabase() {
    var signing = committedPayout();
    this.signing = signing;

    eventPublisher.publishEvent(
        new MandateBatchSignatureStored(
            signing.getUser(),
            signing.getMandateBatch(),
            Locale.ENGLISH,
            SIGNED_AT,
            SIGNED_FROM_FINLAND));

    await().atMost(Duration.ofSeconds(30)).until(() -> repository.count() == 1);
    assertThat(repository.findAll().iterator().next())
        .usingRecursiveComparison()
        .comparingOnlyFields("mandateBatchId", "signals", "verdict", "failedChecks")
        .isEqualTo(
            MandateBatchTakeoverCheck.builder()
                .mandateBatchId(signing.getMandateBatch().getId())
                .signals(Set.of(LARGE_PAYOUT, FOREIGN_COUNTRY))
                .verdict(WOULD_HOLD)
                .failedChecks(Map.of())
                .build());
  }

  private Mandate committedPayout() {
    return requireNonNull(
        new TransactionTemplate(transactionManager)
            .execute(
                status -> {
                  var user =
                      User.builder()
                          .firstName("Test")
                          .lastName("Person")
                          .personalCode(SIGNER_CODE)
                          .build();
                  entityManager.persist(user);
                  var batch =
                      MandateBatch.builder().status(SIGNED).mandates(new ArrayList<>()).build();
                  entityManager.persist(batch);
                  var details =
                      new PartialWithdrawalMandateDetails(
                          THIRD,
                          new BankAccountDetails(ESTONIAN, "EE111111111111111111"),
                          List.of(new FundWithdrawalAmount(THIRD_PILLAR, 90, BigDecimal.TEN)),
                          "EST");
                  var mandate =
                      Mandate.builder()
                          .user(user)
                          .pillar(THIRD.toInt())
                          .details(details)
                          .address(Country.builder().countryCode("EE").build())
                          .metadata(Map.of())
                          .fundTransferExchanges(List.of())
                          .build();
                  mandate.setMandateBatch(batch);
                  batch.getMandates().add(mandate);
                  entityManager.persist(mandate);
                  return mandate;
                }));
  }
}
