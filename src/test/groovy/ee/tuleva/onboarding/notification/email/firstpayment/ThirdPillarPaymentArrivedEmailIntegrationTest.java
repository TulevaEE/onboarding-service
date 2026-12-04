package ee.tuleva.onboarding.notification.email.firstpayment;

import static ee.tuleva.onboarding.analytics.AnalyticsThirdPillarTransactionFixture.exampleTransactionBuilder;
import static ee.tuleva.onboarding.notification.email.EmailType.THIRD_PILLAR_PAYMENT_ARRIVED;
import static ee.tuleva.onboarding.notification.email.EmailType.THIRD_PILLAR_PAYMENT_REMINDER_MANDATE;
import static ee.tuleva.onboarding.notification.email.EmailType.THIRD_PILLAR_PAYMENT_SUCCESS_MANDATE;
import static ee.tuleva.onboarding.notification.email.EmailType.THIRD_PILLAR_SUGGEST_SECOND;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

import com.microtripit.mandrillapp.lutung.view.MandrillMessage;
import com.microtripit.mandrillapp.lutung.view.MandrillMessageStatus;
import com.microtripit.mandrillapp.lutung.view.MandrillScheduledMessageInfo;
import ee.tuleva.onboarding.analytics.transaction.thirdpillar.AnalyticsThirdPillarTransactionRepository;
import ee.tuleva.onboarding.analytics.transaction.unitowner.UnitOwner;
import ee.tuleva.onboarding.analytics.transaction.unitowner.UnitOwnerRepository;
import ee.tuleva.onboarding.auth.principal.Person;
import ee.tuleva.onboarding.notification.email.EmailPersistenceService;
import ee.tuleva.onboarding.notification.email.EmailService;
import ee.tuleva.onboarding.notification.email.EmailStatus;
import ee.tuleva.onboarding.notification.email.persistence.EmailRepository;
import ee.tuleva.onboarding.nudge.NudgeContext;
import ee.tuleva.onboarding.nudge.NudgeDecision;
import ee.tuleva.onboarding.nudge.NudgeDecisionService;
import ee.tuleva.onboarding.nudge.NudgeKey;
import ee.tuleva.onboarding.user.User;
import ee.tuleva.onboarding.user.UserRepository;
import ee.tuleva.onboarding.user.UserService;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Optional;
import java.util.stream.Stream;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

@SpringBootTest
@TestPropertySource(
    properties = {
      "third-pillar-payment-arrived.dry-run=false",
      "third-pillar-payment-arrived.history-floor=9999-12-31"
    })
class ThirdPillarPaymentArrivedEmailIntegrationTest {

  private static final String OWN_MONEY_SOURCE = "Osakute väljalase isikult laekumiste alusel";
  private static final String EMPLOYER_SOURCE = "Osakute väljalase tööandjalt laekumiste alusel";

  private static final String ACCOUNT_HOLDER = TestPersonalCodes.withValidChecksum("3860101000");
  private static final String IN_APP_PAYER = TestPersonalCodes.withValidChecksum("3850101000");
  private static final String LONG_TIME_SAVER = TestPersonalCodes.withValidChecksum("3881212121");
  private static final String EMPLOYER_PAID = TestPersonalCodes.withValidChecksum("3900101000");
  private static final String REGISTRY_ONLY = TestPersonalCodes.withValidChecksum("3870101000");
  private static final String UNDERAGE = TestPersonalCodes.withValidChecksum("5160101000");
  private static final String DECEASED = TestPersonalCodes.withValidChecksum("3840101000");

  @Autowired private ThirdPillarPaymentArrivedJob job;
  @Autowired private AnalyticsThirdPillarTransactionRepository transactionRepository;
  @Autowired private UnitOwnerRepository unitOwnerRepository;
  @Autowired private UserRepository userRepository;
  @Autowired private EmailRepository emailRepository;
  @Autowired private EmailPersistenceService emailPersistenceService;
  @Autowired private JdbcClient jdbcClient;
  @Autowired private ThirdPillarPaymentArrivedClaims claims;
  @Autowired private ThirdPillarPaymentArrivedEmailService paymentArrivedEmailService;
  @Autowired private UserService userService;
  @Autowired private PlatformTransactionManager transactionManager;

