package ee.tuleva.onboarding.investment.position;

import ee.tuleva.onboarding.investment.event.RunFundPositionImportRequested;
import ee.tuleva.onboarding.pipeline.PipelineRunner;
import lombok.RequiredArgsConstructor;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
public class FundPositionImportRerun {

  private static final String JOB_NAME = FundPositionImportJob.class.getSimpleName();

  private final FundPositionImportJob job;
  private final PipelineRunner pipelineRunner;

  @EventListener(RunFundPositionImportRequested.class)
  void onFundPositionImportRequested() {
    pipelineRunner.rerunImport(JOB_NAME, job::runImportPipeline);
  }
}
