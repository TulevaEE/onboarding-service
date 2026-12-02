package ee.tuleva.onboarding.mandate.processor;

import static ee.tuleva.onboarding.applicationtype.ApplicationType.CANCELLATION;
import static ee.tuleva.onboarding.applicationtype.ApplicationType.PAYMENT_RATE;
import static ee.tuleva.onboarding.applicationtype.ApplicationType.REJOIN;
import static ee.tuleva.onboarding.applicationtype.ApplicationType.SELECTION;
import static ee.tuleva.onboarding.applicationtype.ApplicationType.TRANSFER;
import static ee.tuleva.onboarding.auth.UserFixture.sampleUserNonMember;
import static ee.tuleva.onboarding.mandate.MandateFixture.emptyMandate;
import static ee.tuleva.onboarding.mandate.MandateFixture.sampleTransferCancellationMandate;
import static ee.tuleva.onboarding.mandate.batch.MandateBatchStatus.SIGNED;
import static ee.tuleva.onboarding.mandate.details.PaymentRateChangeMandateDetails.PaymentRate.SIX;
import static ee.tuleva.onboarding.notification.OperationsNotificationService.Channel.WITHDRAWALS;
import static ee.tuleva.onboarding.notification.OperationsNotificationService.Severity.ERROR;
import static java.time.ZoneOffset.UTC;
import static java.time.temporal.ChronoUnit.DAYS;
import static java.time.temporal.ChronoUnit.MINUTES;
import static java.util.stream.Collectors.joining;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

import ee.tuleva.onboarding.applicationtype.ApplicationType;
import ee.tuleva.onboarding.deadline.MandateDeadlinesService;
import ee.tuleva.onboarding.deadline.PublicHolidays;
import ee.tuleva.onboarding.mandate.Mandate;
import ee.tuleva.onboarding.mandate.MandateGateway;
import ee.tuleva.onboarding.mandate.MandateRepository;
import ee.tuleva.onboarding.mandate.batch.MandateBatch;
import ee.tuleva.onboarding.mandate.details.MandateDetails;
import ee.tuleva.onboarding.mandate.details.PaymentRateChangeMandateDetails;
import ee.tuleva.onboarding.mandate.details.RejoinMandateDetails;
import ee.tuleva.onboarding.mandate.details.SelectionMandateDetails;
import ee.tuleva.onboarding.notification.OperationsNotificationService;
import ee.tuleva.onboarding.user.User;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.util.List;
import java.util.stream.IntStream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.boot.jpa.test.autoconfigure.TestEntityManager;

@DataJpaTest
class UnsentMandateAlertJobIT {

  private static final Instant NOW = Instant.parse("2026-12-02T07:00:00Z");
  private static final Instant YESTERDAY = NOW.minus(1, DAYS);
  private static final Instant LAST_HOUR_BEFORE_THE_DEADLINE =
      Instant.parse("2026-11-30T21:30:00Z");
  private static final Instant FIRST_HOUR_AFTER_THE_DEADLINE =
      Instant.parse("2026-11-30T22:30:00Z");

  @Autowired private TestEntityManager entityManager;
  @Autowired private MandateProcessRepository mandateProcessRepository;
  @Autowired private MandateRepository mandateRepository;

  private final OperationsNotificationService notificationService =
      mock(OperationsNotificationService.class);

  private UnsentMandateAlertJob job;
  private User user;

  @BeforeEach
  void setUp() {
    job =
        new UnsentMandateAlertJob(
            mandateProcessRepository,
            mandateRepository,
            new MandateProcessorService(
                mandateProcessRepository,
                mock(MandateProcessErrorResolver.class),
                mock(MandateGateway.class),
                mandateRepository),
            new MandateDeadlinesService(
                Clock.fixed(NOW, ZoneId.of("Europe/Tallinn")), new PublicHolidays()),
            notificationService,
            Clock.fixed(NOW, UTC));
    user = entityManager.persist(sampleUserNonMember().id(null).build());
  }

  @Test
  void aSignedMandateWithNoProcessFiresAsNotSent() {
    var mandate = signed(rateChange(), YESTERDAY);

    job.alertUnsentMandates();

    verifyAlert("mandateId=%d, type=PAYMENT_RATE_CHANGE, state=NOT_SENT, createdDate=%s", mandate);
  }

  @Test
  void aSignedBatchMandateWithNoProcessFiresAsNotSent() {
    var mandate = signedInBatch(new RejoinMandateDetails(), YESTERDAY);

    job.alertUnsentMandates();

    verifyAlert("mandateId=%d, type=REJOIN, state=NOT_SENT, createdDate=%s", mandate);
  }

