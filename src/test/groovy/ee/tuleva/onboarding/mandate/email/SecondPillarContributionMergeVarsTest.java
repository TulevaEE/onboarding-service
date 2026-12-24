package ee.tuleva.onboarding.mandate.email;

import static ee.tuleva.onboarding.auth.AuthenticatedPersonFixture.sampleAuthenticatedPersonAndMember;
import static ee.tuleva.onboarding.auth.UserFixture.sampleUser;
import static ee.tuleva.onboarding.user.SecondPillarContributionPeriod.Status.CONTRIBUTING;
import static ee.tuleva.onboarding.user.SecondPillarContributionPeriod.Status.NOT_CONTRIBUTING;
import static ee.tuleva.onboarding.user.SecondPillarExit.MONEY_WITHDRAWN;
import static ee.tuleva.onboarding.user.UserContactsFixture.contactSummaryWithContributionPeriods;
import static ee.tuleva.onboarding.user.UserContactsFixture.contributionPeriod;
import static java.time.ZoneOffset.UTC;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.verifyNoInteractions;

import ee.tuleva.onboarding.auth.principal.AuthenticatedPerson;
import ee.tuleva.onboarding.auth.principal.AuthenticationHolder;
import ee.tuleva.onboarding.mandate.application.ApplicationService;
import ee.tuleva.onboarding.nudge.PensionRegistry;
import ee.tuleva.onboarding.nudge.PensionRegistrySnapshot;
import ee.tuleva.onboarding.nudge.SecondPillarLeaverStatus;
import ee.tuleva.onboarding.paymentrate.PaymentRates;
import ee.tuleva.onboarding.user.SecondPillarContributionPeriod;
import ee.tuleva.onboarding.user.SecondPillarContributions;
import ee.tuleva.onboarding.user.User;
import ee.tuleva.onboarding.user.UserContacts;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class SecondPillarContributionMergeVarsTest {

  private static final Clock ON_8_DECEMBER_2026 =
      Clock.fixed(Instant.parse("2026-12-08T10:00:00Z"), UTC);

  @Mock private UserContacts userContacts;
  @Mock private SecondPillarLeaverStatus leaverStatus;
  @Mock private AuthenticationHolder authenticationHolder;
  @Mock private ApplicationService applicationService;
  @Mock private PensionRegistry pensionRegistry;

  private final User user = sampleUser().build();
  private final AuthenticatedPerson signer = sampleAuthenticatedPersonAndMember().build();
  private SecondPillarContributionMergeVars mergeVars;

  @BeforeEach
  void setUp() {
    mergeVars =
        new SecondPillarContributionMergeVars(
            userContacts,
            new SecondPillarContributions(ON_8_DECEMBER_2026, person -> MONEY_WITHDRAWN),
            leaverStatus,
            authenticationHolder,
            applicationService,
            pensionRegistry,
            ON_8_DECEMBER_2026);
  }

  @Test
  void aSaverWhoContributesGetsTheUsualCopy() {
    givenContributionPeriods(contributionPeriod(CONTRIBUTING, "2002-07-01"));

    assertThat(mergeVars.of(user)).isEmpty();
  }

  @Test
  void aRejoinerWhoseContributionsRestartInMayGetsTheUsualCopy() {
    givenContributionPeriods(
        contributionPeriod(CONTRIBUTING, "2002-07-01", "2021-08-31"),
        contributionPeriod(NOT_CONTRIBUTING, "2021-09-01", "2027-04-30"),
        contributionPeriod(CONTRIBUTING, "2027-05-01"));

    assertThat(mergeVars.of(user)).isEmpty();
  }

  @Test
  void aLeaverStillWaitingOutTheFiveYearsIsToldTheyPayNoContributionsAndTheDayTheyMayRejoin() {
    givenContributionPeriods(
        contributionPeriod(CONTRIBUTING, "2002-07-01", "2022-12-31"),
        contributionPeriod(NOT_CONTRIBUTING, "2023-01-01"));

    assertThat(mergeVars.of(user))
        .isEqualTo(Map.of("notContributing", true, "rejoinPossibleFrom", "01.04.2027"));
  }

  @Test
  void aLeaverWhoMayRejoinAlreadyIsToldTheyPayNoContributionsWithNoDate() {
    givenContributionPeriods(
        contributionPeriod(CONTRIBUTING, "2002-07-01", "2021-08-31"),
        contributionPeriod(NOT_CONTRIBUTING, "2021-09-01"));

    assertThat(mergeVars.of(user)).isEqualTo(Map.of("notContributing", true));
  }

  @Test
  void aLeaverWhoHasFiledARejoinIsToldTheDayContributionsRestartInsteadOfARejoinDate() {
    givenContributionPeriods(
        contributionPeriod(CONTRIBUTING, "2002-07-01", "2021-08-31"),
        contributionPeriod(NOT_CONTRIBUTING, "2021-09-01"));
    givenPendingRejoinRestartingOn("2027-05-01");

    assertThat(mergeVars.of(user))
        .isEqualTo(Map.of("notContributing", true, "contributionRestartDate", "01.05.2027"));
  }

  @Test
  void
      aRejoinerWhoseContributionsRestartBeforeTheNewRateAppliesIsToldTheyPayTheRateOnRecordUntilThen() {
    givenStoppedContributions();
    givenPendingRejoinRestartingOn("2027-05-01");
    givenRegistryRateOnRecord(4);

    assertThat(mergeVars.of(user, new PaymentRates(2, 6), LocalDate.parse("2028-01-01")))
        .isEqualTo(
            Map.of(
                "notContributing",
                true,
                "contributionRestartDate",
                "01.05.2027",
                "restartsBeforeNewPaymentRate",
                true,
                "paymentRateBeforeChange",
                4));
  }

  @Test
  void aRejoinerWhoseEarlierRateChangeTakesEffectByTheRestartIsToldTheyPayThatRateUntilTheNewOne() {
    givenStoppedContributions();
    givenPendingRejoinRestartingOn("2027-05-01");
    givenRegistryRateChange(2, 6, LocalDate.parse("2027-01-01"));

    assertThat(mergeVars.of(user, new PaymentRates(2, 4), LocalDate.parse("2028-01-01")))
        .isEqualTo(
            Map.of(
                "notContributing",
                true,
                "contributionRestartDate",
                "01.05.2027",
                "restartsBeforeNewPaymentRate",
                true,
                "paymentRateBeforeChange",
                6));
  }

  @Test
  void aRejoinerMissingFromTheRegistryIsToldTheyPayTheRateInForceUntilTheNewOne() {
    givenStoppedContributions();
    givenPendingRejoinRestartingOn("2027-05-01");
    given(pensionRegistry.snapshotFor(user.getPersonalCode())).willReturn(Optional.empty());

    assertThat(mergeVars.of(user, new PaymentRates(4, 6), LocalDate.parse("2028-01-01")))
        .containsEntry("restartsBeforeNewPaymentRate", true)
        .containsEntry("paymentRateBeforeChange", 4);
  }

  @Test
  void aRejoinerWithNoRateOnRecordAnywhereIsToldTheyPayTheDefaultRateUntilTheNewOne() {
    givenStoppedContributions();
    givenPendingRejoinRestartingOn("2027-05-01");
    given(pensionRegistry.snapshotFor(user.getPersonalCode())).willReturn(Optional.empty());

    assertThat(mergeVars.of(user, new PaymentRates(null, 6), LocalDate.parse("2028-01-01")))
        .containsEntry("restartsBeforeNewPaymentRate", true)
        .containsEntry("paymentRateBeforeChange", 2);
  }

  @Test
  void aRejoinerWhoseRateOnTheRestartDayIsAlreadyTheNewRateIsToldTheyPayItFromTheStart() {
    givenStoppedContributions();
    givenPendingRejoinRestartingOn("2027-05-01");
    givenRegistryRateOnRecord(6);

    assertThat(mergeVars.of(user, new PaymentRates(2, 6), LocalDate.parse("2028-01-01")))
        .isEqualTo(
            Map.of(
                "notContributing",
                true,
                "contributionRestartDate",
                "01.05.2027",
                "restartsBeforeNewPaymentRate",
                false));
  }

  @Test
  void
      aRejoinerWhoseContributionsRestartTheDayTheNewRateAppliesIsToldTheyPayTheNewRateFromTheStart() {
    givenStoppedContributions();
    givenPendingRejoinRestartingOn("2028-01-01");

    assertThat(mergeVars.of(user, new PaymentRates(2, 6), LocalDate.parse("2028-01-01")))
        .isEqualTo(
            Map.of(
                "notContributing",
                true,
                "contributionRestartDate",
                "01.01.2028",
                "restartsBeforeNewPaymentRate",
                false));
    verifyNoInteractions(pensionRegistry);
  }

  @Test
  void aLeaverStillWaitingIsToldTheNewRateWaitsForContributionsWithNoDateOfItsOwn() {
    givenContributionPeriods(
        contributionPeriod(CONTRIBUTING, "2002-07-01", "2022-12-31"),
        contributionPeriod(NOT_CONTRIBUTING, "2023-01-01"));

    assertThat(mergeVars.of(user, new PaymentRates(2, 6), LocalDate.parse("2028-01-01")))
        .isEqualTo(Map.of("notContributing", true, "rejoinPossibleFrom", "01.04.2027"));
  }

  @Test
  void aLeaverWhosePendingRejoinCannotBeReadIsToldTheyPayNoContributionsAsIfStillWaiting() {
    givenContributionPeriods(
        contributionPeriod(CONTRIBUTING, "2002-07-01", "2021-08-31"),
        contributionPeriod(NOT_CONTRIBUTING, "2021-09-01"));
    given(authenticationHolder.getAuthenticatedPerson()).willReturn(signer);
    given(applicationService.pendingRejoinContributionStart(signer))
        .willThrow(new IllegalStateException("EPIS unavailable"));

    assertThat(mergeVars.of(user)).isEqualTo(Map.of("notContributing", true));
  }

  @Test
  void aLeaverWhoTookAPayoutIsToldContributionsCannotRestartWithNoDate() {
    givenContributionPeriods(
        contributionPeriod(CONTRIBUTING, "2002-07-01", "2022-12-31"),
        contributionPeriod(NOT_CONTRIBUTING, "2023-01-01"));
    given(leaverStatus.contributionsCannotRestart(user.getPersonalCode())).willReturn(true);

    assertThat(mergeVars.of(user))
        .isEqualTo(Map.of("notContributing", true, "contributionsCannotRestart", true));
    verifyNoInteractions(applicationService);
  }

  @Test
  void aLeaverWhosePayoutRecordCannotBeReadIsToldTheyPayNoContributionsWithNoDate() {
    givenContributionPeriods(
        contributionPeriod(CONTRIBUTING, "2002-07-01", "2022-12-31"),
        contributionPeriod(NOT_CONTRIBUTING, "2023-01-01"));
    given(leaverStatus.contributionsCannotRestart(user.getPersonalCode()))
        .willThrow(new IllegalStateException("registry unavailable"));

    assertThat(mergeVars.of(user)).isEqualTo(Map.of("notContributing", true));
  }

  @Test
  void aSaverWithNoContributionHistoryGetsTheUsualCopy() {
    givenContributionPeriods();

    assertThat(mergeVars.of(user)).isEmpty();
  }

  @Test
  void aSaverWhoseContributionStatusCannotBeFetchedGetsTheUsualCopyRatherThanNoEmail() {
    given(userContacts.forPerson(user)).willThrow(new IllegalStateException("EPIS unavailable"));

    assertThat(mergeVars.of(user)).isEmpty();
  }

  private void givenStoppedContributions() {
    givenContributionPeriods(
        contributionPeriod(CONTRIBUTING, "2002-07-01", "2021-08-31"),
        contributionPeriod(NOT_CONTRIBUTING, "2021-09-01"));
  }

  private void givenRegistryRateOnRecord(int rate) {
    given(pensionRegistry.snapshotFor(user.getPersonalCode()))
        .willReturn(
            Optional.of(
                new PensionRegistrySnapshot(
                    false, false, true, false, false, null, rate, rate, null)));
  }

  private void givenRegistryRateChange(
      int currentRate, int pendingRate, LocalDate pendingRateFrom) {
    given(pensionRegistry.snapshotFor(user.getPersonalCode()))
        .willReturn(
            Optional.of(
                new PensionRegistrySnapshot(
                    false,
                    false,
                    true,
                    false,
                    false,
                    null,
                    pendingRate,
                    currentRate,
                    pendingRateFrom)));
  }

  private void givenPendingRejoinRestartingOn(String restartDate) {
    given(authenticationHolder.getAuthenticatedPerson()).willReturn(signer);
    given(applicationService.pendingRejoinContributionStart(signer))
        .willReturn(Optional.of(LocalDate.parse(restartDate)));
  }

  private void givenContributionPeriods(SecondPillarContributionPeriod... periods) {
    given(userContacts.forPerson(user))
        .willReturn(contactSummaryWithContributionPeriods(List.of(periods)));
  }
}
