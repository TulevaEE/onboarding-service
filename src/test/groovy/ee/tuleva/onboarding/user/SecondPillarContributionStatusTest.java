package ee.tuleva.onboarding.user;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.LocalDate;
import org.junit.jupiter.api.Test;

class SecondPillarContributionStatusTest {

  private static final LocalDate TODAY = LocalDate.parse("2026-12-08");

  @Test
  void aSaverWhoContributesHasNotStoppedContributions() {
    var status = new SecondPillarContributionStatus(true, null, null);

    assertThat(status.contributionsStopped()).isFalse();
  }

  @Test
  void aRejoinerWhoseContributionsRestartLaterHasNotStoppedContributions() {
    var status = new SecondPillarContributionStatus(false, LocalDate.parse("2027-05-01"), null);

    assertThat(status.contributionsStopped()).isFalse();
  }

  @Test
  void aLeaverWithNoRestartAheadHasStoppedContributions() {
    var status = new SecondPillarContributionStatus(false, null, LocalDate.parse("2027-04-01"));

    assertThat(status.contributionsStopped()).isTrue();
  }

  @Test
  void aLeaverStillWaitingOutTheFiveYearsMayRejoinOnADayAhead() {
    var status = new SecondPillarContributionStatus(false, null, LocalDate.parse("2027-04-01"));

    assertThat(status.rejoinPossibleAfter(TODAY)).contains(LocalDate.parse("2027-04-01"));
  }

  @Test
  void aLeaverWhoMayRejoinTodayHasNoRejoinDayAhead() {
    var status = new SecondPillarContributionStatus(false, null, TODAY);

    assertThat(status.rejoinPossibleAfter(TODAY)).isEmpty();
  }

  @Test
  void aLeaverWhoMayRejoinAlreadyHasNoRejoinDayAhead() {
    var status = new SecondPillarContributionStatus(false, null, LocalDate.parse("2026-11-01"));

    assertThat(status.rejoinPossibleAfter(TODAY)).isEmpty();
  }

  @Test
  void aPausedSaverWithNoKnownRejoinDayHasNoRejoinDayAhead() {
    var status = new SecondPillarContributionStatus(false, null, null);

    assertThat(status.rejoinPossibleAfter(TODAY)).isEmpty();
  }
}
