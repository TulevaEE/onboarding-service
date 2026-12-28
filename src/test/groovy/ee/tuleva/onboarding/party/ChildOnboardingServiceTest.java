package ee.tuleva.onboarding.party;

import static ee.tuleva.onboarding.auth.AuthenticatedPersonFixture.sampleAuthenticatedPersonNonMember;
import static ee.tuleva.onboarding.event.TrackableEventType.MINOR_CUSTODY_VERIFICATION;
import static ee.tuleva.onboarding.party.ChildOnboardingService.CUSTODY_MAX_AGE;
import static ee.tuleva.onboarding.party.CustodyVerification.Outcome.NO_CUSTODY;
import static ee.tuleva.onboarding.party.CustodyVerification.Outcome.OK;
import static ee.tuleva.onboarding.party.RepresentationType.GUARDIAN;
import static ee.tuleva.onboarding.populationregister.CustodyRight.Type.PROPERTY_CUSTODY;
import static ee.tuleva.onboarding.populationregister.CustodyValidity.VALID;
import static ee.tuleva.onboarding.populationregister.PopulationRegisterPerson.Status.ALIVE;
import static ee.tuleva.onboarding.populationregister.PopulationRegisterPerson.Status.INACTIVE;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

import ee.tuleva.onboarding.aml.AmlService;
import ee.tuleva.onboarding.aml.SanctionAndPepScreener;
import ee.tuleva.onboarding.auth.principal.AuthenticatedPerson;
import ee.tuleva.onboarding.auth.principal.PersonImpl;
import ee.tuleva.onboarding.country.Countries;
import ee.tuleva.onboarding.event.TrackableEvent;
import ee.tuleva.onboarding.populationregister.CustodyRight;
import ee.tuleva.onboarding.populationregister.PersonWithFullCitizenships;
import ee.tuleva.onboarding.populationregister.PopulationRegisterPerson;
import ee.tuleva.onboarding.populationregister.PopulationRegisterResult;
import ee.tuleva.onboarding.user.NameChangeBasis;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.context.ApplicationEventPublisher;

@ExtendWith(MockitoExtension.class)
class ChildOnboardingServiceTest {

  private static final String PARENT = "38812121215";
  private static final String CHILD = "61506150006";
  private static final String ADULT = "39912310015";

  @Mock private CustodyVerificationService custodyVerificationService;
  @Mock private ParentChildLinkRegistrationService parentChildLinkRegistrationService;
  @Mock private ChildSavingsOnboarding childSavingsOnboarding;
  @Mock private AmlService amlService;
  @Mock private SanctionAndPepScreener sanctionAndPepScreener;
  @Mock private ApplicationEventPublisher applicationEventPublisher;
  @Mock private ParentChildLinkService parentChildLinkService;

  private final Clock clock = Clock.fixed(Instant.parse("2026-05-22T00:00:00Z"), ZoneOffset.UTC);

  private ChildOnboardingService service;

  @BeforeEach
  void setUp() {
    service =
        new ChildOnboardingService(
            custodyVerificationService,
            parentChildLinkRegistrationService,
            childSavingsOnboarding,
            amlService,
            sanctionAndPepScreener,
            applicationEventPublisher,
            parentChildLinkService,
            clock);
  }

  private final AuthenticatedPerson parent = sampleAuthenticatedPersonNonMember().build();

  private final PopulationRegisterPerson child =
      new PopulationRegisterPerson(
          CHILD,
          "MARI",
          "MAASIKAS",
          LocalDate.of(2015, 6, 15),
          ALIVE,
          "EE",
          List.of("EE"),
          List.of());

  private static final String CUSTODY_MESSAGE_ID = "11111111-1111-1111-1111-111111111111";

  @Test
  void findEligibleChildren_returnsChildrenWithAssetManagementCustodyIncludingNames() {
    given(
            custodyVerificationService.findChildrenWithAssetManagementCustody(
                PARENT, CUSTODY_MAX_AGE))
        .willReturn(
            List.of(new CustodyRight(CHILD, PROPERTY_CUSTODY, VALID, ALIVE, "Mari", "Maasikas")));

    assertThat(service.findEligibleChildren(parent))
        .containsExactly(new EligibleChild(CHILD, "Mari", "Maasikas", false));
  }

