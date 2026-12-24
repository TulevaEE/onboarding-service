package ee.tuleva.onboarding.investment.transaction.ingest;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.then;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class OrderEmailCopyImportJobTest {

  @Mock OrderEmailCopyImporter importer;
  @InjectMocks OrderEmailCopyImportJob job;

  @Test
  void eachRunImportsTheCopiesNotImportedYet() {
    given(importer.importNew()).willReturn(2);

    job.run();

    then(importer).should().importNew();
  }

  @Test
  void aRunThatCannotListTheCopiesLeavesTheNextRunToRetry() {
    given(importer.importNew()).willThrow(new IllegalStateException("S3 unavailable"));

    assertThatCode(job::run).doesNotThrowAnyException();
  }
}
