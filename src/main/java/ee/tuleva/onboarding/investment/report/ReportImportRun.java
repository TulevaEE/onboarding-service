package ee.tuleva.onboarding.investment.report;

import static ee.tuleva.onboarding.pipeline.PipelineStep.REPORT_IMPORT;

import ee.tuleva.onboarding.pipeline.PipelineTracker;
import java.util.ArrayList;
import java.util.List;

class ReportImportRun {

  private final List<String> failedImports = new ArrayList<>();

  void failed(String failedImport) {
    failedImports.add(failedImport);
  }

  void reportTo(PipelineTracker tracker) {
    if (failedImports.isEmpty()) {
      tracker.stepCompleted(REPORT_IMPORT);
    } else {
      tracker.stepFailed(
          REPORT_IMPORT,
          "Report import failed, cause in the application log: imports=" + failedImports);
    }
  }
}
