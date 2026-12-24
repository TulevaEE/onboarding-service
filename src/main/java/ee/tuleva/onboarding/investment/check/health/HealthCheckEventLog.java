package ee.tuleva.onboarding.investment.check.health;

import static ee.tuleva.onboarding.investment.check.health.HealthCheckSeverity.NOT_RUN;
import static ee.tuleva.onboarding.investment.check.health.HealthCheckSeverity.PASS;
import static ee.tuleva.onboarding.investment.check.health.HealthCheckType.FUND_IN_REPORT;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.stream.Stream;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

@Slf4j
@Component
@RequiredArgsConstructor
class HealthCheckEventLog {

  private final HealthCheckEventRepository eventRepository;

  List<HealthCheckTransition> saveAndCompare(List<HealthCheckResult> results, Instant checkedAt) {
    if (anImportCheckedLaterAndSavedFirst(results, checkedAt)) {
      log.warn(
          "Health check results dropped, an import that started later already saved its own:"
              + " checkDates={}, checkedAt={}",
          results.stream().map(HealthCheckResult::checkDate).distinct().toList(),
          checkedAt);
      return List.of();
    }
    results.stream()
        .flatMap(result -> result.checkTypes().stream().map(type -> event(result, type, checkedAt)))
        .forEach(eventRepository::save);
    return results.stream()
        .flatMap(result -> result.checkTypes().stream().flatMap(type -> transition(result, type)))
        .toList();
  }

  private boolean anImportCheckedLaterAndSavedFirst(
      List<HealthCheckResult> results, Instant checkedAt) {
    return results.stream()
        .anyMatch(
            result ->
                eventRepository.existsByFundAndCheckDateAndCreatedAtAfter(
                    result.fund(), result.checkDate(), checkedAt));
  }

  private static HealthCheckEvent event(
      HealthCheckResult result, HealthCheckType checkType, Instant checkedAt) {
    var severity = currentSeverity(result, checkType);
    return HealthCheckEvent.builder()
        .fund(result.fund())
        .checkDate(result.checkDate())
        .checkType(checkType)
        .issuesFound(severity != PASS)
        .severity(severity)
        .result(result.eventResult(checkType, findings(result, checkType)))
        .createdAt(checkedAt)
        .build();
  }

  private Stream<HealthCheckTransition> transition(
      HealthCheckResult result, HealthCheckType checkType) {
    var current = currentSeverity(result, checkType);
    var latestEvents =
        eventRepository.findTop2ByFundAndCheckDateAndCheckTypeOrderByCreatedAtDesc(
            result.fund(), result.checkDate(), checkType);
    var previous = previousSeverity(latestEvents);
    if (current == previous && !reasonChanged(result, checkType, current, latestEvents)) {
      return Stream.empty();
    }
    return Stream.of(new HealthCheckTransition(result, checkType, current));
  }

  private static List<HealthCheckFinding> findings(
      HealthCheckResult result, HealthCheckType checkType) {
    return result.findings().stream().filter(f -> f.checkType() == checkType).toList();
  }

  private static HealthCheckSeverity currentSeverity(
      HealthCheckResult result, HealthCheckType checkType) {
    return findings(result, checkType).stream()
        .map(HealthCheckFinding::severity)
        .max(Enum::compareTo)
        .orElse(PASS);
  }

  private static boolean reasonChanged(
      HealthCheckResult result,
      HealthCheckType checkType,
      HealthCheckSeverity current,
      List<HealthCheckEvent> latestEvents) {
    if ((current != NOT_RUN && checkType != FUND_IN_REPORT) || latestEvents.size() < 2) {
      return false;
    }
    return checkType == FUND_IN_REPORT
        ? result.presenceDiffersFrom(latestEvents.get(1))
        : !messages(result, checkType).equals(storedMessages(latestEvents.get(1)));
  }

  private static List<String> messages(HealthCheckResult result, HealthCheckType checkType) {
    return findings(result, checkType).stream().map(HealthCheckFinding::message).sorted().toList();
  }

  @SuppressWarnings("unchecked")
  private static List<String> storedMessages(HealthCheckEvent event) {
    var findings = event.getResult().get("findings");
    if (!(findings instanceof List<?> list)) {
      return List.of();
    }
    return list.stream()
        .filter(Map.class::isInstance)
        .map(finding -> ((Map<String, Object>) finding).get("message"))
        .filter(Objects::nonNull)
        .map(Object::toString)
        .sorted()
        .toList();
  }

  private static HealthCheckSeverity previousSeverity(List<HealthCheckEvent> latestEvents) {
    if (latestEvents.size() < 2) {
      return PASS;
    }
    var severity = latestEvents.get(1).getSeverity();
    return severity != null ? severity : PASS;
  }
}
