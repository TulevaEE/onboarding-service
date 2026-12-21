package ee.tuleva.onboarding.kyb.screener;

import static ee.tuleva.onboarding.kyb.KybCheckType.COMPANY_PEP;
import static ee.tuleva.onboarding.kyb.KybCheckType.COMPANY_SANCTION;

import ee.tuleva.onboarding.aml.sanctions.MatchResponse;
import ee.tuleva.onboarding.aml.sanctions.PepAndSanctionCheckService;
import ee.tuleva.onboarding.aml.sanctions.ScreenedCompany;
import ee.tuleva.onboarding.kyb.KybCheck;
import ee.tuleva.onboarding.kyb.KybCompanyData;
import java.util.List;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
public class CompanySanctionScreener implements KybScreener {

  private final PepAndSanctionCheckService sanctionCheckService;

  @Override
  public List<KybCheck> screen(KybCompanyData companyData) {
    var company = companyData.company();
    return screen(new ScreenedCompany(company.name(), company.registryCode().value()));
  }

  public List<KybCheck> screen(ScreenedCompany company) {
    var response = sanctionCheckService.matchCompany(company);
    return List.of(
        new KybCheck(COMPANY_SANCTION, !response.sanctionHit(), buildMetadata(response)),
        new KybCheck(COMPANY_PEP, !response.pepHit(), buildMetadata(response)));
  }

  private Map<String, Object> buildMetadata(MatchResponse response) {
    return Map.of("results", response.results().toString(), "query", response.query().toString());
  }
}
