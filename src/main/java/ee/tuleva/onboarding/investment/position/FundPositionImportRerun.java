package ee.tuleva.onboarding.investment.position;

import static ee.tuleva.onboarding.pipeline.PipelineRun.PipelineType.IMPORT;
import static ee.tuleva.onboarding.pipeline.PipelineRun.TriggerSource.MANUAL;

import ee.tuleva.onboarding.investment.event.RunFundPositionImportRequested;
import ee.tuleva.onboarding.pipeline.PipelineNotifier;
import ee.tuleva.onboarding.pipeline.PipelineTracker;
import lombok.RequiredArgsConstructor;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
public class FundPositionImportRerun {

  private static final String JOB_NAME = FundPositionImportJob.class.getSimpleName();

  private final FundPositionImportJob job;
  private final PipelineTracker pipelineTracker;
  private final PipelineNotifier pipelineNotifier;

  @EventListener(RunFundPositionImportRequested.class)
  void onFundPositionImportRequested() {
    pipelineTracker.start(IMPORT, JOB_NAME, MANUAL);
    try {
      job.runImportPipeline().failIfAnyDayCrashed();
    } catch (RuntimeException e) {
      pipelineTracker.runningStepsFailed(e.getMessage());
      throw e;
    } finally {
      pipelineNotifier.sendCompleted(pipelineTracker.current());
      pipelineTracker.clear();
    }
  }
}