  @Test
  void findEligibleChildren_excludesChildrenWhoAreNoLongerMinors() {
    given(
            custodyVerificationService.findChildrenWithAssetManagementCustody(
                PARENT, CUSTODY_MAX_AGE))
        .willReturn(
            List.of(
                new CustodyRight(CHILD, PROPERTY_CUSTODY, VALID, ALIVE, "Mari", "Maasikas"),
                new CustodyRight(ADULT, PROPERTY_CUSTODY, VALID, ALIVE, "Jüri", "Tamm")));

    assertThat(service.findEligibleChildren(parent))
        .containsExactly(new EligibleChild(CHILD, "Mari", "Maasikas", false));
  }

  @Test
  void findEligibleChildren_marksChildrenWhoHaveAlreadyBeenOnboarded() {
    var secondChild = "61001010000";
    given(
            custodyVerificationService.findChildrenWithAssetManagementCustody(
                PARENT, CUSTODY_MAX_AGE))
        .willReturn(
            List.of(
                new CustodyRight(CHILD, PROPERTY_CUSTODY, VALID, ALIVE, "Mari", "Maasikas"),
                new CustodyRight(secondChild, PROPERTY_CUSTODY, VALID, ALIVE, "Jüri", "Tamm")));
    given(childSavingsOnboarding.isCompleted((CHILD))).willReturn(true);

    assertThat(service.findEligibleChildren(parent))
        .containsExactly(
            new EligibleChild(CHILD, "Mari", "Maasikas", true),
            new EligibleChild(secondChild, "Jüri", "Tamm", false));
  }

  @Test
  void findEligibleChildren_doesNotMarkChildrenWhoseOnboardingIsNotCompleted() {
    given(
            custodyVerificationService.findChildrenWithAssetManagementCustody(
                PARENT, CUSTODY_MAX_AGE))
        .willReturn(
            List.of(new CustodyRight(CHILD, PROPERTY_CUSTODY, VALID, ALIVE, "Mari", "Maasikas")));
    given(childSavingsOnboarding.isCompleted((CHILD))).willReturn(false);

    assertThat(service.findEligibleChildren(parent))
        .containsExactly(new EligibleChild(CHILD, "Mari", "Maasikas", false));
  }

  @Test
  void verifiedCustody_createsLinkSeedsOnboardingRecordsCheckReturnsChild() {
    var evidence =
        Map.<String, Object>of(
            "outcome",
            "OK",
            "childPersonalCode",
            CHILD,
            "custodyType",
            "PROPERTY_CUSTODY",
            "custodyResponseMessageId",
            CUSTODY_MESSAGE_ID);
    given(custodyVerificationService.verify(PARENT, CHILD, CUSTODY_MAX_AGE))
        .willReturn(new CustodyVerification(OK, child, evidence));
    given(custodyVerificationService.fetchGuardianIfAvailable(PARENT, CUSTODY_MAX_AGE))
        .willReturn(guardianWith("EE"));

    ChildOnboardingResult result = service.onboardChild(parent, CHILD);

    assertThat(result.verified()).isTrue();
    assertThat(result.firstName()).isEqualTo("MARI");
    assertThat(result.lastName()).isEqualTo("MAASIKAS");
    assertThat(result.dateOfBirth()).isEqualTo(LocalDate.of(2015, 6, 15));
    verify(parentChildLinkRegistrationService)
        .register(PARENT, CHILD, "MARI", "MAASIKAS", NameChangeBasis.populationRegister());
    verify(childSavingsOnboarding).seedIfAbsent(CHILD);
    var expectedEvidence = new LinkedHashMap<String, Object>(evidence);
    expectedEvidence.put("citizenship", "EE");
    expectedEvidence.put("citizenships", List.of("EE"));
    expectedEvidence.put("guardianPersonalCode", PARENT);
    expectedEvidence.put("guardianCitizenship", "EE");
    expectedEvidence.put("guardianCitizenships", List.of("EE"));
    verify(amlService).addCustodyRightCheck(CHILD, true, expectedEvidence);
    verify(applicationEventPublisher)
        .publishEvent(new TrackableEvent(parent, MINOR_CUSTODY_VERIFICATION, evidence));
  }

