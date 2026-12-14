package ee.tuleva.onboarding.party;

import static ee.tuleva.onboarding.aml.AmlCheckType.CUSTODY_RIGHT;
import static org.assertj.core.api.Assertions.assertThat;

import ee.tuleva.onboarding.aml.AmlCheck;
import ee.tuleva.onboarding.aml.AmlCheckRepository;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.context.annotation.Import;

@DataJpaTest
@Import(RecordedGuardianCitizenship.class)
class RecordedGuardianCitizenshipTest {

  private static final String GUARDIAN = "38812121215";
  private static final String CO_PARENT = "38501010002";
  private static final String CHILD = "61506150006";

  @Autowired private AmlCheckRepository amlCheckRepository;
  @Autowired private RecordedGuardianCitizenship recordedGuardianCitizenship;

  @Test
  void readsTheCitizenshipTheLatestCustodyCheckRecordedForTheGuardian() {
    custodyCheck(Map.of("guardianPersonalCode", GUARDIAN, "guardianCitizenship", "EE"));
    custodyCheck(Map.of("guardianPersonalCode", GUARDIAN, "guardianCitizenship", "RU"));

    assertThat(recordedGuardianCitizenship.find(GUARDIAN, CHILD)).contains("RU");
  }

  @Test
  void doesNotTakeAnotherGuardiansCitizenshipForThisOnes() {
    custodyCheck(Map.of("guardianPersonalCode", CO_PARENT, "guardianCitizenship", "RU"));

    assertThat(recordedGuardianCitizenship.find(GUARDIAN, CHILD)).isEmpty();
  }

  @Test
  void isEmptyWhenTheCheckDidNotRecordACitizenship() {
    custodyCheck(Map.of("guardianPersonalCode", GUARDIAN));

    assertThat(recordedGuardianCitizenship.find(GUARDIAN, CHILD)).isEmpty();
  }

  private void custodyCheck(Map<String, Object> metadata) {
    amlCheckRepository.saveAndFlush(
        AmlCheck.builder()
            .personalCode(CHILD)
            .type(CUSTODY_RIGHT)
            .success(true)
            .metadata(metadata)
            .build());
  }
}
