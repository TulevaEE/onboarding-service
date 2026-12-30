package ee.tuleva.onboarding.savings.fund.redemption;

import static ee.tuleva.onboarding.aml.ScreeningOutcome.CLEAR;
import static ee.tuleva.onboarding.aml.ScreeningOutcome.PEP_HIT;
import static ee.tuleva.onboarding.aml.ScreeningOutcome.SANCTION_HIT;
import static ee.tuleva.onboarding.aml.ScreeningOutcome.UNAVAILABLE;
import static ee.tuleva.onboarding.auth.UserFixture.sampleUser;
import static ee.tuleva.onboarding.kyb.KybCheckType.COMPANY_ACTIVE;
import static ee.tuleva.onboarding.kyb.KybCheckType.COMPANY_SANCTION;
import static ee.tuleva.onboarding.party.PartyId.Type.LEGAL_ENTITY;
import static ee.tuleva.onboarding.party.PartyId.Type.PERSON;
import static ee.tuleva.onboarding.savings.fund.redemption.RedemptionHoldReason.ACCOUNT_TAKEOVER_SIGNALS;
import static ee.tuleva.onboarding.savings.fund.redemption.RedemptionHoldReason.HIGH_RISK;
import static ee.tuleva.onboarding.savings.fund.redemption.RedemptionHoldReason.KYB_SCREENING_FAILED;
import static ee.tuleva.onboarding.savings.fund.redemption.RedemptionHoldReason.ONBOARDING_INCOMPLETE;
import static ee.tuleva.onboarding.savings.fund.redemption.RedemptionHoldReason.PEP;
import static ee.tuleva.onboarding.savings.fund.redemption.RedemptionHoldReason.REQUEST_FROM_ANOTHER_COUNTRY;
import static ee.tuleva.onboarding.savings.fund.redemption.RedemptionHoldReason.RISK_LEVEL_UNAVAILABLE;
import static ee.tuleva.onboarding.savings.fund.redemption.RedemptionHoldReason.SCREENING_UNAVAILABLE;
import static ee.tuleva.onboarding.savings.fund.redemption.RedemptionRequest.Status.RESERVED;
import static ee.tuleva.onboarding.savings.fund.redemption.RedemptionRequest.Status.VERIFIED;
import static ee.tuleva.onboarding.savings.fund.redemption.RedemptionRequestFixture.redemptionRequestFixture;
import static ee.tuleva.onboarding.savings.fund.redemption.RedemptionVerdict.TakeoverSignal.CONTACT_CHANGED;
import static ee.tuleva.onboarding.savings.fund.redemption.RedemptionVerdict.TakeoverSignal.LARGE_PAYOUT;
import static ee.tuleva.onboarding.savings.fund.redemption.RedemptionVerdict.TakeoverSignal.NEW_IBAN;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.willThrow;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

import ee.tuleva.onboarding.aml.PersonRiskLevel;
import ee.tuleva.onboarding.aml.PersonRiskLevel.Level;
import ee.tuleva.onboarding.aml.RiskLevelUnavailableException;
import ee.tuleva.onboarding.aml.RiskLevels;
import ee.tuleva.onboarding.aml.SanctionAndPepScreener;
import ee.tuleva.onboarding.aml.ScreeningStateComparison;
import ee.tuleva.onboarding.auth.ClientOrigin;
import ee.tuleva.onboarding.country.Countries;
import ee.tuleva.onboarding.deadline.PublicHolidays;
import ee.tuleva.onboarding.kyb.KybCheck;
import ee.tuleva.onboarding.kyb.LegalEntityScreener;
import ee.tuleva.onboarding.kyc.KycCountryService;
import ee.tuleva.onboarding.kyc.ResidenceDeclaration;
import ee.tuleva.onboarding.kyc.ResidenceHistory;
import ee.tuleva.onboarding.kyc.ResidenceHistoryRepository;
import ee.tuleva.onboarding.savings.SavingFundDeadlinesService;
import ee.tuleva.onboarding.savings.fund.SavingsFundOnboardingRepository;
import ee.tuleva.onboarding.savings.fund.redemption.RedemptionRequest.RedemptionRequestBuilder;
import ee.tuleva.onboarding.savings.fund.redemption.RedemptionVerdict.TakeoverSignal;
import ee.tuleva.onboarding.user.User;
import ee.tuleva.onboarding.user.UserService;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.ws.client.WebServiceIOException;

@ExtendWith(MockitoExtension.class)
class RedemptionVerificationServiceTest {

  private static final ZoneId TALLINN = ZoneId.of("Europe/Tallinn");
  private static final String PERSONAL_CODE = "38812121215";
  private static final String REGISTRY_CODE = "16001234";
  private static final Instant THURSDAY_EVENING = Instant.parse("2026-08-27T19:19:35Z");
  private static final Instant FRIDAY_NOON = Instant.parse("2026-08-28T09:00:00Z");
  private static final Instant FRIDAY_HALF_PAST_THREE = Instant.parse("2026-08-28T12:30:00Z");
  private static final Instant WEDNESDAY_NOON = Instant.parse("2026-08-26T09:00:00Z");
  private static final Instant THURSDAY_NIGHT = Instant.parse("2026-08-27T01:15:00Z");
  private static final PersonRiskLevel NOT_HIGH_DECIDED_LAST_NIGHT =
      new PersonRiskLevel(Level.NOT_HIGH, THURSDAY_NIGHT);
  private static final PersonRiskLevel HIGH_DECIDED_LAST_NIGHT =
      new PersonRiskLevel(Level.HIGH, THURSDAY_NIGHT);
  private static final PersonRiskLevel NOT_ASSESSED = new PersonRiskLevel(Level.NOT_ASSESSED, null);
  private static final Long BOARD_MEMBER_USER_ID = 3L;
  private static final ClientOrigin FROM_FINLAND =
      new ClientOrigin("203.0.113.7", "FI", "Mozilla/5.0");
  private static final ClientOrigin FROM_ESTONIA =
      new ClientOrigin("203.0.113.7", "EE", "Mozilla/5.0");

  @Mock private RedemptionRequestRepository redemptionRequestRepository;
  @Mock private RedemptionStatusService redemptionStatusService;
  @Mock private RedemptionHoldService holdService;
  @Mock private UserService userService;
  @Mock private KycCountryService kycCountryService;
  @Mock private ResidenceHistoryRepository residenceHistoryRepository;
  @Mock private SanctionAndPepScreener sanctionAndPepScreener;
  @Mock private RiskLevels riskLevels;
  @Mock private SavingsFundOnboardingRepository savingsFundOnboardingRepository;
  @Mock private LegalEntityScreener legalEntityScreener;
  @Mock private ScreeningStateComparison screeningStateComparison;

  private List<TakeoverSignalCheck> takeoverSignalChecks = List.of();

  private RedemptionVerificationService serviceAt(Instant now) {
    var clock = Clock.fixed(now, TALLINN);
    return new RedemptionVerificationService(
        redemptionRequestRepository,
        redemptionStatusService,
        holdService,
        new RedemptionEvidenceCollector(
            userService,
            kycCountryService,
            new RequestCountryCheck(userService, residenceHistoryRepository),
            sanctionAndPepScreener,
            riskLevels,
            savingsFundOnboardingRepository,
            legalEntityScreener,
            takeoverSignalChecks,
            new PersonRiskCheck(riskLevels, sanctionAndPepScreener, screeningStateComparison)),
        new SavingFundDeadlinesService(new PublicHolidays(), clock),
        clock);
  }