  @Test
  void verifiedCustody_screensTheChildForSanctionsAndPepUsingRegisterCitizenship() {
    var evidence = Map.<String, Object>of("outcome", "OK", "childPersonalCode", CHILD);
    given(custodyVerificationService.verify(PARENT, CHILD, CUSTODY_MAX_AGE))
        .willReturn(new CustodyVerification(OK, child, evidence));

    service.onboardChild(parent, CHILD);

    verify(sanctionAndPepScreener)
        .addSanctionAndPepCheckIfMissing(
            new PersonImpl(CHILD, "MARI", "MAASIKAS"), Countries.of("EE"));
  }

  @Test
  void verifiedCustody_screensTheGuardianForSanctionsAndPepUsingRegisterCitizenship() {
    var evidence = Map.<String, Object>of("outcome", "OK", "childPersonalCode", CHILD);
    given(custodyVerificationService.verify(PARENT, CHILD, CUSTODY_MAX_AGE))
        .willReturn(new CustodyVerification(OK, child, evidence));
    given(custodyVerificationService.fetchGuardianIfAvailable(PARENT, CUSTODY_MAX_AGE))
        .willReturn(guardianWith("RU"));

    service.onboardChild(parent, CHILD);

    verify(sanctionAndPepScreener)
        .addSanctionAndPepCheckIfMissing(
            new PersonImpl(PARENT, "Jordan", "Valdma"), Countries.of("RU"));
    var expectedEvidence = new LinkedHashMap<String, Object>(evidence);
    expectedEvidence.put("citizenship", "EE");
    expectedEvidence.put("citizenships", List.of("EE"));
    expectedEvidence.put("guardianPersonalCode", PARENT);
    expectedEvidence.put("guardianCitizenship", "RU");
    expectedEvidence.put("guardianCitizenships", List.of("RU"));
    verify(amlService).addCustodyRightCheck(CHILD, true, expectedEvidence);
  }

  @Test
  void verifiedCustody_recordsAndScreensByEveryCitizenshipOfTheGuardian() {
    var evidence = Map.<String, Object>of("outcome", "OK", "childPersonalCode", CHILD);
    given(custodyVerificationService.verify(PARENT, CHILD, CUSTODY_MAX_AGE))
        .willReturn(new CustodyVerification(OK, child, evidence));
    given(custodyVerificationService.fetchGuardianIfAvailable(PARENT, CUSTODY_MAX_AGE))
        .willReturn(guardianWith("EE", "FI"));

    service.onboardChild(parent, CHILD);

    var expectedEvidence = new LinkedHashMap<String, Object>(evidence);
    expectedEvidence.put("citizenship", "EE");
    expectedEvidence.put("citizenships", List.of("EE"));
    expectedEvidence.put("guardianPersonalCode", PARENT);
    expectedEvidence.put("guardianCitizenship", "EE");
    expectedEvidence.put("guardianCitizenships", List.of("EE", "FI"));
    verify(amlService).addCustodyRightCheck(CHILD, true, expectedEvidence);
    verify(sanctionAndPepScreener)
        .addSanctionAndPepCheckIfMissing(
            new PersonImpl(PARENT, "Jordan", "Valdma"), Countries.of("EE", "FI"));
  }

  @Test
  void verifiedCustody_recordsOnlyTheMainCitizenshipWithoutAFullListAndScreensByEveryKnownOne() {
    var evidence = Map.<String, Object>of("outcome", "OK", "childPersonalCode", CHILD);
    given(custodyVerificationService.verify(PARENT, CHILD, CUSTODY_MAX_AGE))
        .willReturn(new CustodyVerification(OK, child, evidence));
    given(custodyVerificationService.fetchGuardianIfAvailable(PARENT, CUSTODY_MAX_AGE))
        .willReturn(guardianWithoutAFullList("EE", "FI"));

    service.onboardChild(parent, CHILD);

    var expectedEvidence = new LinkedHashMap<String, Object>(evidence);
    expectedEvidence.put("citizenship", "EE");
    expectedEvidence.put("citizenships", List.of("EE"));
    expectedEvidence.put("guardianPersonalCode", PARENT);
    expectedEvidence.put("guardianCitizenship", "EE");
    verify(amlService).addCustodyRightCheck(CHILD, true, expectedEvidence);
    verify(sanctionAndPepScreener)
        .addSanctionAndPepCheckIfMissing(
            new PersonImpl(PARENT, "Jordan", "Valdma"), Countries.of("EE", "FI"));
  }

