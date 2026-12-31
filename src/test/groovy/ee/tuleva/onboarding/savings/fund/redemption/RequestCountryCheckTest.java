package ee.tuleva.onboarding.savings.fund.redemption;

import static ee.tuleva.onboarding.auth.UserFixture.sampleUser;
import static ee.tuleva.onboarding.party.PartyId.Type.LEGAL_ENTITY;
import static ee.tuleva.onboarding.party.PartyId.Type.PERSON;
import static ee.tuleva.onboarding.savings.fund.redemption.RedemptionHoldPropertiesFixture.redemptionHoldProperties;
import static ee.tuleva.onboarding.savings.fund.redemption.RedemptionRequestFixture.redemptionRequestFixture;
import static ee.tuleva.onboarding.savings.fund.redemption.RedemptionVerdict.CountryFinding.REQUESTED_FROM_ANOTHER_COUNTRY;
import static ee.tuleva.onboarding.savings.fund.redemption.RedemptionVerdict.CountryFinding.REQUEST_COUNTRY_UNKNOWN;
import static ee.tuleva.onboarding.savings.fund.redemption.RedemptionVerdict.CountryFinding.RESIDENCE_RECENTLY_CHANGED;
import static ee.tuleva.onboarding.savings.fund.redemption.RedemptionVerdict.CountryFinding.RESIDENCE_UNKNOWN;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.BDDMockito.given;