  private RedemptionVerificationService service() {
    return serviceAt(FRIDAY_NOON);
  }

  @Test
  void process_personRequest_verifiesWhenScreeningClearAndNotHighRisk() {
    var requestId = UUID.randomUUID();
    var user = givenPersonWithCountries();
    given(sanctionAndPepScreener.screeningOutcome(user, Countries.of("EE"))).willReturn(CLEAR);
    given(riskLevels.riskLevel(PERSONAL_CODE)).willReturn(NOT_HIGH_DECIDED_LAST_NIGHT);

    service().process(personRequest(requestId));

    verify(redemptionStatusService).changeStatus(requestId, RESERVED, VERIFIED);
    verifyNoInteractions(holdService);
  }

  @Test
  void process_personRequest_freezesTheOrderOnASanctionsHit() {
    var requestId = UUID.randomUUID();
    var user = givenPersonWithCountries();
    given(sanctionAndPepScreener.screeningOutcome(user, Countries.of("EE")))
        .willReturn(SANCTION_HIT);

    service().process(personRequest(requestId));

    verify(holdService).freeze(requestId);
    verify(holdService, never()).holdPayout(any(), any(), any());
    verifyNoInteractions(redemptionStatusService, riskLevels);
  }

  @Test
  void
      process_personRequest_verifiesAPepHitWithoutHoldingThePayoutOnceItsTkfLevelDecidedAfterTheHitIsNotHigh() {
    var requestId = UUID.randomUUID();
    var user = givenPersonWithCountries();
    given(sanctionAndPepScreener.screeningOutcome(user, Countries.of("EE"))).willReturn(PEP_HIT);
    given(sanctionAndPepScreener.pepHitAt(user)).willReturn(Optional.of(WEDNESDAY_NOON));
    given(riskLevels.riskLevel(PERSONAL_CODE)).willReturn(NOT_HIGH_DECIDED_LAST_NIGHT);

    service().process(personRequest(requestId));

    verify(redemptionStatusService).changeStatus(requestId, RESERVED, VERIFIED);
    verifyNoInteractions(holdService);
  }

  @Test
  void process_personRequest_comparesThePepHitDecisionWithAmlServiceFromTheSameHitTimeAndLevel() {
    var requestId = UUID.randomUUID();
    var user = givenPersonWithCountries();
    given(sanctionAndPepScreener.screeningOutcome(user, Countries.of("EE"))).willReturn(PEP_HIT);
    given(sanctionAndPepScreener.pepHitAt(user)).willReturn(Optional.of(WEDNESDAY_NOON));
    given(riskLevels.riskLevel(PERSONAL_CODE)).willReturn(NOT_HIGH_DECIDED_LAST_NIGHT);

    service().process(personRequest(requestId));

    verify(screeningStateComparison)
        .comparePepHitIncluded(
            requestId, user, NOT_HIGH_DECIDED_LAST_NIGHT, Optional.of(WEDNESDAY_NOON));
    verify(redemptionStatusService).changeStatus(requestId, RESERVED, VERIFIED);
  }

  @Test
  void process_personRequest_comparesNoPepHitDecisionWithoutAPepHit() {
    givenAClearPersonWhoIsNotHighRisk();

    service().process(personRequest(UUID.randomUUID()));

    verifyNoInteractions(screeningStateComparison);
  }

  @Test
  void process_personRequest_comparesNoPepHitDecisionForAPepHitThatIsHighRisk() {
    var user = givenPersonWithCountries();
    given(sanctionAndPepScreener.screeningOutcome(user, Countries.of("EE"))).willReturn(PEP_HIT);
    given(riskLevels.riskLevel(PERSONAL_CODE)).willReturn(HIGH_DECIDED_LAST_NIGHT);

    service().process(personRequest(UUID.randomUUID()));

    verifyNoInteractions(screeningStateComparison);
  }

  @Test
  void process_personRequest_retriesAPepHitWhileItsTkfLevelWasDecidedBeforeTheHit() {
    var request = personRequest(UUID.randomUUID());
    var user = givenPersonWithCountries();
    given(sanctionAndPepScreener.screeningOutcome(user, Countries.of("EE"))).willReturn(PEP_HIT);
    given(sanctionAndPepScreener.pepHitAt(user)).willReturn(Optional.of(THURSDAY_EVENING));
    given(riskLevels.riskLevel(PERSONAL_CODE)).willReturn(NOT_HIGH_DECIDED_LAST_NIGHT);

    serviceAt(FRIDAY_NOON).process(request);

    verify(redemptionRequestRepository).markVerificationAttempted(request.getId(), FRIDAY_NOON);
    verifyNoInteractions(holdService, redemptionStatusService);
  }

  @Test
  void process_personRequest_holdsAPepHitAsPepWhenAmlServiceGaveNoTkfDecisionTimeByTheDeadline() {
    var requestId = UUID.randomUUID();
    var user = givenPersonWithCountries();
    given(sanctionAndPepScreener.screeningOutcome(user, Countries.of("EE"))).willReturn(PEP_HIT);
    given(sanctionAndPepScreener.pepHitAt(user)).willReturn(Optional.of(WEDNESDAY_NOON));
    given(riskLevels.riskLevel(PERSONAL_CODE))
        .willReturn(new PersonRiskLevel(Level.NOT_HIGH, null));

    serviceAt(FRIDAY_HALF_PAST_THREE).process(personRequest(requestId));

    verify(holdService).holdPayout(requestId, Set.of(PEP), Set.of());
    verify(redemptionStatusService).changeStatus(requestId, RESERVED, VERIFIED);
  }

  @Test
  void process_personRequest_retriesAPepHitWhileAmlServiceGivesNoTkfDecisionTime() {
    var request = personRequest(UUID.randomUUID());
    var user = givenPersonWithCountries();
    given(sanctionAndPepScreener.screeningOutcome(user, Countries.of("EE"))).willReturn(PEP_HIT);
    given(sanctionAndPepScreener.pepHitAt(user)).willReturn(Optional.of(WEDNESDAY_NOON));
    given(riskLevels.riskLevel(PERSONAL_CODE))
        .willReturn(new PersonRiskLevel(Level.NOT_HIGH, null));

    serviceAt(FRIDAY_NOON).process(request);

    verify(redemptionRequestRepository).markVerificationAttempted(request.getId(), FRIDAY_NOON);
    verifyNoInteractions(holdService, redemptionStatusService);
  }

  @Test
  void process_personRequest_holdsAPepHitAsPepWhenNoTkfLevelAssessedAfterTheHitCameByTheDeadline() {
    var requestId = UUID.randomUUID();
    var user = givenPersonWithCountries();
    given(sanctionAndPepScreener.screeningOutcome(user, Countries.of("EE"))).willReturn(PEP_HIT);
    given(sanctionAndPepScreener.pepHitAt(user)).willReturn(Optional.of(THURSDAY_EVENING));
    given(riskLevels.riskLevel(PERSONAL_CODE)).willReturn(NOT_HIGH_DECIDED_LAST_NIGHT);

    serviceAt(FRIDAY_HALF_PAST_THREE).process(personRequest(requestId));

    verify(holdService).holdPayout(requestId, Set.of(PEP), Set.of());
    verify(redemptionStatusService).changeStatus(requestId, RESERVED, VERIFIED);
    verify(redemptionRequestRepository, never()).markVerificationAttempted(any(), any());
  }