  @Test
  void verifiedCustody_recordsNoMainCitizenshipWhenTheRegisterNamesNone() {
    var evidence = Map.<String, Object>of("outcome", "OK", "childPersonalCode", CHILD);
    given(custodyVerificationService.verify(PARENT, CHILD, CUSTODY_MAX_AGE))
        .willReturn(new CustodyVerification(OK, child, evidence));
    given(custodyVerificationService.fetchGuardianIfAvailable(PARENT, CUSTODY_MAX_AGE))
        .willReturn(
            new PersonWithFullCitizenships(
                new PopulationRegisterPerson(
                    PARENT,
                    "GUARDIAN",
                    "PERSON",
                    LocalDate.of(1988, 12, 12),
                    ALIVE,
                    null,
                    List.of(),
                    List.of()),
                null));

    service.onboardChild(parent, CHILD);

    var expectedEvidence = new LinkedHashMap<String, Object>(evidence);
    expectedEvidence.put("citizenship", "EE");
    expectedEvidence.put("citizenships", List.of("EE"));
    expectedEvidence.put("guardianPersonalCode", PARENT);
    verify(amlService).addCustodyRightCheck(CHILD, true, expectedEvidence);
  }

  @Test
  void verifiedCustody_screensTheGuardianEvenWhenTheirCitizenshipIsUnknown() {
    var evidence = Map.<String, Object>of("outcome", "OK", "childPersonalCode", CHILD);
    given(custodyVerificationService.verify(PARENT, CHILD, CUSTODY_MAX_AGE))
        .willReturn(new CustodyVerification(OK, child, evidence));
    given(custodyVerificationService.fetchGuardianIfAvailable(PARENT, CUSTODY_MAX_AGE))
        .willReturn(null);

    service.onboardChild(parent, CHILD);

    verify(sanctionAndPepScreener)
        .addSanctionAndPepCheckIfMissing(
            new PersonImpl(PARENT, "Jordan", "Valdma"), Countries.<String>of());
  }

  @Test
  void verifiedCustody_screensTheChildEvenWhenTheRegisterReportsNoCitizenship() {
    var childWithoutCitizenship =
        new PopulationRegisterPerson(
            CHILD,
            "MARI",
            "MAASIKAS",
            LocalDate.of(2015, 6, 15),
            ALIVE,
            null,
            List.of(),
            List.of());
    var evidence = Map.<String, Object>of("outcome", "OK", "childPersonalCode", CHILD);
    given(custodyVerificationService.verify(PARENT, CHILD, CUSTODY_MAX_AGE))
        .willReturn(new CustodyVerification(OK, childWithoutCitizenship, evidence));

    service.onboardChild(parent, CHILD);

    verify(sanctionAndPepScreener)
        .addSanctionAndPepCheckIfMissing(
            new PersonImpl(CHILD, "MARI", "MAASIKAS"), Countries.<String>of());
    var expectedEvidence = new LinkedHashMap<String, Object>(evidence);
    expectedEvidence.put("citizenships", List.of());
    expectedEvidence.put("guardianPersonalCode", PARENT);
    verify(amlService).addCustodyRightCheck(CHILD, true, expectedEvidence);
  }

  @Test
  void unverifiedCustody_doesNotScreenTheChild() {
    var evidence = Map.<String, Object>of("outcome", "NO_CUSTODY", "childPersonalCode", CHILD);
    given(custodyVerificationService.verify(PARENT, CHILD, CUSTODY_MAX_AGE))
        .willReturn(new CustodyVerification(NO_CUSTODY, null, evidence));

    service.onboardChild(parent, CHILD);

    verify(sanctionAndPepScreener, never()).addSanctionAndPepCheckIfMissing(any(), any());
  }

