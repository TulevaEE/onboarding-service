package ee.tuleva.onboarding.savings.fund;

import static ee.tuleva.onboarding.aml.OnboardingReview.Outcome.COMPLETE;
import static ee.tuleva.onboarding.aml.OnboardingReview.Outcome.REJECT;
import static ee.tuleva.onboarding.auth.UserFixture.sampleUserNonMember;
import static ee.tuleva.onboarding.event.TrackableEventType.SAVINGS_FUND_ONBOARDING_STATUS_CHANGE;
import static ee.tuleva.onboarding.kyc.KycCheck.RiskLevel.*;
import static ee.tuleva.onboarding.kyc.KycSurveyPurpose.IDENTITY_ONLY;
import static ee.tuleva.onboarding.kyc.KycSurveyPurpose.PERSONAL_ONBOARDING;
import static ee.tuleva.onboarding.party.PartyId.Type.PERSON;
import static ee.tuleva.onboarding.savings.SavingsFundOnboardingStatus.*;
import static ee.tuleva.onboarding.savings.fund.OnboardingStatusChangeReason.*;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

import ee.tuleva.onboarding.config.SharedIntegrationContext;
import ee.tuleva.onboarding.event.TrackableEvent;
import ee.tuleva.onboarding.kyc.KycCheck;
import ee.tuleva.onboarding.kyc.KycCheckPerformedEvent;
import ee.tuleva.onboarding.savings.SavingsFundOnboardingService;
import ee.tuleva.onboarding.savings.fund.OnboardingStatusChanges.Change;
import ee.tuleva.onboarding.user.User;
import ee.tuleva.onboarding.user.UserRepository;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.event.ApplicationEvents;
import org.springframework.test.context.event.RecordApplicationEvents;
import org.springframework.transaction.annotation.Transactional;

@SpringBootTest
@SharedIntegrationContext
@Transactional
@RecordApplicationEvents
class SavingsFundOnboardingIntegrationTest {

  @Autowired private ApplicationEventPublisher eventPublisher;
  @Autowired private SavingsFundOnboardingRepository repository;
  @Autowired private UserRepository userRepository;
  @Autowired private ApplicationEvents applicationEvents;
  @Autowired private SavingsFundOnboardingService savingsFundOnboardingService;
  @Autowired private JdbcClient jdbcClient;

  private User user;

  @BeforeEach
  void setUp() {
    user = userRepository.save(sampleUserNonMember().personalCode("39802077017").id(null).build());
  }

  @Test
  void onKycCheckPerformed_mapsNoneRiskToCompleted() {
    var event =
        new KycCheckPerformedEvent(
            this, user.getPersonalCode(), new KycCheck(NONE, Map.of()), PERSONAL_ONBOARDING);

    eventPublisher.publishEvent(event);

    assertThat(repository.findStatus(user.getPersonalCode(), PERSON)).contains(COMPLETED);
  }

  @Test
  void onKycCheckPerformed_mapsLowRiskToCompleted() {
    var event =
        new KycCheckPerformedEvent(
            this, user.getPersonalCode(), new KycCheck(LOW, Map.of()), PERSONAL_ONBOARDING);

    eventPublisher.publishEvent(event);

    assertThat(repository.findStatus(user.getPersonalCode(), PERSON)).contains(COMPLETED);
  }

  @Test
  void onKycCheckPerformed_completesAMediumRiskOnboarding() {
    repository.saveOnboardingStatus(user.getPersonalCode(), PERSON, PENDING, KYC_CHECK);
    var event =
        new KycCheckPerformedEvent(
            this, user.getPersonalCode(), new KycCheck(MEDIUM, Map.of()), PERSONAL_ONBOARDING);

    eventPublisher.publishEvent(event);

    assertThat(repository.findStatus(user.getPersonalCode(), PERSON)).contains(COMPLETED);
    assertThat(applicationEvents.stream(SavingsFundOnboardingCompletedEvent.class)).hasSize(1);
  }