  @Test
  void process_personRequest_executesTheOrderButHoldsThePayoutWhenThePartyIsHighRisk() {
    var requestId = UUID.randomUUID();
    var user = givenPersonWithCountries();
    given(sanctionAndPepScreener.screeningOutcome(user, Countries.of("EE"))).willReturn(CLEAR);
    given(riskLevels.riskLevel(PERSONAL_CODE)).willReturn(HIGH_DECIDED_LAST_NIGHT);

    service().process(personRequest(requestId));

    verify(holdService).holdPayout(requestId, Set.of(HIGH_RISK), Set.of());
    verify(redemptionStatusService).changeStatus(requestId, RESERVED, VERIFIED);
  }

  @Test
  void process_personRequest_executesTheOrderButHoldsThePayoutOfAPepHitAsHighRisk() {
    var requestId = UUID.randomUUID();
    var user = givenPersonWithCountries();
    given(sanctionAndPepScreener.screeningOutcome(user, Countries.of("EE"))).willReturn(PEP_HIT);
    given(riskLevels.riskLevel(PERSONAL_CODE)).willReturn(HIGH_DECIDED_LAST_NIGHT);

    service().process(personRequest(requestId));

    verify(holdService).holdPayout(requestId, Set.of(HIGH_RISK), Set.of());
    verify(redemptionStatusService).changeStatus(requestId, RESERVED, VERIFIED);
  }

  @Test
  void process_personRequest_recordsTheAttemptAndRetriesWhileScreeningIsUnavailable() {
    var request = personRequest(UUID.randomUUID());
    var user = givenPersonWithCountries();
    given(sanctionAndPepScreener.screeningOutcome(user, Countries.of("EE")))
        .willReturn(UNAVAILABLE);

    serviceAt(FRIDAY_NOON).process(request);

    verify(redemptionRequestRepository).markVerificationAttempted(request.getId(), FRIDAY_NOON);
    verify(redemptionRequestRepository, never()).save(any());
    verifyNoInteractions(holdService, redemptionStatusService, riskLevels);
  }

  @Test
  void process_personRequest_executesTheOrderAndHoldsThePayoutOnceTheRetryDeadlineHasPassed() {
    var requestId = UUID.randomUUID();
    var user = givenPersonWithCountries();
    given(sanctionAndPepScreener.screeningOutcome(user, Countries.of("EE")))
        .willReturn(UNAVAILABLE);

    serviceAt(FRIDAY_HALF_PAST_THREE).process(personRequest(requestId));

    verify(holdService).holdPayout(requestId, Set.of(SCREENING_UNAVAILABLE), Set.of());
    verify(redemptionStatusService).changeStatus(requestId, RESERVED, VERIFIED);
  }

  @Test
  void process_personRequest_recordsTheAttemptAndRetriesWhileTheRiskLevelIsUnavailable() {
    var request = personRequest(UUID.randomUUID());
    var user = givenPersonWithCountries();
    given(sanctionAndPepScreener.screeningOutcome(user, Countries.of("EE"))).willReturn(CLEAR);
    willThrow(new RiskLevelUnavailableException("aml-service did not answer"))
        .given(riskLevels)
        .riskLevel(PERSONAL_CODE);

    serviceAt(FRIDAY_NOON).process(request);

    verify(redemptionRequestRepository).markVerificationAttempted(request.getId(), FRIDAY_NOON);
    verifyNoInteractions(holdService, redemptionStatusService);
  }

  @Test
  void
      process_personRequest_holdsThePayoutAsRiskLevelUnavailableWhenNoRiskLevelCameByTheDeadline() {
    var requestId = UUID.randomUUID();
    var user = givenPersonWithCountries();
    given(sanctionAndPepScreener.screeningOutcome(user, Countries.of("EE"))).willReturn(CLEAR);
    willThrow(new RiskLevelUnavailableException("aml-service did not answer"))
        .given(riskLevels)
        .riskLevel(PERSONAL_CODE);

    serviceAt(FRIDAY_HALF_PAST_THREE).process(personRequest(requestId));

    verify(holdService).holdPayout(requestId, Set.of(RISK_LEVEL_UNAVAILABLE), Set.of());
    verify(redemptionStatusService).changeStatus(requestId, RESERVED, VERIFIED);
    verify(redemptionRequestRepository, never()).markVerificationAttempted(any(), any());
  }

  @Test
  void process_personRequest_recordsTheAttemptAndRetriesWhileNoNightlyCheckHasAssessedTheParty() {
    var request = personRequest(UUID.randomUUID());
    var user = givenPersonWithCountries();
    given(sanctionAndPepScreener.screeningOutcome(user, Countries.of("EE"))).willReturn(CLEAR);
    given(riskLevels.riskLevel(PERSONAL_CODE)).willReturn(NOT_ASSESSED);

    serviceAt(FRIDAY_NOON).process(request);

    verify(redemptionRequestRepository).markVerificationAttempted(request.getId(), FRIDAY_NOON);
    verifyNoInteractions(holdService, redemptionStatusService);
  }

  @Test
  void
      process_personRequest_holdsThePayoutAsRiskLevelUnavailableWhenNoNightlyCheckAssessedThePartyByTheDeadline() {
    var requestId = UUID.randomUUID();
    var user = givenPersonWithCountries();
    given(sanctionAndPepScreener.screeningOutcome(user, Countries.of("EE"))).willReturn(CLEAR);
    given(riskLevels.riskLevel(PERSONAL_CODE)).willReturn(NOT_ASSESSED);

    serviceAt(FRIDAY_HALF_PAST_THREE).process(personRequest(requestId));

    verify(holdService).holdPayout(requestId, Set.of(RISK_LEVEL_UNAVAILABLE), Set.of());
    verify(redemptionStatusService).changeStatus(requestId, RESERVED, VERIFIED);
  }

  @Test
  void process_personRequest_retriesAPepHitWhileNoNightlyCheckHasAssessedTheParty() {
    var request = personRequest(UUID.randomUUID());
    var user = givenPersonWithCountries();
    given(sanctionAndPepScreener.screeningOutcome(user, Countries.of("EE"))).willReturn(PEP_HIT);
    given(sanctionAndPepScreener.pepHitAt(user)).willReturn(Optional.of(WEDNESDAY_NOON));
    given(riskLevels.riskLevel(PERSONAL_CODE)).willReturn(NOT_ASSESSED);

    serviceAt(FRIDAY_NOON).process(request);

    verify(redemptionRequestRepository).markVerificationAttempted(request.getId(), FRIDAY_NOON);
    verifyNoInteractions(holdService, redemptionStatusService);
  }

  @Test
  void process_personRequest_holdsAPepHitAsPepWhenNoNightlyCheckAssessedThePartyByTheDeadline() {
    var requestId = UUID.randomUUID();
    var user = givenPersonWithCountries();
    given(sanctionAndPepScreener.screeningOutcome(user, Countries.of("EE"))).willReturn(PEP_HIT);
    given(sanctionAndPepScreener.pepHitAt(user)).willReturn(Optional.of(WEDNESDAY_NOON));
    given(riskLevels.riskLevel(PERSONAL_CODE)).willReturn(NOT_ASSESSED);

    serviceAt(FRIDAY_HALF_PAST_THREE).process(personRequest(requestId));

    verify(holdService).holdPayout(requestId, Set.of(PEP), Set.of());
    verify(redemptionStatusService).changeStatus(requestId, RESERVED, VERIFIED);
  }