  @Test
  void aProcessWithNoResultFiresAsOutcomeUnknown() {
    var mandate = signed(rateChange(), YESTERDAY);
    withoutResult(mandate, PAYMENT_RATE);

    job.alertUnsentMandates();

    verifyAlert(
        "mandateId=%d, type=PAYMENT_RATE_CHANGE, state=OUTCOME_UNKNOWN, createdDate=%s", mandate);
  }

  @Test
  void oneOfSeveralProcessesWithNoResultFiresAsOutcomeUnknown() {
    var mandate = signedLegacy(YESTERDAY);
    accepted(mandate, TRANSFER);
    withoutResult(mandate, TRANSFER);

    job.alertUnsentMandates();

    verifyAlert("mandateId=%d, type=UNKNOWN, state=OUTCOME_UNKNOWN, createdDate=%s", mandate);
  }

  @Test
  void aMandateClosedBeforeItWasSentFiresAsNotSent() {
    var mandate = signedLegacy(YESTERDAY);
    closedWithoutSending(mandate, TRANSFER);

    job.alertUnsentMandates();

    verifyAlert("mandateId=%d, type=UNKNOWN, state=NOT_SENT, createdDate=%s", mandate);
  }

  @Test
  void aMandateSignedRightBeforeTheRunIsStillReportedThreeDaysLater() {
    var mandate = signed(rateChange(), NOW.minus(3, DAYS).minus(30, MINUTES));

    job.alertUnsentMandates();

    verifyAlert("mandateId=%d, type=PAYMENT_RATE_CHANGE, state=NOT_SENT, createdDate=%s", mandate);
  }

  @Test
  void anOutageCountsEveryMandateAndListsTheFirstFifty() {
    var mandates =
        IntStream.range(0, 51)
            .mapToObj(second -> signed(rateChange(), YESTERDAY.plusSeconds(second)))
            .toList();

    job.alertUnsentMandates();

    verify(notificationService)
        .sendMessage(
            "Signed mandates without a result from Pensionikeskus: count=51\n"
                + mandates.stream()
                    .limit(50)
                    .map(
                        mandate ->
                            "mandateId=%d, type=PAYMENT_RATE_CHANGE, state=NOT_SENT, createdDate=%s"
                                .formatted(mandate.getId(), mandate.getCreatedDate()))
                    .collect(joining("\n")),
            WITHDRAWALS,
            ERROR);
  }

  @Test
  void acceptedAndRejectedMandatesStayQuiet() {
    accepted(signed(rateChange(), YESTERDAY), PAYMENT_RATE);
    rejected(signed(rateChange(), YESTERDAY), PAYMENT_RATE);

    job.alertUnsentMandates();

    verifyNoInteractions(notificationService);
  }

  @Test
  void aMandateThatWasNeverSignedStaysQuiet() {
    persist(mandateWith(rateChange()), YESTERDAY);

    job.alertUnsentMandates();

    verifyNoInteractions(notificationService);
  }

  @Test
  void aMandateStillBeingProcessedStaysQuiet() {
    signed(rateChange(), NOW.minus(30, MINUTES));

    job.alertUnsentMandates();

    verifyNoInteractions(notificationService);
  }

  @Test
  void theAlertClearsOnceTheMandateLeavesTheReportWindow() {
    signed(rateChange(), NOW.minus(3, DAYS).minus(61, MINUTES));

    job.alertUnsentMandates();

    verifyNoInteractions(notificationService);
  }

  @Test
  void aLaterAcceptedApplicationOfTheSameTypeClearsTheAlert() {
    signed(rateChange(), YESTERDAY);
    accepted(signed(rateChange(), YESTERDAY.plus(5, MINUTES)), PAYMENT_RATE);

    job.alertUnsentMandates();

    verifyNoInteractions(notificationService);
  }

  @Test
  void aLaterAcceptedFundSelectionClearsTheAlertWheneverItIsSigned() {
    signed(fundSelection(), LAST_HOUR_BEFORE_THE_DEADLINE);
    accepted(signed(fundSelection(), FIRST_HOUR_AFTER_THE_DEADLINE), SELECTION);

    job.alertUnsentMandates();

    verifyNoInteractions(notificationService);
  }

  @Test
  void aRateChangeAcceptedAfterTheDeadlineDoesNotClearTheAlertOfOneSignedBeforeIt() {
    var mandate = signed(rateChange(), LAST_HOUR_BEFORE_THE_DEADLINE);
    accepted(signed(rateChange(), FIRST_HOUR_AFTER_THE_DEADLINE), PAYMENT_RATE);

    job.alertUnsentMandates();

    verifyAlert("mandateId=%d, type=PAYMENT_RATE_CHANGE, state=NOT_SENT, createdDate=%s", mandate);
  }

  @Test
  void aRejoinAcceptedAfterTheDeadlineDoesNotClearTheAlertOfOneSignedBeforeIt() {
    var mandate = signed(new RejoinMandateDetails(), LAST_HOUR_BEFORE_THE_DEADLINE);
    accepted(signed(new RejoinMandateDetails(), FIRST_HOUR_AFTER_THE_DEADLINE), REJOIN);

    job.alertUnsentMandates();

    verifyAlert("mandateId=%d, type=REJOIN, state=NOT_SENT, createdDate=%s", mandate);
  }

