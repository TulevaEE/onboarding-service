package ee.tuleva.onboarding.institutionalsector;

import static java.sql.Types.VARCHAR;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

@Repository
@RequiredArgsConstructor
class InstitutionalSectorRepository {

  private final JdbcClient jdbcClient;

  @Transactional
  void replaceList(EconomicUnitList list) {
    jdbcClient
        .sql("DELETE FROM institutional_sector WHERE list_date = :listDate")
        .param("listDate", list.listDate())
        .update();
    var insert =
        jdbcClient
            .sql(
                """
                INSERT INTO institutional_sector (list_date, registry_code, esa_sector,
                  eesti_pank_client_identifier, eesti_pank_additional_identifier)
                VALUES (:listDate, :registryCode, :esaSector,
                  :eestiPankClientIdentifier, :eestiPankAdditionalIdentifier)
                """)
            .batch();
    list.sectors()
        .forEach(
            sector ->
                insert.entry(
                    entry ->
                        entry
                            .param("listDate", list.listDate())
                            .param("registryCode", sector.registryCode())
                            .param("esaSector", sector.esaSector())
                            .param("eestiPankClientIdentifier", sector.eestiPankClientIdentifier())
                            .param(
                                "eestiPankAdditionalIdentifier",
                                sector.eestiPankAdditionalIdentifier(),
                                VARCHAR)));
    insert.update();
  }
}