  @Test
  void verifiedCustody_publishesChildOnboardedEventToCaptureCoParentsAfterCommit() {
    var evidence =
        Map.<String, Object>of(
            "outcome", "OK", "childPersonalCode", CHILD, "custodyType", "PROPERTY_CUSTODY");
    given(custodyVerificationService.verify(PARENT, CHILD, CUSTODY_MAX_AGE))
        .willReturn(new CustodyVerification(OK, child, evidence));

    service.onboardChild(parent, CHILD);

    verify(parentChildLinkRegistrationService)
        .register(PARENT, CHILD, "MARI", "MAASIKAS", NameChangeBasis.populationRegister());
    verify(applicationEventPublisher)
        .publishEvent(new ChildOnboardedEvent(PARENT, CHILD, "MARI", "MAASIKAS"));
  }

  @Test
  void unverifiedCustody_recordsFailedCheckReturnsUnderReviewWithoutCreatingLink() {
    var evidence =
        Map.<String, Object>of(
            "outcome",
            "NO_CUSTODY",
            "childPersonalCode",
            CHILD,
            "custodyResponseMessageId",
            CUSTODY_MESSAGE_ID);
    given(custodyVerificationService.verify(PARENT, CHILD, CUSTODY_MAX_AGE))
        .willReturn(CustodyVerification.notVerified(NO_CUSTODY, evidence));

    ChildOnboardingResult result = service.onboardChild(parent, CHILD);

    assertThat(result.verified()).isFalse();
    assertThat(result.firstName()).isNull();
    verify(amlService).addCustodyRightCheck(CHILD, false, evidence);
    verify(parentChildLinkRegistrationService, never()).register(any(), any(), any(), any(), any());
    verify(childSavingsOnboarding, never()).seedIfAbsent(any());
    verify(applicationEventPublisher)
        .publishEvent(new TrackableEvent(parent, MINOR_CUSTODY_VERIFICATION, evidence));
  }

  @Test
  void verifiedCustody_screensTheChildAgainstEveryCitizenshipNotOnlyTheMainOne() {
    var dualCitizenChild =
        new PopulationRegisterPerson(
            CHILD,
            "MARI",
            "MAASIKAS",
            LocalDate.of(2015, 6, 15),
            ALIVE,
            "EE",
            List.of("EE", "RU"),
            List.of());
    var evidence = Map.<String, Object>of("outcome", "OK", "childPersonalCode", CHILD);
    given(custodyVerificationService.verify(PARENT, CHILD, CUSTODY_MAX_AGE))
        .willReturn(new CustodyVerification(OK, dualCitizenChild, evidence));

    service.onboardChild(parent, CHILD);

    verify(sanctionAndPepScreener)
        .addSanctionAndPepCheckIfMissing(
            new PersonImpl(CHILD, "MARI", "MAASIKAS"), Countries.of("EE", "RU"));
  }

  @Test
  void verifiedCustody_recordsEveryCitizenshipInTheCustodyEvidence() {
    var dualCitizenChild =
        new PopulationRegisterPerson(
            CHILD,
            "MARI",
            "MAASIKAS",
            LocalDate.of(2015, 6, 15),
            ALIVE,
            "EE",
            List.of("EE", "RU"),
            List.of());
    var evidence = Map.<String, Object>of("outcome", "OK", "childPersonalCode", CHILD);
    given(custodyVerificationService.verify(PARENT, CHILD, CUSTODY_MAX_AGE))
        .willReturn(new CustodyVerification(OK, dualCitizenChild, evidence));

    service.onboardChild(parent, CHILD);

    var expected = new LinkedHashMap<String, Object>(evidence);
    expected.put("citizenship", "EE");
    expected.put("citizenships", List.of("EE", "RU"));
    expected.put("guardianPersonalCode", PARENT);
    verify(amlService).addCustodyRightCheck(CHILD, true, expected);
  }

  private static final UUID GUARDIAN_LINK_ID =
      UUID.fromString("22222222-2222-2222-2222-222222222222");
  private static final UUID WARD_MESSAGE_ID =
      UUID.fromString("33333333-3333-3333-3333-333333333333");

  private final ParentChildLink guardianship =
      ParentChildLink.builder()
          .id(GUARDIAN_LINK_ID)
          .parentPersonalCode(PARENT)
          .childPersonalCode(ADULT)
          .relationshipType(GUARDIAN)
          .validUntil(LocalDate.of(2029, 3, 31))
          .build();