  @MockitoBean private EmailService emailService;
  @MockitoBean private NudgeDecisionService nudgeDecisionService;

  @BeforeEach
  void stubMandrill() {
    given(nudgeDecisionService.decideOffline(any(User.class), any(NudgeContext.class)))
        .willReturn(NudgeDecision.of(NudgeKey.SECOND_PILLAR_TRANSFER));
    given(nudgeDecisionService.decideForRegistryOnly(any(Person.class), any(NudgeContext.class)))
        .willReturn(NudgeDecision.of(NudgeKey.SECOND_PILLAR_START));
    given(emailService.newMandrillMessage(any(), any(), any(), any()))
        .willReturn(new MandrillMessage());
    var response = org.mockito.Mockito.mock(MandrillMessageStatus.class);
    given(response.getId()).willReturn("mandrill-id");
    given(response.getStatus()).willReturn("sent");
    given(emailService.sendFromBackgroundJob(any(Person.class), any(), any()))
        .willReturn(Optional.of(response));
    given(emailService.send(any(Person.class), any(), any(), any(Instant.class)))
        .willReturn(Optional.of(response));
  }

  @AfterEach
  void cleanUp() {
    transactionRepository.deleteAll();
    unitOwnerRepository.deleteAll();
    emailRepository.deleteAll();
    Stream.of(
            ACCOUNT_HOLDER,
            IN_APP_PAYER,
            LONG_TIME_SAVER,
            EMPLOYER_PAID,
            REGISTRY_ONLY,
            UNDERAGE,
            DECEASED)
        .forEach(code -> userRepository.findByPersonalCode(code).ifPresent(userRepository::delete));
    jdbcClient.sql("DELETE FROM third_pillar_payment_arrived_claim").update();
    jdbcClient.sql("DELETE FROM saving_fund_payment").update();
  }

  @Test
  void sendsTheEmailOnceToAFirstTimePayerWithAnAccount() {
    saveUser(ACCOUNT_HOLDER, "account.holder@example.com");
    saveOwnPayment(ACCOUNT_HOLDER, LocalDate.now().minusDays(1), new BigDecimal("300.00"));

    job.run();
    job.run();

    verify(emailService, times(1))
        .newMandrillMessage(
            eq("account.holder@example.com"),
            eq("third_pillar_payment_arrived_et"),
            argThat(
                mergeVars ->
                    Boolean.TRUE.equals(mergeVars.get("suggestSecondPillar"))
                        && Boolean.TRUE.equals(mergeVars.get("hasTulevaUser"))
                        && LocalDate.now()
                            .minusDays(1)
                            .format(java.time.format.DateTimeFormatter.ofPattern("dd.MM.yyyy"))
                            .equals(mergeVars.get("paymentDate"))),
            any());
    verify(emailService, times(1))
        .sendFromBackgroundJob(
            argThat((Person person) -> ACCOUNT_HOLDER.equals(person.getPersonalCode())),
            any(),
            eq("third_pillar_payment_arrived_et"));
    assertThat(sentEmailCount()).isEqualTo(1);
    assertThat(claimCount()).isEqualTo(1);
  }

  @Test
  void skipsAnInAppPayerWhoAlreadyGotThePaymentSuccessEmail() {
    User user = saveUser(IN_APP_PAYER, "in.app@example.com");
    emailPersistenceService.save(user, THIRD_PILLAR_PAYMENT_SUCCESS_MANDATE, EmailStatus.SENT);
    saveOwnPayment(IN_APP_PAYER, LocalDate.now().minusDays(1), new BigDecimal("100.00"));

    job.run();

    verify(emailService, never()).sendFromBackgroundJob(any(Person.class), any(), any());
  }

  @Test
  void skipsAnInAppMandateSignerWhoIsAlreadyInTheExistingEmailSequence() {
    User user = saveUser(IN_APP_PAYER, "mandate.signer@example.com");
    emailPersistenceService.save(user, THIRD_PILLAR_PAYMENT_REMINDER_MANDATE, EmailStatus.SENT);
    saveOwnPayment(IN_APP_PAYER, LocalDate.now().minusDays(1), new BigDecimal("100.00"));

    job.run();

    verify(emailService, never()).sendFromBackgroundJob(any(Person.class), any(), any());
    assertThat(claimCount()).isZero();
  }