  @Test
  void onKycCheckPerformed_holdsAHighRiskOnboardingForReviewInsteadOfRejectingIt() {
    repository.saveOnboardingStatus(user.getPersonalCode(), PERSON, PENDING, KYC_CHECK);
    var event =
        new KycCheckPerformedEvent(
            this, user.getPersonalCode(), new KycCheck(HIGH, Map.of()), PERSONAL_ONBOARDING);

    eventPublisher.publishEvent(event);

    assertThat(repository.findStatus(user.getPersonalCode(), PERSON)).contains(ON_HOLD);
    assertThat(applicationEvents.stream(SavingsFundOnboardingCompletedEvent.class)).isEmpty();
    assertThat(applicationEvents.stream(TrackableEvent.class))
        .extracting(TrackableEvent::getData)
        .containsExactly(Map.of("oldStatus", PENDING, "newStatus", ON_HOLD));
  }

  @Test
  void onKycCheckPerformed_keepsAHeldOnboardingHeldWhenTheRepeatedSurveyComesOutLowRisk() {
    repository.saveOnboardingStatus(user.getPersonalCode(), PERSON, ON_HOLD, KYC_CHECK);
    var event =
        new KycCheckPerformedEvent(
            this, user.getPersonalCode(), new KycCheck(LOW, Map.of()), PERSONAL_ONBOARDING);

    eventPublisher.publishEvent(event);

    assertThat(repository.findStatus(user.getPersonalCode(), PERSON)).contains(ON_HOLD);
    assertThat(applicationEvents.stream(SavingsFundOnboardingCompletedEvent.class)).isEmpty();
    assertThat(applicationEvents.stream(TrackableEvent.class)).isEmpty();
  }

  @Test
  void keepsWhatChangedTheStatusOfAnOnboardingHeldByItsKycCheckAndCompletedByTheReview() {
    eventPublisher.publishEvent(
        new KycCheckPerformedEvent(
            this, user.getPersonalCode(), new KycCheck(HIGH, Map.of()), PERSONAL_ONBOARDING));

    savingsFundOnboardingService.applyReview(user, COMPLETE);

    assertThat(new OnboardingStatusChanges(jdbcClient).of(user.getPersonalCode(), PERSON))
        .extracting(Change::oldStatus, Change::newStatus, Change::reason)
        .containsExactly(
            tuple(null, ON_HOLD, KYC_CHECK), tuple(ON_HOLD, COMPLETED, AML_SERVICE_REVIEW));
  }

  @Test
  void applyReview_completesAHeldOnboardingTheReviewerLetThrough() {
    repository.saveOnboardingStatus(user.getPersonalCode(), PERSON, ON_HOLD, KYC_CHECK);

    savingsFundOnboardingService.applyReview(user, COMPLETE);

    assertThat(repository.findStatus(user.getPersonalCode(), PERSON)).contains(COMPLETED);
    assertThat(applicationEvents.stream(SavingsFundOnboardingCompletedEvent.class)).hasSize(1);
  }

  @Test
  void applyReview_rejectsAHeldOnboardingTheReviewerRefusedAndKeepsItRejected() {
    repository.saveOnboardingStatus(user.getPersonalCode(), PERSON, ON_HOLD, KYC_CHECK);

    savingsFundOnboardingService.applyReview(user, REJECT);
    savingsFundOnboardingService.applyReview(user, REJECT);

    assertThat(repository.findStatus(user.getPersonalCode(), PERSON)).contains(REJECTED);
    assertThat(applicationEvents.stream(SavingsFundOnboardingCompletedEvent.class)).isEmpty();
    assertThat(applicationEvents.stream(TrackableEvent.class))
        .extracting(TrackableEvent::getData)
        .containsExactly(Map.of("oldStatus", ON_HOLD, "newStatus", REJECTED));
  }

  @Test
  void applyReview_leavesAnOnboardingWithoutAKycResultPending() {
    repository.saveOnboardingStatus(user.getPersonalCode(), PERSON, PENDING, KYC_CHECK);

    savingsFundOnboardingService.applyReview(user, COMPLETE);

    assertThat(repository.findStatus(user.getPersonalCode(), PERSON)).contains(PENDING);
    assertThat(applicationEvents.stream(SavingsFundOnboardingCompletedEvent.class)).isEmpty();
  }

  @Test
  void onKycCheckPerformed_doesNotUpdateIfAlreadyCompleted() {
    repository.saveOnboardingStatus(user.getPersonalCode(), PERSON, COMPLETED, KYC_CHECK);
    var event =
        new KycCheckPerformedEvent(
            this, user.getPersonalCode(), new KycCheck(HIGH, Map.of()), PERSONAL_ONBOARDING);

    eventPublisher.publishEvent(event);

    assertThat(repository.findStatus(user.getPersonalCode(), PERSON)).contains(COMPLETED);
  }