  private final PopulationRegisterPerson ward =
      new PopulationRegisterPerson(
          ADULT,
          "WARD",
          "PERSON",
          LocalDate.of(1999, 12, 31),
          ALIVE,
          "EE",
          List.of("EE", "FI"),
          List.of());

  private final PopulationRegisterPerson deceasedWard =
      new PopulationRegisterPerson(
          ADULT,
          "WARD",
          "PERSON",
          LocalDate.of(1999, 12, 31),
          INACTIVE,
          "EE",
          List.of("EE"),
          List.of());

  private static PersonWithFullCitizenships guardianWith(String... citizenships) {
    return new PersonWithFullCitizenships(registeredGuardian(citizenships), List.of(citizenships));
  }

  private static PersonWithFullCitizenships guardianWithoutAFullList(String... citizenships) {
    return new PersonWithFullCitizenships(registeredGuardian(citizenships), null);
  }

  private static PopulationRegisterPerson registeredGuardian(String... citizenships) {
    return new PopulationRegisterPerson(
        PARENT,
        "GUARDIAN",
        "PERSON",
        LocalDate.of(1988, 12, 12),
        ALIVE,
        citizenships[0],
        List.of(citizenships),
        List.of());
  }

  private void givenAnActiveGuardianshipOf(PopulationRegisterPerson registeredWard) {
    given(parentChildLinkService.findActiveGuardianship(PARENT, ADULT))
        .willReturn(Optional.of(guardianship));
    given(custodyVerificationService.fetchWard(PARENT, ADULT, CUSTODY_MAX_AGE))
        .willReturn(new PopulationRegisterResult<>(registeredWard, WARD_MESSAGE_ID));
  }

  @Test
  void activeGuardianship_verifiesTheWardFromTheRegisterIdentityWithoutAskingForCustody() {
    givenAnActiveGuardianshipOf(ward);

    ChildOnboardingResult result = service.onboardChild(parent, ADULT);

    assertThat(result)
        .isEqualTo(new ChildOnboardingResult(true, "WARD", "PERSON", LocalDate.of(1999, 12, 31)));
    verify(custodyVerificationService, never()).verify(any(), any(), any());
    verify(custodyVerificationService, never()).verifyFresh(any(), any(), any());
  }

  @Test
  void activeGuardianship_recordsASuccessfulCustodyCheckWithTheWardsRegisterCitizenships() {
    givenAnActiveGuardianshipOf(ward);
    given(custodyVerificationService.fetchGuardianIfAvailable(PARENT, CUSTODY_MAX_AGE))
        .willReturn(guardianWith("EE"));

    service.onboardChild(parent, ADULT);

    verify(amlService)
        .addCustodyRightCheck(
            ADULT,
            true,
            Map.of(
                "outcome",
                "GUARDIAN_LINK",
                "childPersonalCode",
                ADULT,
                "guardianPersonalCode",
                PARENT,
                "guardianCitizenship",
                "EE",
                "guardianCitizenships",
                List.of("EE"),
                "guardianLinkId",
                GUARDIAN_LINK_ID.toString(),
                "guardianLinkValidUntil",
                "2029-03-31",
                "childResponseMessageId",
                WARD_MESSAGE_ID.toString(),
                "citizenship",
                "EE",
                "citizenships",
                List.of("EE", "FI")));
  }

  @Test
  void activeGuardianship_recordsTheCustodyCheckWithoutGuardianCitizenshipWhenItIsUnknown() {
    givenAnActiveGuardianshipOf(ward);
    given(custodyVerificationService.fetchGuardianIfAvailable(PARENT, CUSTODY_MAX_AGE))
        .willReturn(null);

    service.onboardChild(parent, ADULT);

    verify(amlService)
        .addCustodyRightCheck(
            ADULT,
            true,
            Map.of(
                "outcome",
                "GUARDIAN_LINK",
                "childPersonalCode",
                ADULT,
                "guardianPersonalCode",
                PARENT,
                "guardianLinkId",
                GUARDIAN_LINK_ID.toString(),
                "guardianLinkValidUntil",
                "2029-03-31",
                "childResponseMessageId",
                WARD_MESSAGE_ID.toString(),
                "citizenship",
                "EE",
                "citizenships",
                List.of("EE", "FI")));
  }