  @Test
  void skipsASaverWhoseFirstPaymentWasLongAgo() {
    saveUser(LONG_TIME_SAVER, "long.time@example.com");
    saveOwnPayment(LONG_TIME_SAVER, LocalDate.now().minusYears(2), new BigDecimal("50.00"));
    saveOwnPayment(LONG_TIME_SAVER, LocalDate.now().minusDays(1), new BigDecimal("100.00"));

    job.run();

    verify(emailService, never()).sendFromBackgroundJob(any(Person.class), any(), any());
  }

  @Test
  void skipsEmployerPaidContributions() {
    saveUser(EMPLOYER_PAID, "employer.paid@example.com");
    transactionRepository.save(
        exampleTransactionBuilder()
            .personalId(EMPLOYER_PAID)
            .reportingDate(LocalDate.now().minusDays(1))
            .transactionSource(EMPLOYER_SOURCE)
            .transactionValue(new BigDecimal("100.00"))
            .build());

    job.run();

    verify(emailService, never()).sendFromBackgroundJob(any(Person.class), any(), any());
  }

  @Test
  void sendsToARegistryOnlyPayerUsingTheirRegistryEmailAndLanguage() {
    saveUnitOwner(REGISTRY_ONLY, "registry.only@example.com", "ENG", "LXK75");
    saveOwnPayment(REGISTRY_ONLY, LocalDate.now().minusDays(2), new BigDecimal("250.00"));

    job.run();

    verify(emailService, times(1))
        .newMandrillMessage(
            eq("registry.only@example.com"),
            eq("third_pillar_payment_arrived_en"),
            argThat(
                mergeVars ->
                    !mergeVars.containsKey("suggestSecondPillar")
                        && Boolean.FALSE.equals(mergeVars.get("hasTulevaUser"))),
            any());
    verify(emailService, times(1))
        .sendFromBackgroundJob(
            argThat((Person person) -> REGISTRY_ONLY.equals(person.getPersonalCode())),
            any(),
            eq("third_pillar_payment_arrived_en"));
  }

  @Test
  void schedulesTheSecondPillarLetterForARegistryOnlyPayerWhoseSecondPillarIsElsewhere() {
    given(nudgeDecisionService.decideForRegistryOnly(any(Person.class), any(NudgeContext.class)))
        .willReturn(NudgeDecision.secondPillarTransfer(null));
    saveUnitOwner(REGISTRY_ONLY, "registry.only@example.com", "EST", "LXK75");
    saveOwnPayment(REGISTRY_ONLY, LocalDate.now().minusDays(1), new BigDecimal("100.00"));

    job.run();
    job.run();

    verify(emailService, times(1))
        .newMandrillMessage(
            eq("registry.only@example.com"),
            eq("third_pillar_suggest_second_et"),
            argThat(mergeVars -> Boolean.TRUE.equals(mergeVars.get("followsPaymentArrived"))),
            any());
    verify(emailService, times(1))
        .send(
            argThat((Person person) -> REGISTRY_ONLY.equals(person.getPersonalCode())),
            any(),
            eq("third_pillar_suggest_second_et"),
            any(Instant.class));
    assertThat(letterNudges()).containsExactly("nudge_second_pillar");
  }

  @Test
  void asksARegistryOnlyPayerWhoseSecondPillarIsElsewhereToCheckTheirFeesInTheArrivedEmail() {
    given(nudgeDecisionService.decideForRegistryOnly(any(Person.class), any(NudgeContext.class)))
        .willReturn(NudgeDecision.secondPillarTransfer(null));
    saveUnitOwner(REGISTRY_ONLY, "registry.only@example.com", "EST", "LXK75");
    saveOwnPayment(REGISTRY_ONLY, LocalDate.now().minusDays(1), new BigDecimal("100.00"));

    job.run();

    verify(emailService, times(1))
        .newMandrillMessage(
            eq("registry.only@example.com"),
            eq("third_pillar_payment_arrived_et"),
            argThat(
                mergeVars ->
                    Boolean.TRUE.equals(mergeVars.get("suggestSecondPillar"))
                        && Boolean.FALSE.equals(mergeVars.get("hasTulevaUser"))),
            eq(java.util.List.of("third_pillar_payment_arrived", "nudge_second_pillar")));
    assertThat(arrivedNudges()).containsExactly("nudge_second_pillar");
    assertThat(letterNudges()).containsExactly("nudge_second_pillar");
  }

