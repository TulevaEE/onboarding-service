package ee.tuleva.onboarding.user.death;

import static org.mockito.BDDMockito.then;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class MemberDeathDateImportJobTest {

  @Mock MemberDeathDateImporter importer;
  @InjectMocks MemberDeathDateImportJob job;

  @Test
  void theWeeklyRunImportsTheMembersDatesOfDeath() {
    job.importDatesOfDeath();

    then(importer).should().importDatesOfDeath();
  }
}
