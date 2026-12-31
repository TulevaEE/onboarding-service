package ee.tuleva.onboarding.institutionalsector;

import static org.mockito.BDDMockito.then;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class InstitutionalSectorImportJobTest {

  @Mock InstitutionalSectorImporter importer;
  @InjectMocks InstitutionalSectorImportJob job;

  @Test
  void theWeeklyRunImportsTheStatisticsList() {
    job.importList();

    then(importer).should().importList();
  }
}