  @Test
  void cancelsTheSecondPillarLetterWhenARegistryOnlyPayerCreatesAnAccountBeforeItGoesOut() {
    scheduleTheSecondPillarLetterForARegistryOnlyPayer();

    userService.createNewUser(registryOnlyAccount());

    verify(emailService).cancelScheduledEmail("letter-id");
    assertThat(letterStatuses()).containsExactly(EmailStatus.CANCELLED.name());
  }

  @Test
  void keepsTheSecondPillarLetterWhenCreatingTheAccountRollsBack() {
    scheduleTheSecondPillarLetterForARegistryOnlyPayer();

    new TransactionTemplate(transactionManager)
        .executeWithoutResult(
            transaction -> {
              userService.createNewUser(registryOnlyAccount());
              transaction.setRollbackOnly();
            });

    verify(emailService, never()).cancelScheduledEmail(any());
    assertThat(letterStatuses()).containsExactly(EmailStatus.SCHEDULED.name());
  }

  private void scheduleTheSecondPillarLetterForARegistryOnlyPayer() {
    given(nudgeDecisionService.decideForRegistryOnly(any(Person.class), any(NudgeContext.class)))
        .willReturn(NudgeDecision.secondPillarTransfer(null));
    var scheduled = org.mockito.Mockito.mock(MandrillMessageStatus.class);
    given(scheduled.getId()).willReturn("letter-id");
    given(scheduled.getStatus()).willReturn("scheduled");
    given(emailService.send(any(Person.class), any(), any(), any(Instant.class)))
        .willReturn(Optional.of(scheduled));
    given(emailService.cancelScheduledEmail("letter-id"))
        .willReturn(Optional.of(new MandrillScheduledMessageInfo()));
    saveUnitOwner(REGISTRY_ONLY, "registry.only@example.com", "EST", "LXK75");
    saveOwnPayment(REGISTRY_ONLY, LocalDate.now().minusDays(1), new BigDecimal("100.00"));
    job.run();
  }

  private static User registryOnlyAccount() {
    return User.builder()
        .firstName("Registry")
        .lastName("Person")
        .personalCode(REGISTRY_ONLY)
        .active(true)
        .build();
  }

  @Test
  void asksARegistryOnlyPayerWithNoSecondPillarOnlyToLogInInTheArrivedEmail() {
    saveUnitOwner(REGISTRY_ONLY, builder -> builder.email("no.second.pillar@example.com"));
    saveOwnPayment(REGISTRY_ONLY, LocalDate.now().minusDays(1), new BigDecimal("100.00"));

    job.run();

    verify(emailService, times(1))
        .newMandrillMessage(
            eq("no.second.pillar@example.com"),
            eq("third_pillar_payment_arrived_et"),
            argThat(
                mergeVars ->
                    !mergeVars.containsKey("suggestSecondPillar")
                        && !mergeVars.containsKey("suggestSecondPillarStart")),
            eq(java.util.List.of("third_pillar_payment_arrived", "nudge_log_in")));
    assertThat(arrivedNudges()).containsExactly("nudge_log_in");
  }

  @Test
  void doesNotScheduleTheSecondPillarLetterForARegistryOnlyPayerWithNoSecondPillar() {
    saveUnitOwner(REGISTRY_ONLY, builder -> builder.email("no.second.pillar@example.com"));
    saveOwnPayment(REGISTRY_ONLY, LocalDate.now().minusDays(1), new BigDecimal("100.00"));

    job.run();

    verify(emailService, times(1))
        .newMandrillMessage(
            eq("no.second.pillar@example.com"),
            eq("third_pillar_payment_arrived_et"),
            any(),
            any());
    verify(emailService, never()).send(any(Person.class), any(), any(), any(Instant.class));
    assertThat(letterNudges()).isEmpty();
  }