import ee.tuleva.onboarding.auth.ClientOrigin;
import ee.tuleva.onboarding.kyc.ResidenceDeclaration;
import ee.tuleva.onboarding.kyc.ResidenceHistory;
import ee.tuleva.onboarding.kyc.ResidenceHistoryRepository;
import ee.tuleva.onboarding.savings.fund.redemption.RedemptionRequest.RedemptionRequestBuilder;
import ee.tuleva.onboarding.user.UserService;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class RequestCountryCheckTest {

  private static final Long REQUESTER_ID = 1L;
  private static final String REQUESTER_CODE = "38812121215";
  private static final Long CHILD_ID = 2L;
  private static final String CHILD_CODE = "61506150006";
  private static final Instant REQUESTED_AT = Instant.parse("2026-08-27T19:19:35Z");
  private static final ClientOrigin FROM_FINLAND =
      new ClientOrigin("203.0.113.7", "FI", "Mozilla/5.0");
  private static final ClientOrigin FROM_ESTONIA =
      new ClientOrigin("203.0.113.7", "EE", "Mozilla/5.0");

  @Mock private UserService userService;
  @Mock private ResidenceHistoryRepository residenceHistoryRepository;

  private RequestCountryCheck requestCountryCheck;

  @BeforeEach
  void setUp() {
    requestCountryCheck =
        new RequestCountryCheck(
            userService, residenceHistoryRepository, redemptionHoldProperties());
  }

  @Test
  void findsNothingForARequestFromTheCountryTheRequesterLives() {
    givenOwnResidence(declared("EE", daysBefore(400)));

    assertThat(requestCountryCheck.findings(ownRequest(FROM_ESTONIA))).isEmpty();
  }

  @Test
  void findsARequestFromAnotherCountryThanTheRequesterLives() {
    givenOwnResidence(declared("EE", daysBefore(400)));

    assertThat(requestCountryCheck.findings(ownRequest(FROM_FINLAND)))
        .containsExactly(REQUESTED_FROM_ANOTHER_COUNTRY);
  }

  @Test
  void findsTheRequestCountryUnknownWhenCloudflarePlacedTheRequestNowhere() {
    givenOwnResidence(declared("EE", daysBefore(400)));

    assertThat(
            requestCountryCheck.findings(
                ownRequest(new ClientOrigin("203.0.113.7", "XX", "Mozilla/5.0"))))
        .containsExactly(REQUEST_COUNTRY_UNKNOWN);
  }

  @Test
  void findsTheResidenceUnknownWhenTheRequesterDeclaredNone() {
    givenOwnResidence();

    assertThat(requestCountryCheck.findings(ownRequest(FROM_ESTONIA)))
        .containsExactly(RESIDENCE_UNKNOWN);
  }

  @Test
  void findsBothCountriesUnknownWhenNeitherIsKnown() {
    givenOwnResidence(new ResidenceDeclaration(daysBefore(400), null));

    assertThat(requestCountryCheck.findings(ownRequest(ClientOrigin.UNKNOWN)))
        .containsExactlyInAnyOrder(RESIDENCE_UNKNOWN, REQUEST_COUNTRY_UNKNOWN);
  }

  @Test
  void findsNothingForARequestMadeBeforeOriginsWereRecorded() {
    assertThat(requestCountryCheck.findings(requestFixture().build())).isEmpty();
  }

  @Test
  void judgesTheRequestByTheResidenceDeclaredBeforeItNotAfter() {
    givenOwnResidence(declared("EE", daysBefore(400)), declared("FI", REQUESTED_AT.plusSeconds(1)));

    assertThat(requestCountryCheck.findings(ownRequest(FROM_FINLAND)))
        .containsExactly(REQUESTED_FROM_ANOTHER_COUNTRY);
  }

  @Test
  void findsAResidenceChangedInsideTheWindowBeforeTheRequest() {
    givenOwnResidence(declared("EE", daysBefore(400)), declared("FI", daysBefore(49)));

    assertThat(requestCountryCheck.findings(ownRequest(FROM_FINLAND)))
        .containsExactly(RESIDENCE_RECENTLY_CHANGED);
  }

  @Test
  void findsARecentResidenceChangeAlongsideARequestFromAnotherCountry() {
    givenOwnResidence(declared("EE", daysBefore(400)), declared("FI", daysBefore(10)));

    assertThat(requestCountryCheck.findings(ownRequest(FROM_ESTONIA)))
        .containsExactlyInAnyOrder(RESIDENCE_RECENTLY_CHANGED, REQUESTED_FROM_ANOTHER_COUNTRY);
  }

  @Test
  void findsNoRecentChangeForAResidenceChangedBeforeTheWindow() {
    givenOwnResidence(declared("EE", daysBefore(400)), declared("FI", daysBefore(51)));

    assertThat(requestCountryCheck.findings(ownRequest(FROM_FINLAND))).isEmpty();
  }

  @Test
  void findsNoRecentChangeForAResidenceChangedExactlyAtTheStartOfTheWindow() {
    givenOwnResidence(declared("EE", daysBefore(400)), declared("FI", daysBefore(50)));

    assertThat(requestCountryCheck.findings(ownRequest(FROM_FINLAND))).isEmpty();
  }

  @Test
  void findsNoRecentChangeInTheFirstResidenceAPersonRedeemingTheirOwnUnitsDeclared() {
    givenOwnResidence(declared("EE", daysBefore(5)));

    assertThat(requestCountryCheck.findings(ownRequest(FROM_ESTONIA))).isEmpty();
  }

  @Test
  void findsARecentChangeInAResidenceFirstNamedInTheWindowAfterASurveyNamingNone() {
    givenOwnResidence(
        new ResidenceDeclaration(daysBefore(400), null), declared("EE", daysBefore(5)));

    assertThat(requestCountryCheck.findings(ownRequest(FROM_ESTONIA)))
        .containsExactly(RESIDENCE_RECENTLY_CHANGED);
  }

  @Test
  void findsARecentChangeWhenAGuardiansNewOwnSurveyMovesTheirResidence() {
    givenGuardianResidence(
        List.of(declared("EE", daysBefore(400)), declared("FI", daysBefore(5))),
        List.of(declared("FI", daysBefore(100))));

    assertThat(requestCountryCheck.findings(childsRequest(FROM_FINLAND)))
        .containsExactly(RESIDENCE_RECENTLY_CHANGED);
  }

  @Test
  void findsNoRecentChangeWhenAGuardianRefilesTheSameOwnResidence() {
    givenGuardianResidence(
        List.of(declared("FI", daysBefore(400)), declared("FI", daysBefore(10))),
        List.of(declared("EE", daysBefore(100))));

    assertThat(requestCountryCheck.findings(childsRequest(FROM_FINLAND))).isEmpty();
  }

  @Test
  void findsNoRecentChangeWhenTheChildsSameResidenceIsRefiled() {
    givenGuardianResidence(
        List.of(declared("FI", daysBefore(400))),
        List.of(declared("EE", daysBefore(200)), declared("EE", daysBefore(10))));

    assertThat(requestCountryCheck.findings(childsRequest(FROM_FINLAND))).isEmpty();
  }

  @Test
  void findsARecentChangeWhenAGuardiansFirstOwnSurveyReplacesTheChildsResidence() {
    givenGuardianResidence(
        List.of(declared("FI", daysBefore(5))), List.of(declared("EE", daysBefore(200))));

    assertThat(requestCountryCheck.findings(childsRequest(FROM_FINLAND)))
        .containsExactly(RESIDENCE_RECENTLY_CHANGED);
  }

  @Test
  void findsARecentChangeWhenTheChildsResidenceMovesWhileTheGuardianNamesNone() {
    givenGuardianResidence(
        List.of(), List.of(declared("EE", daysBefore(200)), declared("FI", daysBefore(5))));

    assertThat(requestCountryCheck.findings(childsRequest(FROM_FINLAND)))
        .containsExactly(RESIDENCE_RECENTLY_CHANGED);
  }

  @Test
  void findsNoRecentChangeWhenOnlyTheChildsResidenceMovesBehindTheGuardiansOwn() {
    givenGuardianResidence(
        List.of(declared("FI", daysBefore(400))),
        List.of(declared("EE", daysBefore(200)), declared("FI", daysBefore(5))));

    assertThat(requestCountryCheck.findings(childsRequest(FROM_FINLAND))).isEmpty();
  }

  @Test
  void judgesAGuardianByTheirOwnResidenceAndTheChildsTogether() {
    givenGuardianResidence(
        List.of(declared("FI", daysBefore(10))), List.of(declared("EE", daysBefore(400))));

    assertThat(requestCountryCheck.findings(childsRequest(FROM_FINLAND)))
        .containsExactly(RESIDENCE_RECENTLY_CHANGED);
  }

  @Test
  void judgesAGuardianByTheirOwnResidenceEvenWhenTheChildsSurveyIsNewer() {
    givenGuardianResidence(
        List.of(declared("FI", daysBefore(400))), List.of(declared("EE", daysBefore(100))));

    assertThat(requestCountryCheck.findings(childsRequest(FROM_FINLAND))).isEmpty();
  }

  @Test
  void judgesAGuardianWithoutAResidenceOfTheirOwnByTheChildsSurveys() {
    givenGuardianResidence(List.of(), List.of(declared("EE", daysBefore(400))));

    assertThat(requestCountryCheck.findings(childsRequest(FROM_FINLAND)))
        .containsExactly(REQUESTED_FROM_ANOTHER_COUNTRY);
  }

  @Test
  void keepsTheChildsResidenceWhenTheGuardiansOwnSurveyNamesNoCountry() {
    givenGuardianResidence(
        List.of(new ResidenceDeclaration(daysBefore(10), null)),
        List.of(declared("EE", daysBefore(400))));

    assertThat(requestCountryCheck.findings(childsRequest(FROM_ESTONIA))).isEmpty();
  }

  @Test
  void findsTheResidenceUnknownForAGuardianWithNoCountryOnTheirOwnOrTheChildsSurveys() {
    givenGuardianResidence(List.of(), List.of());

    assertThat(requestCountryCheck.findings(childsRequest(FROM_ESTONIA)))
        .containsExactly(RESIDENCE_UNKNOWN);
  }

  @Test
  void findsARecentChangeInTheFirstResidenceAGuardianDeclared() {
    givenGuardianResidence(List.of(), List.of(declared("EE", daysBefore(5))));

    assertThat(requestCountryCheck.findings(childsRequest(FROM_ESTONIA)))
        .containsExactly(RESIDENCE_RECENTLY_CHANGED);
  }

  @Test
  void findsTheResidenceUnknownForABoardMemberWithoutAResidenceOfTheirOwn() {
    givenOwnResidence();

    assertThat(requestCountryCheck.findings(companysRequest(FROM_ESTONIA)))
        .containsExactly(RESIDENCE_UNKNOWN);
  }

  @Test
  void judgesABoardMemberByTheirOwnResidence() {
    givenOwnResidence(declared("EE", daysBefore(400)));

    assertThat(requestCountryCheck.findings(companysRequest(FROM_FINLAND)))
        .containsExactly(REQUESTED_FROM_ANOTHER_COUNTRY);
  }

  @Test
  void findsARecentChangeInTheFirstResidenceABoardMemberDeclared() {
    givenOwnResidence(declared("FI", daysBefore(5)));

    assertThat(requestCountryCheck.findings(companysRequest(FROM_FINLAND)))
        .containsExactly(RESIDENCE_RECENTLY_CHANGED);
  }

  private void givenOwnResidence(ResidenceDeclaration... declarations) {
    given(residenceHistoryRepository.findByUserId(REQUESTER_ID)).willReturn(history(declarations));
  }

  private void givenGuardianResidence(
      List<ResidenceDeclaration> own, List<ResidenceDeclaration> theChilds) {
    given(userService.findByPersonalCode(CHILD_CODE))
        .willReturn(Optional.of(sampleUser().id(CHILD_ID).personalCode(CHILD_CODE).build()));
    given(residenceHistoryRepository.findByUserId(REQUESTER_ID))
        .willReturn(new ResidenceHistory(own));
    given(residenceHistoryRepository.findByUserId(CHILD_ID))
        .willReturn(new ResidenceHistory(theChilds));
  }

  private static ResidenceHistory history(ResidenceDeclaration... declarations) {
    return new ResidenceHistory(List.of(declarations));
  }

  private static ResidenceDeclaration declared(String countryCode, Instant declaredAt) {
    return new ResidenceDeclaration(declaredAt, countryCode);
  }

  private static Instant daysBefore(int days) {
    return REQUESTED_AT.minus(Duration.ofDays(days));
  }

  private RedemptionRequest ownRequest(ClientOrigin origin) {
    given(userService.findByPersonalCode(REQUESTER_CODE))
        .willReturn(
            Optional.of(sampleUser().id(REQUESTER_ID).personalCode(REQUESTER_CODE).build()));
    return requestFixture()
        .partyType(PERSON)
        .partyCode(REQUESTER_CODE)
        .requestOrigin(origin)
        .build();
  }

  private static RedemptionRequest childsRequest(ClientOrigin origin) {
    return requestFixture().partyType(PERSON).partyCode(CHILD_CODE).requestOrigin(origin).build();
  }

  private static RedemptionRequest companysRequest(ClientOrigin origin) {
    return requestFixture()
        .partyType(LEGAL_ENTITY)
        .partyCode("16001234")
        .requestOrigin(origin)
        .build();
  }

  private static RedemptionRequestBuilder requestFixture() {
    return redemptionRequestFixture().userId(REQUESTER_ID).requestedAt(REQUESTED_AT);
  }
}