  @Test
  void process_personRequest_retriesAPepHitLikeAnyPersonWhileTheRiskLevelIsUnavailable() {
    var request = personRequest(UUID.randomUUID());
    var user = givenPersonWithCountries();
    given(sanctionAndPepScreener.screeningOutcome(user, Countries.of("EE"))).willReturn(PEP_HIT);
    willThrow(new RiskLevelUnavailableException("aml-service did not answer"))
        .given(riskLevels)
        .riskLevel(PERSONAL_CODE);

    serviceAt(FRIDAY_NOON).process(request);

    verify(redemptionRequestRepository).markVerificationAttempted(request.getId(), FRIDAY_NOON);
    verifyNoInteractions(holdService, redemptionStatusService);
  }

  @Test
  void process_personRequest_holdsAPepHitAsRiskLevelUnavailableWhenNoRiskLevelCameByTheDeadline() {
    var requestId = UUID.randomUUID();
    var user = givenPersonWithCountries();
    given(sanctionAndPepScreener.screeningOutcome(user, Countries.of("EE"))).willReturn(PEP_HIT);
    willThrow(new RiskLevelUnavailableException("aml-service did not answer"))
        .given(riskLevels)
        .riskLevel(PERSONAL_CODE);

    serviceAt(FRIDAY_HALF_PAST_THREE).process(personRequest(requestId));

    verify(holdService).holdPayout(requestId, Set.of(RISK_LEVEL_UNAVAILABLE), Set.of());
    verify(redemptionStatusService).changeStatus(requestId, RESERVED, VERIFIED);
    verify(redemptionRequestRepository, never()).markVerificationAttempted(any(), any());
  }

  @Test
  void process_personRequest_skipsAScreeningAttemptMadeWithinTheLastFiveMinutes() {
    var request = personRequest(UUID.randomUUID());
    request.setVerificationAttemptedAt(FRIDAY_NOON.minusSeconds(120));

    serviceAt(FRIDAY_NOON).process(request);

    verifyNoInteractions(userService, sanctionAndPepScreener, redemptionStatusService, holdService);
  }

  @Test
  void process_personRequest_retriesOnceTheBackoffHasElapsed() {
    var requestId = UUID.randomUUID();
    var user = givenPersonWithCountries();
    given(sanctionAndPepScreener.screeningOutcome(user, Countries.of("EE"))).willReturn(CLEAR);
    given(riskLevels.riskLevel(PERSONAL_CODE)).willReturn(NOT_HIGH_DECIDED_LAST_NIGHT);
    var request = personRequest(requestId);
    request.setVerificationAttemptedAt(FRIDAY_NOON.minusSeconds(6 * 60));

    serviceAt(FRIDAY_NOON).process(request);

    verify(redemptionStatusService).changeStatus(requestId, RESERVED, VERIFIED);
  }

  @Test
  void process_personRequest_screensThePartyNotTheActor() {
    var childCode = "61506150006";
    var requestId = UUID.randomUUID();
    var child = sampleUser().id(2L).personalCode(childCode).build();
    given(userService.findByPersonalCode(childCode)).willReturn(Optional.of(child));
    given(kycCountryService.getCountries(2L)).willReturn(Optional.of(Countries.of("EE")));
    given(sanctionAndPepScreener.screeningOutcome(child, Countries.of("EE"))).willReturn(CLEAR);
    given(riskLevels.riskLevel(childCode)).willReturn(NOT_HIGH_DECIDED_LAST_NIGHT);

    service()
        .process(
            redemptionRequestFixture()
                .id(requestId)
                .userId(1L)
                .partyType(PERSON)
                .partyCode(childCode)
                .requestedAt(THURSDAY_EVENING)
                .build());

    verify(redemptionStatusService).changeStatus(requestId, RESERVED, VERIFIED);
  }

  @Test
  void process_personRequest_screensAgainstCitizenshipsTheSurveyDoesNotCarry() {
    var requestId = UUID.randomUUID();
    var user = givenPersonWithCountries();
    given(sanctionAndPepScreener.recordedCitizenships(user)).willReturn(Countries.of("RU"));
    given(sanctionAndPepScreener.screeningOutcome(user, Countries.of("EE", "RU")))
        .willReturn(CLEAR);
    given(riskLevels.riskLevel(PERSONAL_CODE)).willReturn(NOT_HIGH_DECIDED_LAST_NIGHT);

    service().process(personRequest(requestId));

    verify(sanctionAndPepScreener).screeningOutcome(user, Countries.of("EE", "RU"));
    verify(redemptionStatusService).changeStatus(requestId, RESERVED, VERIFIED);
  }

  @Test
  void process_personRequest_throwsWhenKycCountryMissing() {
    var user = sampleUser().id(1L).personalCode(PERSONAL_CODE).build();
    given(userService.findByPersonalCode(PERSONAL_CODE)).willReturn(Optional.of(user));
    given(kycCountryService.getCountries(1L)).willReturn(Optional.empty());
    var service = service();
    var request = personRequest(UUID.randomUUID());

    assertThatThrownBy(() -> service.process(request)).isInstanceOf(IllegalStateException.class);
  }

  @Test
  void process_personRequest_throwsWhenPartyUserNotFound() {
    given(userService.findByPersonalCode(PERSONAL_CODE)).willReturn(Optional.empty());
    var service = service();
    var request = personRequest(UUID.randomUUID());

    assertThatThrownBy(() -> service.process(request)).isInstanceOf(IllegalStateException.class);
  }

  @Test
  void process_legalEntityRequest_verifiesAnOnboardedCompanyThatIsNotHighRisk() {
    var requestId = UUID.randomUUID();
    given(savingsFundOnboardingRepository.isOnboardingCompleted(REGISTRY_CODE, LEGAL_ENTITY))
        .willReturn(true);
    given(riskLevels.isHighRiskCompany(REGISTRY_CODE)).willReturn(false);

    service().process(legalEntityRequest(requestId));

    verify(redemptionStatusService).changeStatus(requestId, RESERVED, VERIFIED);
    verifyNoInteractions(holdService, legalEntityScreener);
  }

  @Test
  void
      process_legalEntityRequest_executesTheOrderButHoldsThePayoutWhenAnOnboardedCompanyIsHighRisk() {
    var requestId = UUID.randomUUID();
    given(savingsFundOnboardingRepository.isOnboardingCompleted(REGISTRY_CODE, LEGAL_ENTITY))
        .willReturn(true);
    given(riskLevels.isHighRiskCompany(REGISTRY_CODE)).willReturn(true);

    service().process(legalEntityRequest(requestId));

    verify(holdService).holdPayout(requestId, Set.of(HIGH_RISK), Set.of());
    verify(redemptionStatusService).changeStatus(requestId, RESERVED, VERIFIED);
    verifyNoInteractions(legalEntityScreener);
  }

  @Test
  void
      process_legalEntityRequest_recordsTheAttemptAndRetriesWhileAnOnboardedCompanysRiskLevelIsUnavailable() {
    var request = legalEntityRequest(UUID.randomUUID());
    given(savingsFundOnboardingRepository.isOnboardingCompleted(REGISTRY_CODE, LEGAL_ENTITY))
        .willReturn(true);
    willThrow(new RiskLevelUnavailableException("aml-service did not answer"))
        .given(riskLevels)
        .isHighRiskCompany(REGISTRY_CODE);

    serviceAt(FRIDAY_NOON).process(request);

    verify(redemptionRequestRepository).markVerificationAttempted(request.getId(), FRIDAY_NOON);
    verifyNoInteractions(holdService, redemptionStatusService);
  }