  @Test
  void doesNotScheduleTheSecondPillarLetterAgainForSomeoneWhoAlreadyHasOne() {
    given(nudgeDecisionService.decideForRegistryOnly(any(Person.class), any(NudgeContext.class)))
        .willReturn(NudgeDecision.secondPillarTransfer(null));
    emailPersistenceService.save(
        registryPerson(REGISTRY_ONLY), THIRD_PILLAR_SUGGEST_SECOND, EmailStatus.SCHEDULED);
    saveUnitOwner(REGISTRY_ONLY, "registry.only@example.com", "EST", "LXK75");
    saveOwnPayment(REGISTRY_ONLY, LocalDate.now().minusDays(1), new BigDecimal("100.00"));

    job.run();

    verify(emailService, never()).send(any(Person.class), any(), any(), any(Instant.class));
  }

  @Test
  void leavesTheSecondPillarLetterToTheMandateFlowForAnAccountHolder() {
    saveUser(ACCOUNT_HOLDER, "account.holder@example.com");
    saveOwnPayment(ACCOUNT_HOLDER, LocalDate.now().minusDays(1), new BigDecimal("300.00"));

    job.run();

    verify(nudgeDecisionService, never()).decideForRegistryOnly(any(), any());
    verify(emailService, never()).send(any(Person.class), any(), any(), any(Instant.class));
  }

  @Test
  void fallsBackToTheRegistryEmailWhenTheAccountEmailIsBlank() {
    userRepository.save(
        User.builder()
            .personalCode(ACCOUNT_HOLDER)
            .email("")
            .firstName("First")
            .lastName("Last")
            .createdDate(Instant.now())
            .updatedDate(Instant.now())
            .build());
    saveUnitOwner(ACCOUNT_HOLDER, "registry.fallback@example.com", "EST", "LXK75");
    saveOwnPayment(ACCOUNT_HOLDER, LocalDate.now().minusDays(1), new BigDecimal("100.00"));

    job.run();

    verify(emailService, times(1))
        .newMandrillMessage(
            eq("registry.fallback@example.com"),
            eq("third_pillar_payment_arrived_et"),
            any(),
            any());
  }

  @Test
  void skipsWithoutClaimingWhenTheRecipientHasNoName() {
    unitOwnerRepository.save(
        UnitOwner.builder()
            .personalId(REGISTRY_ONLY)
            .snapshotDate(LocalDate.now())
            .dateCreated(java.time.LocalDateTime.now())
            .email("nameless@example.com")
            .languagePreference("EST")
            .build());
    saveOwnPayment(REGISTRY_ONLY, LocalDate.now().minusDays(1), new BigDecimal("100.00"));

    job.run();

    verify(emailService, never()).sendFromBackgroundJob(any(Person.class), any(), any());
    assertThat(claimCount()).isZero();
  }

  @Test
  void skipsWithoutClaimingWhenTheRecipientNameIsBlank() {
    unitOwnerRepository.save(
        UnitOwner.builder()
            .personalId(REGISTRY_ONLY)
            .snapshotDate(LocalDate.now())
            .dateCreated(java.time.LocalDateTime.now())
            .firstName("")
            .lastName("")
            .email("blank.name@example.com")
            .languagePreference("EST")
            .build());
    saveOwnPayment(REGISTRY_ONLY, LocalDate.now().minusDays(1), new BigDecimal("100.00"));

    job.run();

    verify(emailService, never()).sendFromBackgroundJob(any(Person.class), any(), any());
    assertThat(claimCount()).isZero();
  }

  @Test
  void rejectsASecondClaimForTheSamePerson() {
    assertThat(claims.claim(ACCOUNT_HOLDER)).isTrue();
    assertThat(claims.claim(ACCOUNT_HOLDER)).isFalse();
  }

  @Test
  void doesNotSendWhenTheClaimIsAlreadyTaken() {
    claims.claim(REGISTRY_ONLY);

    boolean sent =
        paymentArrivedEmailService.send(
            new FirstThirdPillarPayment(
                REGISTRY_ONLY,
                "First",
                "Last",
                "already.claimed@example.com",
                "EST",
                new BigDecimal("100.00"),
                LocalDate.now().minusDays(1),
                false));

    assertThat(sent).isFalse();
    verify(emailService, never()).sendFromBackgroundJob(any(Person.class), any(), any());
  }

