package ee.tuleva.onboarding.investment.position;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.BDDMockito.then;
import static org.mockito.BDDMockito.willAnswer;

import ee.tuleva.onboarding.pipeline.PipelineRunner;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class FundPositionImportRerunTest {

  @Mock FundPositionImportJob job;
  @Mock PipelineRunner pipelineRunner;

  @InjectMocks FundPositionImportRerun rerun;

  @Test
  void aRerunImportsThePositionsUnderAManualImportPipeline() {
    willAnswer(
            invocation -> {
              invocation.<Runnable>getArgument(1).run();
              return null;
            })
        .given(pipelineRunner)
        .rerunImport(eq("FundPositionImportJob"), any());

    rerun.onFundPositionImportRequested();

    then(job).should().runImportPipeline();
  }
}
