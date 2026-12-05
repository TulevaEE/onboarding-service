package ee.tuleva.onboarding.investment.officialvalues;

import java.util.Optional;
import org.springframework.data.repository.Repository;

interface OfficialValuesCheckRepository extends Repository<OfficialValuesCheck, Long> {

  OfficialValuesCheck save(OfficialValuesCheck check);

  Optional<OfficialValuesCheck> findById(Long id);
}