  @Test
  void keepsTheClaimAndSendsNothingLaterWhenMandrillFails() {
    saveUser(ACCOUNT_HOLDER, "account.holder@example.com");
    saveOwnPayment(ACCOUNT_HOLDER, LocalDate.now().minusDays(1), new BigDecimal("300.00"));
    given(emailService.sendFromBackgroundJob(any(Person.class), any(), any()))
        .willReturn(Optional.empty());

    job.run();
    job.run();

    verify(emailService, times(1)).sendFromBackgroundJob(any(Person.class), any(), any());
    assertThat(claimCount()).isEqualTo(1);
    assertThat(sentEmailCount()).isZero();
  }

  @Test
  void skipsAnUnderagePayerWithoutClaiming() {
    saveUser(UNDERAGE, "child@example.com");
    saveOwnPayment(UNDERAGE, LocalDate.now().minusDays(1), new BigDecimal("50.00"));

    job.run();

    verifyNoInteractions(emailService);
    assertThat(claimCount()).isZero();
  }

  @Test
  void skipsADeceasedRegistryPersonWithoutClaiming() {
    saveUnitOwner(
        DECEASED,
        builder -> builder.email("estate@example.com").deathDate(LocalDate.now().minusMonths(1)));
    saveOwnPayment(DECEASED, LocalDate.now().minusDays(1), new BigDecimal("100.00"));

    job.run();

    verifyNoInteractions(emailService);
    assertThat(claimCount()).isZero();
  }

  private void saveOwnPayment(String personalCode, LocalDate date, BigDecimal amount) {
    transactionRepository.save(
        exampleTransactionBuilder()
            .personalId(personalCode)
            .reportingDate(date)
            .transactionSource(OWN_MONEY_SOURCE)
            .transactionValue(amount)
            .build());
  }

  private User saveUser(String personalCode, String email) {
    return userRepository.save(
        User.builder()
            .personalCode(personalCode)
            .email(email)
            .firstName("First")
            .lastName("Last")
            .createdDate(Instant.now())
            .updatedDate(Instant.now())
            .build());
  }

  private void saveUnitOwner(String personalCode, String email, String language, String p2Choice) {
    saveUnitOwner(
        personalCode,
        builder -> builder.email(email).languagePreference(language).p2choice(p2Choice));
  }

  private void saveUnitOwner(
      String personalCode,
      java.util.function.UnaryOperator<UnitOwner.UnitOwnerBuilder> customizer) {
    unitOwnerRepository.save(
        customizer
            .apply(
                UnitOwner.builder()
                    .personalId(personalCode)
                    .snapshotDate(LocalDate.now())
                    .dateCreated(java.time.LocalDateTime.now())
                    .firstName("Registry")
                    .lastName("Person"))
            .build());
  }

  private static Person registryPerson(String personalCode) {
    return ee.tuleva.onboarding.auth.principal.PersonImpl.builder()
        .personalCode(personalCode)
        .firstName("Registry")
        .lastName("Person")
        .build();
  }

  private java.util.List<String> letterNudges() {
    return jdbcClient
        .sql("SELECT nudge FROM email WHERE type = :type")
        .param("type", THIRD_PILLAR_SUGGEST_SECOND.name())
        .query(String.class)
        .list();
  }

  private java.util.List<String> letterStatuses() {
    return jdbcClient
        .sql("SELECT status FROM email WHERE type = :type")
        .param("type", THIRD_PILLAR_SUGGEST_SECOND.name())
        .query(String.class)
        .list();
  }

  private java.util.List<String> arrivedNudges() {
    return jdbcClient
        .sql("SELECT nudge FROM email WHERE type = :type")
        .param("type", THIRD_PILLAR_PAYMENT_ARRIVED.name())
        .query(String.class)
        .list();
  }

  private int sentEmailCount() {
    return jdbcClient
        .sql("SELECT COUNT(*) FROM email WHERE type = :type")
        .param("type", THIRD_PILLAR_PAYMENT_ARRIVED.name())
        .query(Integer.class)
        .single();
  }

  private int claimCount() {
    return jdbcClient
        .sql("SELECT COUNT(*) FROM third_pillar_payment_arrived_claim")
        .query(Integer.class)
        .single();
  }
}
