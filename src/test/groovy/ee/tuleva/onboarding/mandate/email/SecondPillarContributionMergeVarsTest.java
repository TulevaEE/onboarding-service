package ee.tuleva.onboarding.mandate.email;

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

import ee.tuleva.onboarding.nudge.SecondPillarLeaverStatus;
import ee.tuleva.onboarding.user.SecondPillarContributionPeriod;
import ee.tuleva.onboarding.user.SecondPillarContributions;
import ee.tuleva.onboarding.user.User;
import ee.tuleva.onboarding.user.UserContacts;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Map;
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

  private final User user = sampleUser().build();
  private SecondPillarContributionMergeVars mergeVars;

  @BeforeEach
  void setUp() {
    mergeVars =
        new SecondPillarContributionMergeVars(
            userContacts,
            new SecondPillarContributions(ON_8_DECEMBER_2026, person -> MONEY_WITHDRAWN),
            leaverStatus,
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
    verifyNoInteractions(leaverStatus);
  }

  @Test
  void aLeaverWhoTookAPayoutIsToldTheyPayNoContributionsWithNoDateSinceTheyCanNeverRejoin() {
    givenContributionPeriods(
        contributionPeriod(CONTRIBUTING, "2002-07-01", "2022-12-31"),
        contributionPeriod(NOT_CONTRIBUTING, "2023-01-01"));
    given(leaverStatus.contributionsCannotRestart(user.getPersonalCode())).willReturn(true);

    assertThat(mergeVars.of(user)).isEqualTo(Map.of("notContributing", true));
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

  private void givenContributionPeriods(SecondPillarContributionPeriod... periods) {
    given(userContacts.forPerson(user))
        .willReturn(contactSummaryWithContributionPeriods(List.of(periods)));
  }
}