  @Test
  void
      process_legalEntityRequest_holdsAnOnboardedCompanysPayoutAsRiskLevelUnavailableWhenNoRiskLevelCameByTheDeadline() {
    var requestId = UUID.randomUUID();
    given(savingsFundOnboardingRepository.isOnboardingCompleted(REGISTRY_CODE, LEGAL_ENTITY))
        .willReturn(true);
    willThrow(new RiskLevelUnavailableException("aml-service did not answer"))
        .given(riskLevels)
        .isHighRiskCompany(REGISTRY_CODE);

    serviceAt(FRIDAY_HALF_PAST_THREE).process(legalEntityRequest(requestId));

    verify(holdService).holdPayout(requestId, Set.of(RISK_LEVEL_UNAVAILABLE), Set.of());
    verify(redemptionStatusService).changeStatus(requestId, RESERVED, VERIFIED);
    verify(redemptionRequestRepository, never()).markVerificationAttempted(any(), any());
  }

  @Test
  void process_legalEntityRequest_holdsThePayoutForEveryReasonWhenAnIncompleteCompanyIsHighRisk() {
    var requestId = UUID.randomUUID();
    given(savingsFundOnboardingRepository.isOnboardingCompleted(REGISTRY_CODE, LEGAL_ENTITY))
        .willReturn(false, false);
    given(legalEntityScreener.screenLatest(REGISTRY_CODE))
        .willReturn(List.of(new KybCheck(COMPANY_ACTIVE, false, Map.of())));
    given(riskLevels.isHighRiskCompany(REGISTRY_CODE)).willReturn(true);

    service().process(legalEntityRequest(requestId));

    verify(holdService).holdPayout(requestId, Set.of(ONBOARDING_INCOMPLETE, HIGH_RISK), Set.of());
    verify(redemptionStatusService).changeStatus(requestId, RESERVED, VERIFIED);
  }

  @Test
  void
      process_legalEntityRequest_holdsAnIncompleteCompanysPayoutAtOnceWhenItsRiskLevelIsUnavailable() {
    var request = legalEntityRequest(UUID.randomUUID());
    given(savingsFundOnboardingRepository.isOnboardingCompleted(REGISTRY_CODE, LEGAL_ENTITY))
        .willReturn(false, false);
    given(legalEntityScreener.screenLatest(REGISTRY_CODE))
        .willReturn(List.of(new KybCheck(COMPANY_ACTIVE, false, Map.of())));
    willThrow(new RiskLevelUnavailableException("aml-service did not answer"))
        .given(riskLevels)
        .isHighRiskCompany(REGISTRY_CODE);

    serviceAt(FRIDAY_NOON).process(request);

    verify(holdService)
        .holdPayout(
            request.getId(), Set.of(ONBOARDING_INCOMPLETE, RISK_LEVEL_UNAVAILABLE), Set.of());
    verify(redemptionStatusService).changeStatus(request.getId(), RESERVED, VERIFIED);
    verify(redemptionRequestRepository, never()).markVerificationAttempted(any(), any());
  }

  @Test
  void process_legalEntityRequest_reScreensThenHoldsThePayoutIfTheNowOnboardedCompanyIsHighRisk() {
    var requestId = UUID.randomUUID();
    given(savingsFundOnboardingRepository.isOnboardingCompleted(REGISTRY_CODE, LEGAL_ENTITY))
        .willReturn(false, true);
    given(legalEntityScreener.screenLatest(REGISTRY_CODE))
        .willReturn(List.of(new KybCheck(COMPANY_SANCTION, true, Map.of())));
    given(riskLevels.isHighRiskCompany(REGISTRY_CODE)).willReturn(true);

    service().process(legalEntityRequest(requestId));

    verify(holdService).holdPayout(requestId, Set.of(HIGH_RISK), Set.of());
    verify(redemptionStatusService).changeStatus(requestId, RESERVED, VERIFIED);
  }

  @Test
  void process_legalEntityRequest_reScreensARejectedCompanyAndFreezesOnItsSanction() {
    var requestId = UUID.randomUUID();
    given(savingsFundOnboardingRepository.isOnboardingCompleted(REGISTRY_CODE, LEGAL_ENTITY))
        .willReturn(false);
    given(legalEntityScreener.screenLatest(REGISTRY_CODE))
        .willReturn(List.of(new KybCheck(COMPANY_SANCTION, false, Map.of())));

    service().process(legalEntityRequest(requestId));

    verify(holdService).freeze(requestId);
    verifyNoInteractions(redemptionStatusService, riskLevels);
  }

  @Test
  void process_legalEntityRequest_holdsThePayoutWhenARejectedCompanyHasNoSanction() {
    var requestId = UUID.randomUUID();
    given(savingsFundOnboardingRepository.isOnboardingCompleted(REGISTRY_CODE, LEGAL_ENTITY))
        .willReturn(false, false);
    given(legalEntityScreener.screenLatest(REGISTRY_CODE))
        .willReturn(List.of(new KybCheck(COMPANY_ACTIVE, false, Map.of())));

    service().process(legalEntityRequest(requestId));

    verify(holdService).holdPayout(requestId, Set.of(ONBOARDING_INCOMPLETE), Set.of());
    verify(redemptionStatusService).changeStatus(requestId, RESERVED, VERIFIED);
  }

  @Test
  void process_legalEntityRequest_reScreensThenVerifiesIfNowCompleted() {
    var requestId = UUID.randomUUID();
    given(savingsFundOnboardingRepository.isOnboardingCompleted(REGISTRY_CODE, LEGAL_ENTITY))
        .willReturn(false, true);
    given(legalEntityScreener.screenLatest(REGISTRY_CODE))
        .willReturn(List.of(new KybCheck(COMPANY_SANCTION, true, Map.of())));

    service().process(legalEntityRequest(requestId));

    verify(redemptionStatusService).changeStatus(requestId, RESERVED, VERIFIED);
    verifyNoInteractions(holdService);
  }

  @Test
  void process_legalEntityRequest_reScreensThenHoldsThePayoutIfStillIncomplete() {
    var requestId = UUID.randomUUID();
    given(savingsFundOnboardingRepository.isOnboardingCompleted(REGISTRY_CODE, LEGAL_ENTITY))
        .willReturn(false, false);
    given(legalEntityScreener.screenLatest(REGISTRY_CODE))
        .willReturn(List.of(new KybCheck(COMPANY_ACTIVE, false, Map.of())));

    service().process(legalEntityRequest(requestId));

    verify(holdService).holdPayout(requestId, Set.of(ONBOARDING_INCOMPLETE), Set.of());
    verify(redemptionStatusService).changeStatus(requestId, RESERVED, VERIFIED);
  }

  @Test
  void process_legalEntityRequest_freezesTheOrderWhenReScreeningFindsACompanySanction() {
    var requestId = UUID.randomUUID();
    given(savingsFundOnboardingRepository.isOnboardingCompleted(REGISTRY_CODE, LEGAL_ENTITY))
        .willReturn(false);
    given(legalEntityScreener.screenLatest(REGISTRY_CODE))
        .willReturn(
            List.of(
                new KybCheck(COMPANY_ACTIVE, true, Map.of()),
                new KybCheck(COMPANY_SANCTION, false, Map.of())));

    service().process(legalEntityRequest(requestId));

    verify(holdService).freeze(requestId);
    verifyNoInteractions(redemptionStatusService, riskLevels);
  }

