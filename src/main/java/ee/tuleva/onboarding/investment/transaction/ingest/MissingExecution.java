package ee.tuleva.onboarding.investment.transaction.ingest;

import static ee.tuleva.onboarding.investment.transaction.ingest.MissingExecution.Stage.AWAITING_SEB_REPORT;
import static ee.tuleva.onboarding.investment.transaction.ingest.MissingExecution.Stage.LISTED_ELSEWHERE_BY_SEB;

import java.util.Map;
import org.jspecify.annotations.NullMarked;

@NullMarked
record MissingExecution(Stage stage, Map<String, String> details) {

  enum Stage {
    AWAITING_SEB_REPORT,
    MISSING_AFTER_SEB_REPORT,
    LISTED_ELSEWHERE_BY_SEB,
    SEB_REPORT_NOT_RECONCILED
  }

  MissingExecution {
    details = Map.copyOf(details);
  }

  static MissingExecution listedElsewhereBySeb(String listing) {
    return new MissingExecution(
        LISTED_ELSEWHERE_BY_SEB,
        Map.of("executionMissing", "no execution, " + listing, "sebListsElsewhere", listing));
  }

  boolean awaitsSebReport() {
    return stage == AWAITING_SEB_REPORT;
  }
}