  @Test
  void onKycCheckPerformed_keepsRejectedWhenTheRepeatedSurveyComesOutLowRisk() {
    repository.saveOnboardingStatus(user.getPersonalCode(), PERSON, REJECTED, KYC_CHECK);
    var event =
        new KycCheckPerformedEvent(
            this, user.getPersonalCode(), new KycCheck(LOW, Map.of()), PERSONAL_ONBOARDING);

    eventPublisher.publishEvent(event);

    assertThat(repository.findStatus(user.getPersonalCode(), PERSON)).contains(REJECTED);
    assertThat(applicationEvents.stream(SavingsFundOnboardingCompletedEvent.class)).isEmpty();
    assertThat(applicationEvents.stream(TrackableEvent.class)).isEmpty();
  }

  @Test
  void onKycCheckPerformed_createsRecordWhenNoneExists() {
    assertThat(repository.findStatus(user.getPersonalCode(), PERSON)).isEqualTo(Optional.empty());

    var event =
        new KycCheckPerformedEvent(
            this, user.getPersonalCode(), new KycCheck(LOW, Map.of()), PERSONAL_ONBOARDING);

    eventPublisher.publishEvent(event);

    assertThat(repository.findStatus(user.getPersonalCode(), PERSON)).contains(COMPLETED);
  }

  @Test
  void onKycCheckPerformed_identityOnly_createsNoRecord() {
    var event =
        new KycCheckPerformedEvent(
            this, user.getPersonalCode(), new KycCheck(LOW, Map.of()), IDENTITY_ONLY);

    eventPublisher.publishEvent(event);

    assertThat(repository.findStatus(user.getPersonalCode(), PERSON)).isEmpty();
    assertThat(applicationEvents.stream(TrackableEvent.class)).isEmpty();
  }

  @Test
  void onKycCheckPerformed_identityOnly_leavesExistingPendingUnchanged() {
    repository.saveOnboardingStatus(user.getPersonalCode(), PERSON, PENDING, KYC_CHECK);
    var event =
        new KycCheckPerformedEvent(
            this, user.getPersonalCode(), new KycCheck(LOW, Map.of()), IDENTITY_ONLY);

    eventPublisher.publishEvent(event);

    assertThat(repository.findStatus(user.getPersonalCode(), PERSON)).contains(PENDING);
  }

  @Test
  void onKycCheckPerformed_identityOnly_leavesExistingRejectedUnchanged() {
    repository.saveOnboardingStatus(user.getPersonalCode(), PERSON, REJECTED, KYC_CHECK);
    var event =
        new KycCheckPerformedEvent(
            this, user.getPersonalCode(), new KycCheck(LOW, Map.of()), IDENTITY_ONLY);

    eventPublisher.publishEvent(event);

    assertThat(repository.findStatus(user.getPersonalCode(), PERSON)).contains(REJECTED);
  }

  @Test
  void onKycCheckPerformed_identityOnly_leavesExistingCompletedUnchanged() {
    repository.saveOnboardingStatus(user.getPersonalCode(), PERSON, COMPLETED, KYC_CHECK);
    var event =
        new KycCheckPerformedEvent(
            this, user.getPersonalCode(), new KycCheck(HIGH, Map.of()), IDENTITY_ONLY);

    eventPublisher.publishEvent(event);

    assertThat(repository.findStatus(user.getPersonalCode(), PERSON)).contains(COMPLETED);
  }

  @Test
  void onKycCheckPerformed_publishesTrackableEventOnStatusChange() {
    var event =
        new KycCheckPerformedEvent(
            this, user.getPersonalCode(), new KycCheck(LOW, Map.of()), PERSONAL_ONBOARDING);

    eventPublisher.publishEvent(event);

    var trackableEvents = applicationEvents.stream(TrackableEvent.class).toList();
    assertThat(trackableEvents).hasSize(1);

    var trackableEvent = trackableEvents.getFirst();
    assertThat(trackableEvent.getType()).isEqualTo(SAVINGS_FUND_ONBOARDING_STATUS_CHANGE);
    assertThat(trackableEvent.getPerson().getPersonalCode()).isEqualTo(user.getPersonalCode());
    assertThat(trackableEvent.getData()).isEqualTo(Map.of("newStatus", COMPLETED));
  }
}
