package ee.tuleva.onboarding.investment.officialvalues;

import static ee.tuleva.onboarding.investment.officialvalues.OfficialValuesApplication.ApplicationOutcome.REFUSED;
import static ee.tuleva.onboarding.investment.officialvalues.OfficialValuesCheck.Verdict.INVALID;
import static ee.tuleva.onboarding.notification.OperationsNotificationService.Channel.INVESTMENT;
import static ee.tuleva.onboarding.notification.OperationsNotificationService.Severity.INFO;
import static ee.tuleva.onboarding.notification.OperationsNotificationService.Severity.WARNING;
import static java.util.stream.Collectors.joining;

import ee.tuleva.onboarding.investment.officialvalues.OfficialValuesApplication.Decision;
import ee.tuleva.onboarding.investment.officialvalues.OfficialValuesCheck.Difference;
import ee.tuleva.onboarding.investment.officialvalues.OfficialValuesCheck.Reason;
import ee.tuleva.onboarding.notification.OperationsNotificationService;
import java.util.List;
import java.util.function.Function;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

@Slf4j
@Component
@RequiredArgsConstructor
class OfficialValuesCheckNotifier {

  private final OperationsNotificationService notificationService;

  void posted(StoredCheck check) {
    if (!check.isWorthPosting()) {
      return;
    }
    try {
      notificationService.sendMessage(
          message(check), INVESTMENT, check.verdict() == INVALID ? WARNING : INFO);
    } catch (Exception e) {
      log.error(
          "Failed to post official values check: checkId={}, document={}",
          check.id(),
          check.document(),
          e);
    }
  }

  void decided(StoredCheck check, Decision decision) {
    try {
      notificationService.sendMessage(
          decisionMessage(check, decision),
          INVESTMENT,
          decision.outcome() == REFUSED || !decision.warnings().isEmpty() ? WARNING : INFO);
    } catch (Exception e) {
      log.error(
          "Failed to post official values decision: checkId={}, outcome={}",
          check.id(),
          decision.outcome(),
          e);
    }
  }

  void failedToApply(StoredCheck check, RuntimeException failure) {
    try {
      notificationService.sendMessage(failureMessage(check, failure), INVESTMENT, WARNING);
    } catch (Exception e) {
      log.error("Failed to post official values apply failure: checkId={}", check.id(), e);
    }
  }

  static String failureMessage(StoredCheck check, RuntimeException failure) {
    return "Official values NOT applied, the apply job failed: %s\nCause: %s: %s\nAction: IT to read the log for check %d; the job retries at :50 every hour and posts this until it applies (%s)"
        .formatted(
            versionOf(check),
            failure.getClass().getSimpleName(),
            failure.getMessage(),
            check.id(),
            check.pr());
  }

  private static String versionOf(StoredCheck check) {
    return "%s %s version %s, effective %s"
        .formatted(check.document(), check.kind(), check.version(), check.effectiveFrom());
  }

  static String decisionMessage(StoredCheck check, Decision decision) {
    String version = versionOf(check);
    return switch (decision.outcome()) {
      case SUPERSEDED ->
          "Official values superseded, not applied: %s\nCause: a later applicable check of the same version replaces it\nAction: none, the later check is applied instead (check %d, %s)"
              .formatted(version, check.id(), check.pr());
      case REFUSED ->
          "Official values NOT applied: %s\nCause: %s\nAction: fix the stored row or the document, then re-run the official values workflow (check %d, %s)"
              .formatted(version, reasonsInOneLine(decision.reasons()), check.id(), check.pr());
      case APPLIED -> appliedMessage(version, check, decision);
    };
  }

  private static String appliedMessage(String version, StoredCheck check, Decision decision) {
    return "Official values applied: %s\nRows: %d added, %d already stored and linked\nAction: none%s (check %d, %s)"
        .formatted(
            version,
            decision.rowsInserted(),
            decision.rowsLinked(),
            decision.warnings().isEmpty()
                ? ""
                : ", a newer version is in force, kept as adopted history: "
                    + warningsInOneLine(decision.warnings()),
            check.id(),
            check.pr());
  }

  private static String reasonsInOneLine(List<Reason> reasons) {
    return reasons.stream()
        .map(
            reason ->
                "%s %s %s%s"
                    .formatted(
                        reason.code(),
                        reason.fund() == null ? "-" : reason.fund(),
                        orDash(reason.isin()),
                        reason.detail() == null ? "" : " (" + reason.detail() + ")"))
        .collect(joining("; "));
  }

  private static String warningsInOneLine(List<Difference> warnings) {
    return warnings.stream()
        .map(
            warning ->
                "%s %s weight %s%% above hard limit %s%%"
                    .formatted(
                        warning.fund(),
                        orDash(warning.isin()),
                        orDash(warning.inDocument()),
                        orDash(warning.inDatabase())))
        .collect(joining("; "));
  }

  static String message(StoredCheck check) {
    return "Official values check, nothing applied: document=%s, version=%s, kind=%s, verdict=%s, pr=%s"
            .formatted(check.document(), check.version(), check.kind(), check.verdict(), check.pr())
        + section("Reasons", check.reasons(), OfficialValuesCheckNotifier::line)
        + section(
            "Differences (document vs database)",
            check.differences(),
            OfficialValuesCheckNotifier::line);
  }

  private static <T> String section(String title, List<T> items, Function<T, String> line) {
    return items.isEmpty()
        ? ""
        : items.stream().map(line).collect(joining("\n", "\n" + title + ":\n", ""));
  }

  private static String line(Reason reason) {
    return "- %s fund=%s, isin=%s, detail=%s"
        .formatted(reason.code(), reason.fund(), reason.isin(), reason.detail());
  }

  private static String line(Difference difference) {
    return "- %s %s %s: %s vs %s"
        .formatted(
            difference.fund(),
            orDash(difference.isin()),
            difference.field(),
            orDash(difference.inDocument()),
            orDash(difference.inDatabase()));
  }

  private static String orDash(@Nullable String value) {
    return value == null ? "-" : value;
  }
}
