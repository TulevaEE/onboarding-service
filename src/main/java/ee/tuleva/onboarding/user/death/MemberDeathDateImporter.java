package ee.tuleva.onboarding.user.death;

import static java.util.Comparator.naturalOrder;
import static java.util.function.BinaryOperator.maxBy;
import static java.util.stream.Collectors.toMap;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.URI;
import java.util.List;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

@Slf4j
@Service
@RequiredArgsConstructor
class MemberDeathDateImporter {

  private final DeathDataClient client;
  private final DeathDataReader reader;
  private final MemberDeathDateRepository repository;

  @Value("${death-data.urls}")
  private final List<URI> deathDataUrls;

  void importDatesOfDeath() {
    var memberPersonalCodes = repository.memberPersonalCodes();
    var datesOfDeath =
        deathDataUrls.stream()
            .flatMap(url -> datesOfDeath(url, memberPersonalCodes).stream())
            .collect(toMap(DateOfDeath::personalCode, DateOfDeath::date, maxBy(naturalOrder())));
    repository.saveDatesOfDeath(datesOfDeath);
    log.info(
        "Imported dates of death of members: files={}, members={}, deceasedMembers={}",
        deathDataUrls.size(),
        memberPersonalCodes.size(),
        datesOfDeath.size());
  }

  private List<DateOfDeath> datesOfDeath(URI url, Set<String> personalCodes) {
    try (var csv = client.download(url)) {
      return reader.datesOfDeath(csv, personalCodes);
    } catch (IOException e) {
      throw new UncheckedIOException("Failed to download death data: url=" + url, e);
    }
  }
}
