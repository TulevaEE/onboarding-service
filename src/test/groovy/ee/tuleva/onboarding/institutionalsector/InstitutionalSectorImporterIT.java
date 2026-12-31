package ee.tuleva.onboarding.institutionalsector;

import static ee.tuleva.onboarding.institutionalsector.EconomicUnitListWorkbook.economicUnitList;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.BDDMockito.given;

import java.time.LocalDate;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.jdbc.test.autoconfigure.JdbcTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

@JdbcTest
@Import({
  InstitutionalSectorImporter.class,
  InstitutionalSectorRepository.class,
  EconomicUnitListReader.class
})
class InstitutionalSectorImporterIT {

  private static final LocalDate DECEMBER_2026_LIST = LocalDate.of(2026, 12, 1);
  private static final LocalDate DECEMBER_2027_LIST = LocalDate.of(2027, 12, 1);

  private static final InstitutionalSector HOLDING =
      new InstitutionalSector("12000001", "S127", "20", "24");
  private static final InstitutionalSector INVESTMENT_COMPANY =
      new InstitutionalSector("12000002", "S125", "20", null);
  private static final InstitutionalSector TRADING_COMPANY =
      new InstitutionalSector("12000003", "S11002-S11003", "8", null);
  private static final InstitutionalSector HOLDING_NOW_AN_INVESTMENT_COMPANY =
      new InstitutionalSector("12000001", "S125", "20", null);
  private static final InstitutionalSector COMPANY_ADDED_AFTER_PUBLICATION =
      new InstitutionalSector("12000004", "S126", "20", "23");

  @MockitoBean EconomicUnitListClient client;

  @Autowired InstitutionalSectorImporter importer;

  @Autowired JdbcClient jdbcClient;

  @Test
  void everyLegalEntityOnTheStatisticsListGetsItsSectorAndEestiPankIdentifiersForThatList() {
    given(client.download())
        .willReturn(
            economicUnitList(
                "Üksuste nimekiri 1.12.2026", HOLDING, INVESTMENT_COMPANY, TRADING_COMPANY));

    importer.importList();

    assertThat(sectorsOn(DECEMBER_2026_LIST))
        .containsExactlyInAnyOrder(HOLDING, INVESTMENT_COMPANY, TRADING_COMPANY);
  }

  @Test
  void importingTheListAgainReplacesItsRowsSoUnitsChangedOrAddedSincePublicationAreCurrent() {
    given(client.download())
        .willReturn(
            economicUnitList("Üksuste nimekiri 1.12.2026", HOLDING, TRADING_COMPANY),
            economicUnitList(
                "Üksuste nimekiri 1.12.2026",
                HOLDING_NOW_AN_INVESTMENT_COMPANY,
                COMPANY_ADDED_AFTER_PUBLICATION));

    importer.importList();
    importer.importList();

    assertThat(sectorsOn(DECEMBER_2026_LIST))
        .containsExactlyInAnyOrder(
            HOLDING_NOW_AN_INVESTMENT_COMPANY, COMPANY_ADDED_AFTER_PUBLICATION);
  }

  @Test
  void aListThatCannotBeReadLeavesTheStoredOneInPlace() {
    given(client.download())
        .willReturn(
            economicUnitList("Üksuste nimekiri 1.12.2026", HOLDING, TRADING_COMPANY),
            economicUnitList("Üksuste nimekiri 1.12.2026"));
    importer.importList();

    assertThatThrownBy(importer::importList).isInstanceOf(IllegalStateException.class);

    assertThat(sectorsOn(DECEMBER_2026_LIST)).containsExactlyInAnyOrder(HOLDING, TRADING_COMPANY);
  }

  @Test
  void aNewYearsListIsStoredBesideTheEarlierOneSoEachReportMonthCanUseTheListThatApplied() {
    given(client.download())
        .willReturn(
            economicUnitList("Üksuste nimekiri 1.12.2026", HOLDING),
            economicUnitList("Üksuste nimekiri 1.12.2027", HOLDING_NOW_AN_INVESTMENT_COMPANY));

    importer.importList();
    importer.importList();

    assertThat(sectorsOn(DECEMBER_2026_LIST)).containsExactly(HOLDING);
    assertThat(sectorsOn(DECEMBER_2027_LIST)).containsExactly(HOLDING_NOW_AN_INVESTMENT_COMPANY);
  }

  private List<InstitutionalSector> sectorsOn(LocalDate listDate) {
    return jdbcClient
        .sql(
            """
            SELECT registry_code, esa_sector, eesti_pank_client_identifier,
                   eesti_pank_additional_identifier
            FROM institutional_sector
            WHERE list_date = :listDate
            """)
        .param("listDate", listDate)
        .query(InstitutionalSector.class)
        .list();
  }
}
