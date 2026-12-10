package ee.tuleva.onboarding.mandate.email;

import static ee.tuleva.onboarding.paymentrate.SecondPillarPaymentRateService.DEFAULT_SECOND_PILLAR_PAYMENT_RATE;

import ee.tuleva.onboarding.auth.principal.AuthenticationHolder;
import ee.tuleva.onboarding.mandate.application.ApplicationService;
import ee.tuleva.onboarding.nudge.PensionRegistry;
import ee.tuleva.onboarding.nudge.SecondPillarLeaverStatus;
import ee.tuleva.onboarding.paymentrate.PaymentRates;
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
  private final PensionRegistry pensionRegistry;
  private final Clock clock;

  Map<String, Object> of(User user) {
    return leaverOf(user).map(Leaver::mergeVars).orElse(Map.of());
  }

  Map<String, Object> of(User user, PaymentRates paymentRates, LocalDate newPaymentRateFrom) {
    int newPaymentRate = paymentRates.getPending().orElseThrow();
    return leaverOf(user)
        .map(
            leaver ->
                switch (leaver) {
                  case Rejoining rejoining ->
                      rejoining.mergeVars(
                          rejoining.restart().isBefore(newPaymentRateFrom)
                              ? paymentRateOnFileOn(user, rejoining.restart(), paymentRates)
                              : newPaymentRate,
                          newPaymentRate);
                  case PaidOut _, Waiting _ -> leaver.mergeVars();
                })
        .orElse(Map.of());
  }

  private int paymentRateOnFileOn(User user, LocalDate day, PaymentRates paymentRates) {
    return pensionRegistry
        .snapshotFor(user.getPersonalCode())
        .map(snapshot -> snapshot.secondPillarPaymentRateOn(day))
        .or(() -> Optional.ofNullable(paymentRates.getCurrent()))
        .orElse(DEFAULT_SECOND_PILLAR_PAYMENT_RATE);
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
    Optional<LocalDate> rejoinDayAhead =
        payoutRecord == PayoutRecord.CONTRIBUTIONS_MAY_RESTART
            ? status.rejoinPossibleAfter(today())
            : Optional.empty();
    return Optional.of(new Waiting(rejoinDayAhead.orElse(null)));
  }

  private sealed interface Leaver permits PaidOut, Rejoining, Waiting {
    DateTimeFormatter DATE_FORMAT = DateTimeFormatter.ofPattern("dd.MM.yyyy");

    Map<String, Object> mergeVars();
  }

  private record PaidOut() implements Leaver {
    @Override
    public Map<String, Object> mergeVars() {
      return Map.of("notContributing", true, "contributionsCannotRestart", true);
    }
  }

  private record Rejoining(LocalDate restart) implements Leaver {
    @Override
    public Map<String, Object> mergeVars() {
      return Map.of(
          "notContributing", true, "contributionRestartDate", restart.format(DATE_FORMAT));
    }

    Map<String, Object> mergeVars(int paymentRateOnRestart, int newPaymentRate) {
      var mergeVars = new HashMap<>(mergeVars());
      boolean paysAnotherRateFirst = paymentRateOnRestart != newPaymentRate;
      mergeVars.put("restartsBeforeNewPaymentRate", paysAnotherRateFirst);
      if (paysAnotherRateFirst) {
        mergeVars.put("paymentRateBeforeChange", paymentRateOnRestart);
      }
      return mergeVars;
    }
  }

  private record Waiting(@Nullable LocalDate rejoinDayAhead) implements Leaver {
    @Override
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
