package ee.tuleva.onboarding.investment.officialvalues;

import org.springframework.data.repository.Repository;

interface OfficialValuesApplicationRepository extends Repository<OfficialValuesApplication, Long> {

  OfficialValuesApplication save(OfficialValuesApplication application);
}