  @Test
  void process_legalEntityRequest_retriesWhileTheScreeningServiceIsUnreachable() {
    var request = legalEntityRequest(UUID.randomUUID());
    given(savingsFundOnboardingRepository.isOnboardingCompleted(REGISTRY_CODE, LEGAL_ENTITY))
        .willReturn(false);
    willThrow(new WebServiceIOException("Ariregister unreachable"))
        .given(legalEntityScreener)
        .screenLatest(REGISTRY_CODE);

    serviceAt(FRIDAY_NOON).process(request);

    verify(redemptionRequestRepository).markVerificationAttempted(request.getId(), FRIDAY_NOON);
    verify(redemptionRequestRepository, never()).save(any());
    verifyNoInteractions(holdService, redemptionStatusService, riskLevels);
  }

  @Test
  void process_legalEntityRequest_holdsThePayoutOnceTheScreeningRetryDeadlineHasPassed() {
    var requestId = UUID.randomUUID();
    given(savingsFundOnboardingRepository.isOnboardingCompleted(REGISTRY_CODE, LEGAL_ENTITY))
        .willReturn(false);
    willThrow(new WebServiceIOException("Ariregister unreachable"))
        .given(legalEntityScreener)
        .screenLatest(REGISTRY_CODE);

    serviceAt(FRIDAY_HALF_PAST_THREE).process(legalEntityRequest(requestId));

    verify(holdService).holdPayout(requestId, Set.of(SCREENING_UNAVAILABLE), Set.of());
    verify(redemptionStatusService).changeStatus(requestId, RESERVED, VERIFIED);
  }

  @Test
  void process_legalEntityRequest_holdsThePayoutAtOnceWhenTheScreenerFailsOnMissingData() {
    var requestId = UUID.randomUUID();
    given(savingsFundOnboardingRepository.isOnboardingCompleted(REGISTRY_CODE, LEGAL_ENTITY))
        .willReturn(false);
    willThrow(new IllegalStateException("No board members"))
        .given(legalEntityScreener)
        .screenLatest(REGISTRY_CODE);

    service().process(legalEntityRequest(requestId));

    verify(holdService).holdPayout(requestId, Set.of(KYB_SCREENING_FAILED), Set.of());
    verify(redemptionStatusService).changeStatus(requestId, RESERVED, VERIFIED);
  }

  @Test
  void
      process_legalEntityRequest_holdsThePayoutAsHighRiskTooWhenTheScreenerFailsForAHighRiskCompany() {
    var requestId = UUID.randomUUID();
    given(savingsFundOnboardingRepository.isOnboardingCompleted(REGISTRY_CODE, LEGAL_ENTITY))
        .willReturn(false);
    willThrow(new IllegalStateException("No board members"))
        .given(legalEntityScreener)
        .screenLatest(REGISTRY_CODE);
    given(riskLevels.isHighRiskCompany(REGISTRY_CODE)).willReturn(true);

    service().process(legalEntityRequest(requestId));

    verify(holdService).holdPayout(requestId, Set.of(KYB_SCREENING_FAILED, HIGH_RISK), Set.of());
    verify(redemptionStatusService).changeStatus(requestId, RESERVED, VERIFIED);
  }

  @Test
  void
      process_legalEntityRequest_holdsThePayoutAtOnceWhenTheScreenerFailsAndTheRiskLevelIsUnavailable() {
    var request = legalEntityRequest(UUID.randomUUID());
    given(savingsFundOnboardingRepository.isOnboardingCompleted(REGISTRY_CODE, LEGAL_ENTITY))
        .willReturn(false);
    willThrow(new IllegalStateException("No board members"))
        .given(legalEntityScreener)
        .screenLatest(REGISTRY_CODE);
    willThrow(new RiskLevelUnavailableException("aml-service did not answer"))
        .given(riskLevels)
        .isHighRiskCompany(REGISTRY_CODE);

    serviceAt(FRIDAY_NOON).process(request);

    verify(holdService)
        .holdPayout(
            request.getId(), Set.of(KYB_SCREENING_FAILED, RISK_LEVEL_UNAVAILABLE), Set.of());
    verify(redemptionStatusService).changeStatus(request.getId(), RESERVED, VERIFIED);
    verify(redemptionRequestRepository, never()).markVerificationAttempted(any(), any());
  }

  @Test
  void
      process_legalEntityRequest_reScreensThenRetriesWhileTheNowOnboardedCompanysRiskLevelIsUnavailable() {
    var request = legalEntityRequest(UUID.randomUUID());
    given(savingsFundOnboardingRepository.isOnboardingCompleted(REGISTRY_CODE, LEGAL_ENTITY))
        .willReturn(false, true);
    given(legalEntityScreener.screenLatest(REGISTRY_CODE))
        .willReturn(List.of(new KybCheck(COMPANY_SANCTION, true, Map.of())));
    willThrow(new RiskLevelUnavailableException("aml-service did not answer"))
        .given(riskLevels)
        .isHighRiskCompany(REGISTRY_CODE);

    serviceAt(FRIDAY_NOON).process(request);

    verify(redemptionRequestRepository).markVerificationAttempted(request.getId(), FRIDAY_NOON);
    verifyNoInteractions(holdService, redemptionStatusService);
  }

  @Test
  void process_personRequest_holdsThePayoutWithTheTakeoverSignalsWhenTwoAreRaised() {
    var requestId = UUID.randomUUID();
    var user = givenPersonWithCountries();
    given(sanctionAndPepScreener.screeningOutcome(user, Countries.of("EE"))).willReturn(CLEAR);
    given(riskLevels.riskLevel(PERSONAL_CODE)).willReturn(NOT_HIGH_DECIDED_LAST_NIGHT);
    givenChecksRaising(LARGE_PAYOUT, NEW_IBAN);

    service().process(personRequest(requestId));

    verify(holdService)
        .holdPayout(requestId, Set.of(ACCOUNT_TAKEOVER_SIGNALS), Set.of(LARGE_PAYOUT, NEW_IBAN));
    verify(redemptionStatusService).changeStatus(requestId, RESERVED, VERIFIED);
  }

  @Test
  void process_personRequest_verifiesWithoutAHoldWhenASingleTakeoverSignalIsRaised() {
    var requestId = UUID.randomUUID();
    var user = givenPersonWithCountries();
    given(sanctionAndPepScreener.screeningOutcome(user, Countries.of("EE"))).willReturn(CLEAR);
    given(riskLevels.riskLevel(PERSONAL_CODE)).willReturn(NOT_HIGH_DECIDED_LAST_NIGHT);
    givenChecksRaising(CONTACT_CHANGED);

    service().process(personRequest(requestId));

    verify(redemptionStatusService).changeStatus(requestId, RESERVED, VERIFIED);
    verifyNoInteractions(holdService);
  }

  @Test
  void process_personRequest_namesASingleTakeoverSignalOnAHighRiskHold() {
    var requestId = UUID.randomUUID();
    var user = givenPersonWithCountries();
    given(sanctionAndPepScreener.screeningOutcome(user, Countries.of("EE"))).willReturn(CLEAR);
    given(riskLevels.riskLevel(PERSONAL_CODE)).willReturn(HIGH_DECIDED_LAST_NIGHT);
    givenChecksRaising(CONTACT_CHANGED);

    service().process(personRequest(requestId));

    verify(holdService).holdPayout(requestId, Set.of(HIGH_RISK), Set.of(CONTACT_CHANGED));
  }

