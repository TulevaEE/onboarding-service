package ee.tuleva.onboarding.institutionalsector;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

@Slf4j
@Service
@RequiredArgsConstructor
class InstitutionalSectorImporter {

  private final EconomicUnitListClient client;
  private final EconomicUnitListReader reader;
  private final InstitutionalSectorRepository repository;

  void importList() {
    var list = reader.read(client.download());
    repository.replaceList(list);
    log.info(
        "Imported the economic unit list: listDate={}, units={}",
        list.listDate(),
        list.sectors().size());
  }
}
