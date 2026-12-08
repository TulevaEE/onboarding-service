package ee.tuleva.onboarding.mandate.email;

import ee.tuleva.onboarding.nudge.SecondPillarLeaverStatus;
import ee.tuleva.onboarding.user.SecondPillarContributionStatus;
import ee.tuleva.onboarding.user.SecondPillarContributions;
import ee.tuleva.onboarding.user.User;
import ee.tuleva.onboarding.user.UserContacts;
import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

@Slf4j
@Component
@RequiredArgsConstructor
class SecondPillarContributionMergeVars {

  private final UserContacts userContacts;
  private final SecondPillarContributions secondPillarContributions;
  private final SecondPillarLeaverStatus leaverStatus;
  private final Clock clock;

  Map<String, Object> of(User user) {
    SecondPillarContributionStatus status = statusOf(user);
    if (status == null || !status.contributionsStopped()) {
      return Map.of();
    }
    final DateTimeFormatter DATE_FORMAT = DateTimeFormatter.ofPattern("dd.MM.yyyy");
    var mergeVars = new HashMap<String, Object>();
    mergeVars.put("notContributing", true);
    rejoinDayAhead(user, status)
        .ifPresent(day -> mergeVars.put("rejoinPossibleFrom", day.format(DATE_FORMAT)));
    return mergeVars;
  }

  private @Nullable SecondPillarContributionStatus statusOf(User user) {
    try {
      return secondPillarContributions.statusOf(
          user, userContacts.forPerson(user).secondPillarContributionPeriods());
    } catch (RuntimeException e) {
      log.warn(
          "Second pillar contribution status unavailable, sending the contributing copy: userId={}",
          user.getId(),
          e);
      return null;
    }
  }

  private Optional<LocalDate> rejoinDayAhead(User user, SecondPillarContributionStatus status) {
    final ZoneId ESTONIAN_ZONE = ZoneId.of("Europe/Tallinn");
    return status
        .rejoinPossibleAfter(LocalDate.now(clock.withZone(ESTONIAN_ZONE)))
        .filter(day -> contributionsMayRestart(user));
  }

  private boolean contributionsMayRestart(User user) {
    try {
      return !leaverStatus.contributionsCannotRestart(user.getPersonalCode());
    } catch (RuntimeException e) {
      log.warn(
          "Payout record unavailable, leaving out the rejoin date: userId={}", user.getId(), e);
      return false;
    }
  }
}