  @Test
  void process_personRequest_retriesTwoTakeoverSignalsWhileTheRiskLevelIsUnavailable() {
    var request = personRequest(UUID.randomUUID());
    var user = givenPersonWithCountries();
    given(sanctionAndPepScreener.screeningOutcome(user, Countries.of("EE"))).willReturn(CLEAR);
    willThrow(new RiskLevelUnavailableException("aml-service did not answer"))
        .given(riskLevels)
        .riskLevel(PERSONAL_CODE);
    givenChecksRaising(NEW_IBAN, CONTACT_CHANGED);

    serviceAt(FRIDAY_NOON).process(request);

    verify(redemptionRequestRepository).markVerificationAttempted(request.getId(), FRIDAY_NOON);
    verifyNoInteractions(holdService, redemptionStatusService);
  }

  @Test
  void process_personRequest_holdsForTheTakeoverSignalsTooOnceTheRetryDeadlineHasPassed() {
    var requestId = UUID.randomUUID();
    var user = givenPersonWithCountries();
    given(sanctionAndPepScreener.screeningOutcome(user, Countries.of("EE"))).willReturn(CLEAR);
    willThrow(new RiskLevelUnavailableException("aml-service did not answer"))
        .given(riskLevels)
        .riskLevel(PERSONAL_CODE);
    givenChecksRaising(NEW_IBAN, CONTACT_CHANGED);

    serviceAt(FRIDAY_HALF_PAST_THREE).process(personRequest(requestId));

    verify(holdService)
        .holdPayout(
            requestId,
            Set.of(RISK_LEVEL_UNAVAILABLE, ACCOUNT_TAKEOVER_SIGNALS),
            Set.of(NEW_IBAN, CONTACT_CHANGED));
    verify(redemptionStatusService).changeStatus(requestId, RESERVED, VERIFIED);
  }

  @Test
  void process_legalEntityRequest_holdsAnOnboardedCompanysPayoutWhenTwoTakeoverSignalsAreRaised() {
    var requestId = UUID.randomUUID();
    given(savingsFundOnboardingRepository.isOnboardingCompleted(REGISTRY_CODE, LEGAL_ENTITY))
        .willReturn(true);
    given(riskLevels.isHighRiskCompany(REGISTRY_CODE)).willReturn(false);
    givenChecksRaising(LARGE_PAYOUT, CONTACT_CHANGED);

    service().process(legalEntityRequest(requestId));

    verify(holdService)
        .holdPayout(
            requestId, Set.of(ACCOUNT_TAKEOVER_SIGNALS), Set.of(LARGE_PAYOUT, CONTACT_CHANGED));
    verify(redemptionStatusService).changeStatus(requestId, RESERVED, VERIFIED);
  }

  @Test
  void process_personRequest_freezesASanctionsHitWithoutRunningTheTakeoverChecks() {
    var requestId = UUID.randomUUID();
    var user = givenPersonWithCountries();
    given(sanctionAndPepScreener.screeningOutcome(user, Countries.of("EE")))
        .willReturn(SANCTION_HIT);
    givenATakeoverCheckThatFails();

    service().process(personRequest(requestId));

    verify(holdService).freeze(requestId);
  }

  @Test
  void process_legalEntityRequest_freezesACompanySanctionWithoutRunningTheTakeoverChecks() {
    var requestId = UUID.randomUUID();
    given(savingsFundOnboardingRepository.isOnboardingCompleted(REGISTRY_CODE, LEGAL_ENTITY))
        .willReturn(false);
    given(legalEntityScreener.screenLatest(REGISTRY_CODE))
        .willReturn(List.of(new KybCheck(COMPANY_SANCTION, false, Map.of())));
    givenATakeoverCheckThatFails();

    service().process(legalEntityRequest(requestId));

    verify(holdService).freeze(requestId);
  }

  @Test
  void
      process_personRequest_holdsThePayoutWhenRequestedFromAnotherCountryThanTheRequesterLivesIn() {
    var requestId = UUID.randomUUID();
    givenAClearPersonWhoIsNotHighRisk();
    given(residenceHistoryRepository.findByUserId(1L)).willReturn(livingIn("EE"));

    service().process(personRequest(requestId, FROM_FINLAND));

    verify(holdService).holdPayout(requestId, Set.of(REQUEST_FROM_ANOTHER_COUNTRY), Set.of());
    verify(redemptionStatusService).changeStatus(requestId, RESERVED, VERIFIED);
  }

  @Test
  void process_personRequest_verifiesWithoutAHoldWhenRequestedFromTheCountryTheRequesterLivesIn() {
    var requestId = UUID.randomUUID();
    givenAClearPersonWhoIsNotHighRisk();
    given(residenceHistoryRepository.findByUserId(1L)).willReturn(livingIn("EE"));

    service().process(personRequest(requestId, FROM_ESTONIA));

    verify(redemptionStatusService).changeStatus(requestId, RESERVED, VERIFIED);
    verifyNoInteractions(holdService);
  }

  @Test
  void
      process_personRequest_verifiesARequestMadeBeforeItsOriginWasRecordedWithoutLookingForCountries() {
    var requestId = UUID.randomUUID();
    givenAClearPersonWhoIsNotHighRisk();

    service().process(personRequest(requestId));

    verify(redemptionStatusService).changeStatus(requestId, RESERVED, VERIFIED);
    verify(residenceHistoryRepository, never()).findByUserId(any());
    verifyNoInteractions(holdService);
  }

  @Test
  void process_personRequest_holdsThePayoutForEveryReasonWhenAHighRiskPartyRequestsFromAbroad() {
    var requestId = UUID.randomUUID();
    var user = givenPersonWithCountries();
    given(sanctionAndPepScreener.screeningOutcome(user, Countries.of("EE"))).willReturn(CLEAR);
    given(riskLevels.riskLevel(PERSONAL_CODE)).willReturn(HIGH_DECIDED_LAST_NIGHT);
    given(residenceHistoryRepository.findByUserId(1L)).willReturn(livingIn("EE"));

    service().process(personRequest(requestId, FROM_FINLAND));

    verify(holdService)
        .holdPayout(requestId, Set.of(HIGH_RISK, REQUEST_FROM_ANOTHER_COUNTRY), Set.of());
    verify(redemptionStatusService).changeStatus(requestId, RESERVED, VERIFIED);
  }

  @Test
  void process_personRequest_holdsARequestFromAbroadWithASingleTakeoverSignalForTheCountryAlone() {
    var requestId = UUID.randomUUID();
    givenAClearPersonWhoIsNotHighRisk();
    given(residenceHistoryRepository.findByUserId(1L)).willReturn(livingIn("EE"));
    givenChecksRaising(NEW_IBAN);

    service().process(personRequest(requestId, FROM_FINLAND));

    verify(holdService)
        .holdPayout(requestId, Set.of(REQUEST_FROM_ANOTHER_COUNTRY), Set.of(NEW_IBAN));
    verify(redemptionStatusService).changeStatus(requestId, RESERVED, VERIFIED);
  }

  @Test
  void process_personRequest_holdsARequestFromAbroadWithTwoTakeoverSignalsForBoth() {
    var requestId = UUID.randomUUID();
    givenAClearPersonWhoIsNotHighRisk();
    given(residenceHistoryRepository.findByUserId(1L)).willReturn(livingIn("EE"));
    givenChecksRaising(LARGE_PAYOUT, NEW_IBAN);

    service().process(personRequest(requestId, FROM_FINLAND));

    verify(holdService)
        .holdPayout(
            requestId,
            Set.of(ACCOUNT_TAKEOVER_SIGNALS, REQUEST_FROM_ANOTHER_COUNTRY),
            Set.of(LARGE_PAYOUT, NEW_IBAN));
    verify(redemptionStatusService).changeStatus(requestId, RESERVED, VERIFIED);
  }

