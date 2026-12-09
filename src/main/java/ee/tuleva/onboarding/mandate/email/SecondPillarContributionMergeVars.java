package ee.tuleva.onboarding.mandate.email;

import ee.tuleva.onboarding.auth.principal.AuthenticationHolder;
import ee.tuleva.onboarding.mandate.application.ApplicationService;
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
  private final AuthenticationHolder authenticationHolder;
  private final ApplicationService applicationService;
  private final Clock clock;

  Map<String, Object> of(User user) {
    return leaverOf(user).map(Leaver::mergeVars).orElse(Map.of());
  }

  Map<String, Object> of(User user, LocalDate paymentRateFulfillmentDate) {
    return leaverOf(user)
        .map(leaver -> leaver.mergeVars(paymentRateFulfillmentDate))
        .orElse(Map.of());
  }

  private Optional<Leaver> leaverOf(User user) {
    SecondPillarContributionStatus status = statusOf(user);
    if (status == null || !status.contributionsStopped()) {
      return Optional.empty();
    }
    PayoutRecord payoutRecord = payoutRecordOf(user);
    if (payoutRecord == PayoutRecord.CONTRIBUTIONS_CANNOT_RESTART) {
      return Optional.of(new PaidOut());
    }
    Optional<LocalDate> restart = pendingRejoinRestart(user);
    if (restart.isPresent()) {
      return Optional.of(new Rejoining(restart.get()));
    }
    return Optional.of(
        new Waiting(
            status
                .rejoinPossibleAfter(today())
                .filter(day -> payoutRecord == PayoutRecord.CONTRIBUTIONS_MAY_RESTART)
                .orElse(null)));
  }

  private sealed interface Leaver permits PaidOut, Rejoining, Waiting {
    DateTimeFormatter DATE_FORMAT = DateTimeFormatter.ofPattern("dd.MM.yyyy");

    Map<String, Object> mergeVars();

    default Map<String, Object> mergeVars(LocalDate paymentRateFulfillmentDate) {
      return mergeVars();
    }
  }

  private record PaidOut() implements Leaver {
    public Map<String, Object> mergeVars() {
      return Map.of("notContributing", true, "contributionsCannotRestart", true);
    }
  }

  private record Rejoining(LocalDate restart) implements Leaver {
    public Map<String, Object> mergeVars() {
      return Map.of(
          "notContributing", true, "contributionRestartDate", restart.format(DATE_FORMAT));
    }

    @Override
    public Map<String, Object> mergeVars(LocalDate paymentRateFulfillmentDate) {
      var mergeVars = new HashMap<>(mergeVars());
      mergeVars.put("restartsBeforeNewPaymentRate", restart.isBefore(paymentRateFulfillmentDate));
      return mergeVars;
    }
  }

  private record Waiting(@Nullable LocalDate rejoinDayAhead) implements Leaver {
    public Map<String, Object> mergeVars() {
      if (rejoinDayAhead == null) {
        return Map.of("notContributing", true);
      }
      return Map.of(
          "notContributing", true, "rejoinPossibleFrom", rejoinDayAhead.format(DATE_FORMAT));
    }
  }

  private enum PayoutRecord {
    CONTRIBUTIONS_CANNOT_RESTART,
    CONTRIBUTIONS_MAY_RESTART,
    UNREADABLE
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

  private LocalDate today() {
    final ZoneId ESTONIAN_ZONE = ZoneId.of("Europe/Tallinn");
    return LocalDate.now(clock.withZone(ESTONIAN_ZONE));
  }

  private PayoutRecord payoutRecordOf(User user) {
    try {
      return leaverStatus.contributionsCannotRestart(user.getPersonalCode())
          ? PayoutRecord.CONTRIBUTIONS_CANNOT_RESTART
          : PayoutRecord.CONTRIBUTIONS_MAY_RESTART;
    } catch (RuntimeException e) {
      log.warn(
          "Payout record unavailable, leaving out the rejoin date: userId={}", user.getId(), e);
      return PayoutRecord.UNREADABLE;
    }
  }

  private Optional<LocalDate> pendingRejoinRestart(User user) {
    try {
      return applicationService.pendingRejoinContributionStart(
          authenticationHolder.getAuthenticatedPerson());
    } catch (RuntimeException e) {
      log.warn(
          "Pending rejoin unavailable, sending the copy for a saver still waiting: userId={}",
          user.getId(),
          e);
      return Optional.empty();
    }
  }
}