  @Test
  void activeGuardianship_seedsTheWardsOnboardingAndScreensBothWithTheirRegisterCitizenships() {
    givenAnActiveGuardianshipOf(ward);
    given(custodyVerificationService.fetchGuardianIfAvailable(PARENT, CUSTODY_MAX_AGE))
        .willReturn(guardianWith("RU"));

    service.onboardChild(parent, ADULT);

    verify(childSavingsOnboarding).seedIfAbsent(ADULT);
    verify(sanctionAndPepScreener)
        .addSanctionAndPepCheckIfMissing(
            new PersonImpl(ADULT, "WARD", "PERSON"), Countries.of("EE", "FI"));
    verify(sanctionAndPepScreener)
        .addSanctionAndPepCheckIfMissing(
            new PersonImpl(PARENT, "Jordan", "Valdma"), Countries.of("RU"));
  }

  @Test
  void activeGuardianship_neitherRegistersALegalRepresentationNorPublishesAnyEvent() {
    givenAnActiveGuardianshipOf(ward);

    service.onboardChild(parent, ADULT);

    verify(parentChildLinkRegistrationService, never()).register(any(), any(), any(), any(), any());
    verifyNoInteractions(applicationEventPublisher);
  }

  @Test
  void activeGuardianshipOfAWardTheRegisterReportsNotAlive_recordsAFailedCustodyCheckForReview() {
    givenAnActiveGuardianshipOf(deceasedWard);

    ChildOnboardingResult result = service.onboardChild(parent, ADULT);

    assertThat(result).isEqualTo(ChildOnboardingResult.underReview());
    verify(amlService)
        .addCustodyRightCheck(
            ADULT,
            false,
            Map.of(
                "outcome",
                "CHILD_NOT_ALIVE",
                "childPersonalCode",
                ADULT,
                "guardianLinkId",
                GUARDIAN_LINK_ID.toString(),
                "guardianLinkValidUntil",
                "2029-03-31",
                "childResponseMessageId",
                WARD_MESSAGE_ID.toString()));
  }

  @Test
  void activeGuardianshipOfAWardTheRegisterReportsNotAlive_neitherSeedsNorScreensNorPublishes() {
    givenAnActiveGuardianshipOf(deceasedWard);

    service.onboardChild(parent, ADULT);

    verifyNoInteractions(childSavingsOnboarding, sanctionAndPepScreener, applicationEventPublisher);
    verify(custodyVerificationService, never()).fetchGuardianIfAvailable(any(), any());
  }

  @Test
  void guardianOfAMinor_verifiesCustodyInThePopulationRegisterWithoutConsultingGuardianLinks() {
    var evidence = Map.<String, Object>of("outcome", "OK", "childPersonalCode", CHILD);
    given(custodyVerificationService.verify(PARENT, CHILD, CUSTODY_MAX_AGE))
        .willReturn(new CustodyVerification(OK, child, evidence));

    ChildOnboardingResult result = service.onboardChild(parent, CHILD);

    assertThat(result).isEqualTo(ChildOnboardingResult.verified(child));
    verify(parentChildLinkService, never()).findActiveGuardianship(any(), any());
    verify(parentChildLinkRegistrationService)
        .register(PARENT, CHILD, "MARI", "MAASIKAS", NameChangeBasis.populationRegister());
    verify(applicationEventPublisher)
        .publishEvent(new ChildOnboardedEvent(PARENT, CHILD, "MARI", "MAASIKAS"));
  }

  @Test
  void adultWithoutAnActiveGuardianship_verifiesCustodyInThePopulationRegister() {
    given(parentChildLinkService.findActiveGuardianship(PARENT, ADULT))
        .willReturn(Optional.empty());
    given(custodyVerificationService.verify(PARENT, ADULT, CUSTODY_MAX_AGE))
        .willReturn(
            CustodyVerification.notVerified(
                NO_CUSTODY, Map.of("outcome", "NO_CUSTODY", "childPersonalCode", ADULT)));

    ChildOnboardingResult result = service.onboardChild(parent, ADULT);

    assertThat(result).isEqualTo(ChildOnboardingResult.underReview());
  }
}
