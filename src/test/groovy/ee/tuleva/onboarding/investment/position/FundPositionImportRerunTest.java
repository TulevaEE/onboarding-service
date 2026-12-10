package ee.tuleva.onboarding.investment.position;

import static ee.tuleva.onboarding.investment.report.ReportProvider.SEB;
import static ee.tuleva.onboarding.pipeline.PipelineRun.PipelineType.IMPORT;
import static ee.tuleva.onboarding.pipeline.PipelineRun.TriggerSource.MANUAL;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.inOrder;

import ee.tuleva.onboarding.pipeline.PipelineNotifier;
import ee.tuleva.onboarding.pipeline.PipelineRun;
import ee.tuleva.onboarding.pipeline.PipelineTracker;
import java.time.LocalDate;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class FundPositionImportRerunTest {

  private final PipelineRun rerunPipeline =
      new PipelineRun(IMPORT, "FundPositionImportJob", MANUAL);

  @Mock FundPositionImportJob job;
  @Mock PipelineTracker pipelineTracker;
  @Mock PipelineNotifier pipelineNotifier;

  @InjectMocks FundPositionImportRerun rerun;

  @Test
  void aRerunWhoseImportCrashedOnADayPostsItsImportPipelineAndFails() {
    var crashed = new PositionImportRun(SEB);
    crashed.crashed(LocalDate.parse("2026-12-03"), new IllegalStateException("unparseable row"));
    given(job.runImportPipeline()).willReturn(crashed);
    given(pipelineTracker.current()).willReturn(rerunPipeline);

    assertThatThrownBy(rerun::onFundPositionImportRequested)
        .isInstanceOf(IllegalStateException.class);

    var inOrder = inOrder(pipelineTracker, job, pipelineNotifier);
    inOrder.verify(pipelineTracker).start(IMPORT, "FundPositionImportJob", MANUAL);
    inOrder.verify(job).runImportPipeline();
    inOrder.verify(pipelineNotifier).sendCompleted(rerunPipeline);
    inOrder.verify(pipelineTracker).clear();
  }

  @Test
  void aRerunWithoutACrashPostsItsImportPipelineAndCompletes() {
    given(job.runImportPipeline()).willReturn(new PositionImportRun(SEB));
    given(pipelineTracker.current()).willReturn(rerunPipeline);

    rerun.onFundPositionImportRequested();

    var inOrder = inOrder(pipelineTracker, job, pipelineNotifier);
    inOrder.verify(pipelineTracker).start(IMPORT, "FundPositionImportJob", MANUAL);
    inOrder.verify(job).runImportPipeline();
    inOrder.verify(pipelineNotifier).sendCompleted(rerunPipeline);
    inOrder.verify(pipelineTracker).clear();
  }

  @Test
  void aRerunWhoseChainThrowsFailsTheStepsItLeftRunningBeforePostingThem() {
    given(job.runImportPipeline()).willThrow(new IllegalStateException("fee sync failed"));
    given(pipelineTracker.current()).willReturn(rerunPipeline);

    assertThatThrownBy(rerun::onFundPositionImportRequested)
        .isInstanceOf(IllegalStateException.class);

    var inOrder = inOrder(pipelineNotifier, pipelineTracker);
    inOrder.verify(pipelineTracker).runningStepsFailed("fee sync failed");
    inOrder.verify(pipelineNotifier).sendCompleted(rerunPipeline);
    inOrder.verify(pipelineTracker).clear();
  }
}
