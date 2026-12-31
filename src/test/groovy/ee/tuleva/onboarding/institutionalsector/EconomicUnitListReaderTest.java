package ee.tuleva.onboarding.institutionalsector;

import static ee.tuleva.onboarding.institutionalsector.EconomicUnitListWorkbook.economicUnitList;
import static ee.tuleva.onboarding.institutionalsector.EconomicUnitListWorkbook.economicUnitListWithoutTheSectorColumn;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.List;
import org.junit.jupiter.api.Test;

class EconomicUnitListReaderTest {

  private static final InstitutionalSector HOLDING =
      new InstitutionalSector("12000001", "S127", "20", "24");
  private static final InstitutionalSector STATE_AGENCY_WITH_A_LETTER_CODE =
      new InstitutionalSector("E1234", "S1311", "1", null);

  private final EconomicUnitListReader reader = new EconomicUnitListReader();

  @Test
  void theListDateComesFromTheNameOfTheFirstSheet() {
    var list = reader.read(economicUnitList("Üksuste nimekiri 1.12.2026", HOLDING));

    assertThat(list).isEqualTo(new EconomicUnitList(LocalDate.of(2026, 12, 1), List.of(HOLDING)));
  }

  @Test
  void aRegistryCodeWrittenAsTextIsReadAsWrittenBesideNumericOnes() {
    var list =
        reader.read(
            economicUnitList(
                "Üksuste nimekiri 1.12.2026", HOLDING, STATE_AGENCY_WITH_A_LETTER_CODE));

    assertThat(list.sectors()).containsExactly(HOLDING, STATE_AGENCY_WITH_A_LETTER_CODE);
  }

  @Test
  void aListWhoseFirstSheetNameCarriesNoDateIsRefused() {
    var undated = economicUnitList("Üksuste nimekiri", HOLDING);

    assertThatThrownBy(() -> reader.read(undated)).isInstanceOf(IllegalStateException.class);
  }

  @Test
  void aListWithoutTheSectorColumnIsRefusedRatherThanStoredWithoutSectors() {
    var renamedColumn = economicUnitListWithoutTheSectorColumn(HOLDING);

    assertThatThrownBy(() -> reader.read(renamedColumn)).isInstanceOf(IllegalStateException.class);
  }

  @Test
  void aListWithTheHeaderButNoUnitsIsRefusedSoAnEmptyExportCannotEraseTheStoredOne() {
    var noUnits = economicUnitList("Üksuste nimekiri 1.12.2026");

    assertThatThrownBy(() -> reader.read(noUnits)).isInstanceOf(IllegalStateException.class);
  }

  @Test
  void aUnitWithoutASectorIsRefusedRatherThanStoredWithoutOne() {
    var unitWithoutSector =
        economicUnitList(
            "Üksuste nimekiri 1.12.2026", new InstitutionalSector("12000001", "", "20", null));

    assertThatThrownBy(() -> reader.read(unitWithoutSector))
        .isInstanceOf(IllegalStateException.class);
  }

  @Test
  void somethingOtherThanAWorkbookIsRefused() {
    var notAWorkbook = "<html>Not found</html>".getBytes(StandardCharsets.UTF_8);

    assertThatThrownBy(() -> reader.read(notAWorkbook)).isInstanceOf(IllegalStateException.class);
  }
}
