package ee.tuleva.onboarding.mandate.processor;

import static ee.tuleva.onboarding.mandate.MandateType.PAYMENT_RATE_CHANGE;
import static ee.tuleva.onboarding.mandate.MandateType.REJOIN;
import static ee.tuleva.onboarding.mandate.MandateType.SELECTION;
import static ee.tuleva.onboarding.notification.OperationsNotificationService.Channel.WITHDRAWALS;
import static ee.tuleva.onboarding.notification.OperationsNotificationService.Severity.ERROR;
import static java.util.Objects.requireNonNull;
import static java.util.stream.Collectors.joining;

import ee.tuleva.onboarding.deadline.MandateDeadlines;
import ee.tuleva.onboarding.deadline.MandateDeadlinesService;
import ee.tuleva.onboarding.mandate.Mandate;
import ee.tuleva.onboarding.mandate.MandateRepository;
import ee.tuleva.onboarding.mandate.MandateType;
import ee.tuleva.onboarding.notification.OperationsNotificationService;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.springframework.context.annotation.Profile;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Slf4j
@Component
@RequiredArgsConstructor
@Profile({"production", "staging"})
class UnsentMandateAlertJob {

  private static final Duration TIME_A_MANDATE_MAY_STILL_BE_PROCESSING = Duration.ofHours(1);
  private static final Duration REPORT_WINDOW = Duration.ofDays(3);
  private static final int MANDATES_LISTED_IN_SLACK = 50;
  private static final Set<MandateType> REPLACED_BY_A_LATER_APPLICATION =
      Set.of(REJOIN, PAYMENT_RATE_CHANGE, SELECTION);

  private final MandateProcessRepository mandateProcessRepository;
  private final MandateRepository mandateRepository;
  private final MandateProcessorService mandateProcessor;
  private final MandateDeadlinesService mandateDeadlinesService;
  private final OperationsNotificationService notificationService;
  private final Clock clock;

  @Scheduled(cron = "0 0 9 * * *", zone = "Europe/Tallinn")
  @SchedulerLock(
      name = "UnsentMandateAlertJob_alertUnsentMandates",
      lockAtMostFor = "10m",
      lockAtLeastFor = "1m")
  public void alertUnsentMandates() {
    Instant processedBefore = clock.instant().minus(TIME_A_MANDATE_MAY_STILL_BE_PROCESSING);
    List<Mandate> unsent =
        mandateProcessRepository
            .findSignedMandatesWithoutResult(processedBefore.minus(REPORT_WINDOW), processedBefore)
            .stream()
            .filter(mandate -> !wasReplaced(mandate))
            .toList();
    if (unsent.isEmpty()) {
      return;
    }
    List<String> lines = unsent.stream().map(this::describe).toList();
    log.warn("{}\n{}", headline(lines), String.join("\n", lines));
    notificationService.sendMessage(
        headline(lines)
            + "\n"
            + lines.stream().limit(MANDATES_LISTED_IN_SLACK).collect(joining("\n")),
        WITHDRAWALS,
        ERROR);
  }

  private static String headline(List<String> lines) {
    return "Signed mandates without a result from Pensionikeskus: count=" + lines.size();
  }

  private boolean wasReplaced(Mandate mandate) {
    return REPLACED_BY_A_LATER_APPLICATION.contains(mandate.getMandateType())
        && mandateRepository
            .findAllByUserIdAndCreatedDateAfter(
                requireNonNull(
                    mandate.getUser().getId(), "User id missing: mandateId=" + mandate.getId()),
                requireNonNull(
                    mandate.getCreatedDate(),
                    "Mandate createdDate missing: mandateId=" + mandate.getId()))
            .stream()
            .filter(later -> later.getMandateType() == mandate.getMandateType())
            .filter(later -> takesEffectOn(later).equals(takesEffectOn(mandate)))
            .anyMatch(mandateProcessor::hasSucceeded);
  }

  private Optional<LocalDate> takesEffectOn(Mandate mandate) {
    MandateDeadlines deadlines =
        mandateDeadlinesService.getDeadlines(
            requireNonNull(
                mandate.getCreatedDate(),
                "Mandate createdDate missing: mandateId=" + mandate.getId()));
    return switch (mandate.getMandateType()) {
      case PAYMENT_RATE_CHANGE -> Optional.of(deadlines.getPaymentRateFulfillmentDate());
      case REJOIN -> Optional.of(deadlines.getSecondPillarRejoinContributionStartDate());
      default -> Optional.empty();
    };
  }

  private String describe(Mandate mandate) {
    return "mandateId=%d, type=%s, state=%s, createdDate=%s"
        .formatted(
            mandate.getIdOrThrow(),
            mandate.getMandateType(),
            stateOf(mandate),
            mandate.getCreatedDate());
  }

  private UnsentState stateOf(Mandate mandate) {
    return mandateProcessor.isFinished(mandate)
        ? UnsentState.NOT_SENT
        : UnsentState.OUTCOME_UNKNOWN;
  }

  private enum UnsentState {
    NOT_SENT,
    OUTCOME_UNKNOWN
  }
}
