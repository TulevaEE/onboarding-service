package ee.tuleva.onboarding.investment.position;

import static ee.tuleva.onboarding.pipeline.PipelineStep.POSITION_IMPORT;

import ee.tuleva.onboarding.investment.position.FundPositionImportService.ImportResult;
import ee.tuleva.onboarding.investment.report.ReportProvider;
import ee.tuleva.onboarding.pipeline.PipelineTracker;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import lombok.RequiredArgsConstructor;

@RequiredArgsConstructor
class PositionImportRun {

  private final ReportProvider provider;
  private final List<LocalDate> crashedDates = new ArrayList<>();
  private final Set<String> crashErrors = new LinkedHashSet<>();
  private int imported;
  private int updated;

  void add(ImportResult result) {
    imported += result.imported();
    updated += result.updated();
  }

  void crashed(LocalDate date, Exception error) {
    crashedDates.add(date);
    crashErrors.add(error.getClass().getSimpleName());
  }

  void reportTo(PipelineTracker tracker) {
    if (!crashedDates.isEmpty()) {
      tracker.stepFailed(POSITION_IMPORT, crashDetail());
    } else if (importedNothing()) {
      tracker.stepCompleted(POSITION_IMPORT);
    } else {
      tracker.stepCompleted(POSITION_IMPORT, totals());
    }
  }

  void failIfAnyDayCrashed() {
    if (!crashedDates.isEmpty()) {
      throw new IllegalStateException(crashDetail());
    }
  }

  private String crashDetail() {
    var crash =
        "Position import crashed, cause in the application log: provider=%s, dates=%s, error=%s"
            .formatted(provider, crashedDates, String.join(", ", crashErrors));
    return importedNothing() ? crash : crash + ", imported=" + totals();
  }

  private boolean importedNothing() {
    return imported == 0 && updated == 0;
  }

  private String totals() {
    return "%d new, %d updated".formatted(imported, updated);
  }
}
