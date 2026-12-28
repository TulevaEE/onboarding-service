package ee.tuleva.onboarding.analytics;

import ee.tuleva.onboarding.analytics.transaction.unitowner.UnitOwnerRepository;
import java.util.Collection;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
public class RegistryNames {

  private final UnitOwnerRepository unitOwnerRepository;

  public List<RegistryName> inLatestSnapshot(Collection<String> personalCodes) {
    return unitOwnerRepository.findNamesInLatestSnapshot(personalCodes);
  }
}