  @Test
  void aLaterAcceptedApplicationOfAnotherTypeDoesNotClearTheAlert() {
    var mandate = signed(new RejoinMandateDetails(), YESTERDAY);
    accepted(signed(rateChange(), YESTERDAY.plus(5, MINUTES)), PAYMENT_RATE);

    job.alertUnsentMandates();

    verifyAlert("mandateId=%d, type=REJOIN, state=NOT_SENT, createdDate=%s", mandate);
  }

  @Test
  void aLaterApplicationThatWasRejectedDoesNotClearTheAlert() {
    var mandate = signed(rateChange(), YESTERDAY);
    rejected(signed(rateChange(), YESTERDAY.plus(5, MINUTES)), PAYMENT_RATE);

    job.alertUnsentMandates();

    verifyAlert("mandateId=%d, type=PAYMENT_RATE_CHANGE, state=NOT_SENT, createdDate=%s", mandate);
  }

  @Test
  void aLaterTransferDoesNotClearTheAlertBecauseItCanBeForOtherUnits() {
    var mandate = signedLegacy(YESTERDAY);
    accepted(signedLegacy(YESTERDAY.plus(5, MINUTES)), TRANSFER);

    job.alertUnsentMandates();

    verifyAlert("mandateId=%d, type=UNKNOWN, state=NOT_SENT, createdDate=%s", mandate);
  }

  @Test
  void aLaterTransferCancellationDoesNotClearTheAlertBecauseItCanBeForAnotherTransfer() {
    var cancellation = sampleTransferCancellationMandate().getDetails();
    var mandate = signed(cancellation, YESTERDAY);
    accepted(signed(cancellation, YESTERDAY.plus(5, MINUTES)), CANCELLATION);

    job.alertUnsentMandates();

    verifyAlert(
        "mandateId=%d, type=TRANSFER_CANCELLATION, state=NOT_SENT, createdDate=%s", mandate);
  }

  private static MandateDetails fundSelection() {
    return new SelectionMandateDetails("EE3600109435");
  }

  private void verifyAlert(String line, Mandate mandate) {
    verify(notificationService)
        .sendMessage(
            "Signed mandates without a result from Pensionikeskus: count=1\n"
                + line.formatted(mandate.getId(), mandate.getCreatedDate()),
            WITHDRAWALS,
            ERROR);
  }

  private Mandate signed(MandateDetails details, Instant createdDate) {
    return persistSigned(mandateWith(details), createdDate);
  }

  private Mandate signedLegacy(Instant createdDate) {
    return persistSigned(emptyMandate().user(user).build(), createdDate);
  }

  private Mandate persistSigned(Mandate mandate, Instant createdDate) {
    mandate.setMandate("signed file".getBytes());
    return persist(mandate, createdDate);
  }

  private Mandate signedInBatch(MandateDetails details, Instant createdDate) {
    var mandate = persist(mandateWith(details), createdDate);
    var batch = MandateBatch.builder().status(SIGNED).mandates(List.of(mandate)).build();
    batch.setFile("signed file".getBytes());
    entityManager.persist(batch);
    mandate.setMandateBatch(batch);
    entityManager.flush();
    return mandate;
  }

  private Mandate mandateWith(MandateDetails details) {
    return emptyMandate().user(user).details(details).build();
  }

  private Mandate persist(Mandate mandate, Instant createdDate) {
    entityManager.persist(mandate);
    mandate.setCreatedDate(createdDate);
    entityManager.flush();
    return mandate;
  }

  private void accepted(Mandate mandate, ApplicationType type) {
    var process = processOf(mandate, type);
    process.setSuccessful(true);
    entityManager.persistAndFlush(process);
  }

  private void rejected(Mandate mandate, ApplicationType type) {
    var process = processOf(mandate, type);
    process.setSuccessful(false);
    process.setErrorCode(41375);
    entityManager.persistAndFlush(process);
  }

  private void closedWithoutSending(Mandate mandate, ApplicationType type) {
    var process = processOf(mandate, type);
    process.setSuccessful(false);
    entityManager.persistAndFlush(process);
  }

  private void withoutResult(Mandate mandate, ApplicationType type) {
    entityManager.persistAndFlush(processOf(mandate, type));
  }

  private static MandateProcess processOf(Mandate mandate, ApplicationType type) {
    return MandateProcess.builder()
        .mandate(mandate)
        .processId("process" + System.nanoTime())
        .type(type)
        .build();
  }

  private static PaymentRateChangeMandateDetails rateChange() {
    return new PaymentRateChangeMandateDetails(SIX);
  }
}