  @Test
  void process_personRequest_retriesARequestFromAbroadWhileTheRiskLevelIsUnavailable() {
    var request = personRequest(UUID.randomUUID(), FROM_FINLAND);
    var user = givenPersonWithCountries();
    given(sanctionAndPepScreener.screeningOutcome(user, Countries.of("EE"))).willReturn(CLEAR);
    willThrow(new RiskLevelUnavailableException("aml-service did not answer"))
        .given(riskLevels)
        .riskLevel(PERSONAL_CODE);
    given(residenceHistoryRepository.findByUserId(1L)).willReturn(livingIn("EE"));

    serviceAt(FRIDAY_NOON).process(request);

    verify(redemptionRequestRepository).markVerificationAttempted(request.getId(), FRIDAY_NOON);
    verifyNoInteractions(holdService, redemptionStatusService);
  }

  @Test
  void
      process_personRequest_holdsARequestFromAbroadForBothReasonsWhenNoRiskLevelCameByTheDeadline() {
    var requestId = UUID.randomUUID();
    var user = givenPersonWithCountries();
    given(sanctionAndPepScreener.screeningOutcome(user, Countries.of("EE"))).willReturn(CLEAR);
    willThrow(new RiskLevelUnavailableException("aml-service did not answer"))
        .given(riskLevels)
        .riskLevel(PERSONAL_CODE);
    given(residenceHistoryRepository.findByUserId(1L)).willReturn(livingIn("EE"));

    serviceAt(FRIDAY_HALF_PAST_THREE).process(personRequest(requestId, FROM_FINLAND));

    verify(holdService)
        .holdPayout(
            requestId, Set.of(RISK_LEVEL_UNAVAILABLE, REQUEST_FROM_ANOTHER_COUNTRY), Set.of());
    verify(redemptionStatusService).changeStatus(requestId, RESERVED, VERIFIED);
  }

  @Test
  void process_personRequest_freezesARequestFromAbroadOnASanctionsHit() {
    var requestId = UUID.randomUUID();
    var user = givenPersonWithCountries();
    given(sanctionAndPepScreener.screeningOutcome(user, Countries.of("EE")))
        .willReturn(SANCTION_HIT);

    service().process(personRequest(requestId, FROM_FINLAND));

    verify(holdService).freeze(requestId);
    verify(holdService, never()).holdPayout(any(), any(), any());
    verifyNoInteractions(redemptionStatusService);
  }

  @Test
  void process_personRequest_freezesASanctionsHitFromAbroadWithoutLookingUpTheResidence() {
    var requestId = UUID.randomUUID();
    var user = givenPersonWithCountries();
    given(sanctionAndPepScreener.screeningOutcome(user, Countries.of("EE")))
        .willReturn(SANCTION_HIT);
    givenAResidenceLookupThatFails();

    service().process(personRequest(requestId, FROM_FINLAND));

    verify(holdService).freeze(requestId);
  }

  @Test
  void process_legalEntityRequest_freezesACompanySanctionFromAbroadWithoutLookingUpTheResidence() {
    var requestId = UUID.randomUUID();
    given(savingsFundOnboardingRepository.isOnboardingCompleted(REGISTRY_CODE, LEGAL_ENTITY))
        .willReturn(false);
    given(legalEntityScreener.screenLatest(REGISTRY_CODE))
        .willReturn(List.of(new KybCheck(COMPANY_SANCTION, false, Map.of())));
    givenAResidenceLookupThatFails();

    service().process(legalEntityRequest(requestId, FROM_FINLAND));

    verify(holdService).freeze(requestId);
  }

  @Test
  void process_legalEntityRequest_holdsThePayoutWhenTheBoardMemberRequestsFromAbroad() {
    var requestId = UUID.randomUUID();
    givenAnOnboardedCompanyThatIsNotHighRisk();
    given(residenceHistoryRepository.findByUserId(BOARD_MEMBER_USER_ID)).willReturn(livingIn("EE"));

    service().process(legalEntityRequest(requestId, FROM_FINLAND));

    verify(holdService).holdPayout(requestId, Set.of(REQUEST_FROM_ANOTHER_COUNTRY), Set.of());
    verify(redemptionStatusService).changeStatus(requestId, RESERVED, VERIFIED);
  }

  private void givenATakeoverCheckThatFails() {
    takeoverSignalChecks =
        List.of(
            _ -> {
              throw new IllegalStateException("Ledger unavailable");
            });
  }

  private void givenChecksRaising(TakeoverSignal... signals) {
    takeoverSignalChecks =
        Arrays.stream(signals)
            .<TakeoverSignalCheck>map(signal -> _ -> Optional.of(signal))
            .toList();
  }

  private void givenAResidenceLookupThatFails() {
    lenient()
        .doThrow(new IllegalStateException("Survey store unavailable"))
        .when(residenceHistoryRepository)
        .findByUserId(any());
  }

  private static ResidenceHistory livingIn(String countryCode) {
    return new ResidenceHistory(
        List.of(
            new ResidenceDeclaration(THURSDAY_EVENING.minus(Duration.ofDays(400)), countryCode)));
  }

  private User givenPersonWithCountries() {
    var user = sampleUser().id(1L).personalCode(PERSONAL_CODE).build();
    given(userService.findByPersonalCode(PERSONAL_CODE)).willReturn(Optional.of(user));
    given(kycCountryService.getCountries(1L)).willReturn(Optional.of(Countries.of("EE")));
    return user;
  }

  private void givenAClearPersonWhoIsNotHighRisk() {
    var user = givenPersonWithCountries();
    given(sanctionAndPepScreener.screeningOutcome(user, Countries.of("EE"))).willReturn(CLEAR);
    given(riskLevels.riskLevel(PERSONAL_CODE)).willReturn(NOT_HIGH_DECIDED_LAST_NIGHT);
  }

  private void givenAnOnboardedCompanyThatIsNotHighRisk() {
    given(savingsFundOnboardingRepository.isOnboardingCompleted(REGISTRY_CODE, LEGAL_ENTITY))
        .willReturn(true);
    given(riskLevels.isHighRiskCompany(REGISTRY_CODE)).willReturn(false);
  }

  private static RedemptionRequest personRequest(UUID requestId) {
    return personRequestFixture(requestId).build();
  }

  private static RedemptionRequest personRequest(UUID requestId, ClientOrigin origin) {
    return personRequestFixture(requestId).requestOrigin(origin).build();
  }

  private static RedemptionRequestBuilder personRequestFixture(UUID requestId) {
    return redemptionRequestFixture()
        .id(requestId)
        .userId(1L)
        .partyType(PERSON)
        .partyCode(PERSONAL_CODE)
        .requestedAt(THURSDAY_EVENING);
  }

  private static RedemptionRequest legalEntityRequest(UUID requestId) {
    return legalEntityRequestFixture(requestId).build();
  }

  private static RedemptionRequest legalEntityRequest(UUID requestId, ClientOrigin origin) {
    return legalEntityRequestFixture(requestId).requestOrigin(origin).build();
  }

  private static RedemptionRequestBuilder legalEntityRequestFixture(UUID requestId) {
    return redemptionRequestFixture()
        .id(requestId)
        .userId(BOARD_MEMBER_USER_ID)
        .partyType(LEGAL_ENTITY)
        .partyCode(REGISTRY_CODE)
        .requestedAt(THURSDAY_EVENING);
  }
}
