package ee.tuleva.onboarding.kyb;

import static ee.tuleva.onboarding.aml.AmlCheckType.*;
import static ee.tuleva.onboarding.aml.AmlCheckType.KYC_CHECK;
import static ee.tuleva.onboarding.aml.sanctions.ScreeningHit.POLITICALLY_EXPOSED;
import static ee.tuleva.onboarding.aml.sanctions.ScreeningHit.SANCTIONED;
import static ee.tuleva.onboarding.kyb.KybCheckType.*;
import static ee.tuleva.onboarding.kyb.KybKycStatus.COMPLETED;
import static ee.tuleva.onboarding.kyb.KybKycStatus.REJECTED;
import static ee.tuleva.onboarding.kyb.KybScreeningTrigger.RESCREENING;
import static ee.tuleva.onboarding.kyb.KybScreeningTrigger.SUBMISSION;
import static ee.tuleva.onboarding.kyb.KybTestFixtures.*;
import static ee.tuleva.onboarding.time.ClockHolder.aYearAgo;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;

import ee.tuleva.onboarding.aml.AmlCheck;
import ee.tuleva.onboarding.aml.AmlCheckRepository;
import ee.tuleva.onboarding.aml.AmlCheckType;
import ee.tuleva.onboarding.aml.sanctions.MatchResponse;
import ee.tuleva.onboarding.aml.sanctions.PepAndSanctionCheckService;
import ee.tuleva.onboarding.config.SharedIntegrationContext;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

@SpringBootTest
@SharedIntegrationContext
@MockitoBean(types = PepAndSanctionCheckService.class)
@Transactional
class KybEndToEndTest {

  @Autowired private KybScreeningService kybScreeningService;
  @Autowired private AmlCheckRepository amlCheckRepository;
  @Autowired private JsonMapper objectMapper;
  @Autowired private PepAndSanctionCheckService sanctionCheckService;

  @BeforeEach
  void setUp() {
    when(sanctionCheckService.matchCompany(any())).thenReturn(emptyMatchResponse());
  }

  // --- Rule 31: Single person OÜ ownership ---

  @Test
  void rule31_soleOwnerBoardMemberBeneficialOwner_allChecksPass() {
    var results = kybScreeningService.screen(rule31Pass(), SUBMISSION);

    assertThat(results).hasSize(14).allMatch(KybCheck::success);
    assertCheckPersisted(JAAN, KYB_SOLE_MEMBER_OWNERSHIP, true);
  }

  @Test
  void rule31_notBeneficialOwner_ownershipCheckFails() {
    var results = kybScreeningService.screen(rule31Fail_notBeneficialOwner(), SUBMISSION);

    assertCheckResult(results, SOLE_MEMBER_OWNERSHIP, false);
    assertCheckPersisted(JAAN, KYB_SOLE_MEMBER_OWNERSHIP, false);
  }

  // --- Rule 32: Two person OÜ ownership (both board members) ---

  @Test
  void rule32_twoBoardMembersFullOwnership_passes() {
    var results = kybScreeningService.screen(rule32Pass(), SUBMISSION);

    assertCheckResult(results, DUAL_MEMBER_OWNERSHIP, true);
    assertCheckPersisted(JAAN, KYB_DUAL_MEMBER_OWNERSHIP, true);
  }

  @Test
  void rule32_twoBoardMembersIncompleteOwnership_fails() {
    var results = kybScreeningService.screen(rule32Fail_incompleteOwnership(), SUBMISSION);

    assertCheckResult(results, DUAL_MEMBER_OWNERSHIP, false);
    assertCheckPersisted(JAAN, KYB_DUAL_MEMBER_OWNERSHIP, false);
  }

  // --- Rule 33: Two-person OÜ, single board member ---

  @Test
  void rule33_soleBoardMemberIsOwner_passes() {
    var results = kybScreeningService.screen(rule33Pass(), SUBMISSION);

    assertCheckResult(results, SINGLE_BOARD_MEMBER_OWNERSHIP, true);
    assertCheckPersisted(JAAN, KYB_SINGLE_BOARD_MEMBER_OWNERSHIP, true);
  }

  @Test
  void rule33_boardMemberOwnsNoShares_fails() {
    var results = kybScreeningService.screen(rule33Fail_boardMemberOwnsNoShares(), SUBMISSION);

    assertCheckResult(results, SINGLE_BOARD_MEMBER_OWNERSHIP, false);
    assertCheckPersisted(JAAN, KYB_SINGLE_BOARD_MEMBER_OWNERSHIP, false);
  }

  @Test
  void rule33_incompleteOwnership_fails() {
    var results = kybScreeningService.screen(rule33Fail_incompleteOwnership(), SUBMISSION);

    assertCheckResult(results, SINGLE_BOARD_MEMBER_OWNERSHIP, false);
    assertCheckPersisted(JAAN, KYB_SINGLE_BOARD_MEMBER_OWNERSHIP, false);
  }

  // --- Rule 34: Company active ---

  @Test
  void rule34_activeCompany_passes() {
    var results = kybScreeningService.screen(rule34Pass(), SUBMISSION);

    assertCheckResult(results, COMPANY_ACTIVE, true);
    assertCheckPersisted(JAAN, KYB_COMPANY_ACTIVE, true);
  }

  @Test
  void rule34_companyInLiquidation_fails() {
    var results = kybScreeningService.screen(rule34Fail_companyInLiquidation(), SUBMISSION);

    assertCheckResult(results, COMPANY_ACTIVE, false);
    assertCheckPersisted(JAAN, KYB_COMPANY_ACTIVE, false);
  }

  // --- Rule 35: Data change detection ---

  @Test
  @SuppressWarnings("unchecked")
  void rule35_companyDataChangedBetweenScreenings_detected() {
    kybScreeningService.screen(rule31Pass(), SUBMISSION);

    var secondResults = kybScreeningService.screen(rule34Fail_companyInLiquidation(), RESCREENING);

    var dataChangedCheck = secondResults.stream().filter(c -> c.type() == DATA_CHANGED).findFirst();
    assertThat(dataChangedCheck).isPresent();
    assertThat(dataChangedCheck.get().success()).isFalse();
    var changes = (List<Map<String, Object>>) dataChangedCheck.get().metadata().get("changes");
    assertThat(changes).anyMatch(c -> "COMPANY_ACTIVE".equals(c.get("check")));
  }

  // --- Rule 36: Related person not Estonian citizen or resident ---

  @Test
  void rule36_relatedPersonNotCitizen_kycRejected_fails() {
    var results = kybScreeningService.screen(rule36Fail_relatedPersonNotCitizen(), SUBMISSION);

    assertCheckResult(results, RELATED_PERSONS_KYC, false);
    assertCheckPersisted(JAAN, KYB_RELATED_PERSONS_KYC, false);
  }

  // --- Rule 37: Related person from high-risk country ---

  @Test
  void rule37_relatedPersonHighRiskCountry_kycRejected_fails() {
    var results = kybScreeningService.screen(rule37Fail_relatedPersonHighRiskCountry(), SUBMISSION);

    assertCheckResult(results, RELATED_PERSONS_KYC, false);
  }

  // --- Rule 39: Related person sanctioned ---

  @Test
  void rule39_relatedPersonSanctioned_kycRejected_fails() {
    var results = kybScreeningService.screen(rule39Fail_relatedPersonSanctioned(), SUBMISSION);

    assertCheckResult(results, RELATED_PERSONS_KYC, false);
  }

  // --- Rule 40: Related person not citizen but is resident ---

  @Test
  void rule40_relatedPersonNotCitizenButResident_kycUnknown_fails() {
    var results =
        kybScreeningService.screen(rule40Fail_relatedPersonNotCitizenButResident(), SUBMISSION);

    assertCheckResult(results, RELATED_PERSONS_KYC, false);
  }

  // --- Rules 36-40: All related persons passed KYC ---

  @Test
  void rules36to40_allRelatedPersonsPassedKyc_passes() {
    var results = kybScreeningService.screen(rules36to40Pass_allKycCompleted(), SUBMISSION);

    assertCheckResult(results, RELATED_PERSONS_KYC, true);
  }

  @Test
  void rules36to40_kycStatusLookedUpFromDatabase() {
    amlCheckRepository.save(
        AmlCheck.builder()
            .personalCode(JAAN.value())
            .type(KYC_CHECK)
            .success(true)
            .metadata(Map.of())
            .build());
    amlCheckRepository.save(
        AmlCheck.builder()
            .personalCode(MARI.value())
            .type(KYC_CHECK)
            .success(false)
            .metadata(Map.of())
            .build());

    var person1 = boardMemberOwner(JAAN, 50.0).kycStatus(COMPLETED).build();
    var person2 = boardMemberOwner(MARI, 50.0).kycStatus(REJECTED).build();
    var data =
        new KybCompanyData(
            VALID_COMPANY,
            JAAN,
            CompanyStatus.R,
            List.of(person1, person2),
            totalOwnershipOf(List.of(person1, person2)),
            VALID_CERT,
            "EE",
            "Harju maakond, Tallinn, Pärnu mnt 1",
            null,
            List.of(),
            new RegisterHistory(List.of(), List.of(), List.of()));

    var results = kybScreeningService.screen(data, SUBMISSION);

    assertCheckResult(results, RELATED_PERSONS_KYC, false);
  }

  // --- Rule 41: High-risk NACE code ---

  @Test
  void rule41_safeNaceCode_passes() {
    var results = kybScreeningService.screen(rule41Pass(), SUBMISSION);

    assertCheckResult(results, HIGH_RISK_NACE, true);
  }

  @Test
  void rule41_highRiskNaceCode_fails() {
    var results = kybScreeningService.screen(rule41Fail_highRiskNace(), SUBMISSION);

    assertCheckResult(results, HIGH_RISK_NACE, false);
    assertCheckPersisted(JAAN, KYB_HIGH_RISK_NACE, false);
  }

  // --- Rule 43: Company sanctions ---

  @Test
  void rule43_noSanctionsMatch_passes() {
    var results = kybScreeningService.screen(rule43Pass(), SUBMISSION);

    assertCheckResult(results, COMPANY_SANCTION, true);
    assertCheckPersisted(JAAN, KYB_COMPANY_SANCTION, true);
  }

  @Test
  void rule43_companySanctioned_fails() {
    when(sanctionCheckService.matchCompany(any())).thenReturn(companySanctionHit());

    var results = kybScreeningService.screen(rule43Pass(), SUBMISSION);

    assertCheckResult(results, COMPANY_SANCTION, false);
    assertCheckPersisted(JAAN, KYB_COMPANY_SANCTION, false);
  }

  // --- Rule 44: EU PEP (medium risk, passes) ---

  @Test
  void rule44_companyConnectedToEuPep_passes() {
    when(sanctionCheckService.matchCompany(any())).thenReturn(euPepMatchWithoutAHit());

    var results = kybScreeningService.screen(rule44Pass(), SUBMISSION);

    assertCheckResult(results, COMPANY_PEP, true);
  }

  // --- Rule 45: Non-EU PEP ---

  @Test
  void rule45_noPepMatch_passes() {
    var results = kybScreeningService.screen(rule45Pass(), SUBMISSION);

    assertCheckResult(results, COMPANY_PEP, true);
    assertCheckPersisted(JAAN, KYB_COMPANY_PEP, true);
  }

  @Test
  void rule45_companyConnectedToNonEuPep_fails() {
    when(sanctionCheckService.matchCompany(any())).thenReturn(nonEuPepHit());

    var results = kybScreeningService.screen(rule45Pass(), SUBMISSION);

    assertCheckResult(results, COMPANY_PEP, false);
    assertCheckPersisted(JAAN, KYB_COMPANY_PEP, false);
  }

  // --- Rule 50: Legal form ---

  @Test
  void rule50_legalFormIsOÜ_passes() {
    var results = kybScreeningService.screen(rule50Pass(), SUBMISSION);

    assertCheckResult(results, COMPANY_LEGAL_FORM, true);
  }

  @Test
  void rule50_legalFormIsNotOÜ_fails() {
    var results = kybScreeningService.screen(rule50Fail_notOÜ(), SUBMISSION);

    assertCheckResult(results, COMPANY_LEGAL_FORM, false);
    assertCheckPersisted(JAAN, KYB_COMPANY_LEGAL_FORM, false);
  }

  // --- Self certification ---

  @Test
  void selfCertification_allConfirmed_passes() {
    var results = kybScreeningService.screen(selfCertificationPass(), SUBMISSION);

    assertCheckResult(results, SELF_CERTIFICATION, true);
    assertCheckPersisted(JAAN, KYB_SELF_CERTIFICATION, true);
  }

  @Test
  void selfCertification_notConfirmed_fails() {
    var results = kybScreeningService.screen(selfCertificationFail(), SUBMISSION);

    assertCheckResult(results, SELF_CERTIFICATION, false);
    assertCheckPersisted(JAAN, KYB_SELF_CERTIFICATION, false);
  }

  // --- Special case: >2 related persons ---

  @Test
  void threeRelatedPersons_companyStructureFails() {
    var results = kybScreeningService.screen(threeRelatedPersons(), SUBMISSION);

    assertCheckResult(results, COMPANY_STRUCTURE, false);
    var types = results.stream().map(KybCheck::type).toList();
    assertThat(types)
        .doesNotContain(
            SOLE_MEMBER_OWNERSHIP, DUAL_MEMBER_OWNERSHIP, SINGLE_BOARD_MEMBER_OWNERSHIP);
    assertCheckPersisted(JAAN, KYB_COMPANY_STRUCTURE, false);
  }

  // --- Special case: all checks persisted ---

  @Test
  void allChecksPersistedToAmlCheckRepository() {
    kybScreeningService.screen(rule31Pass(), SUBMISSION);

    var amlChecks =
        amlCheckRepository.findAllByPersonalCodeAndCreatedTimeAfter(JAAN.value(), aYearAgo());
    assertThat(amlChecks)
        .extracting(AmlCheck::getType)
        .containsExactlyInAnyOrder(
            KYB_COMPANY_STRUCTURE,
            KYB_SOLE_MEMBER_OWNERSHIP,
            KYB_COMPANY_ACTIVE,
            KYB_RELATED_PERSONS_KYC,
            KYB_COMPANY_SANCTION,
            KYB_COMPANY_PEP,
            KYB_HIGH_RISK_NACE,
            KYB_COMPANY_LEGAL_FORM,
            KYB_COMPANY_REGISTERED_IN_ESTONIA,
            KYB_SELF_CERTIFICATION,
            KYB_COMPANY_PARTIES,
            KYB_OWNERSHIP_HISTORY,
            KYB_ANNUAL_REPORTS,
            KYB_DATA_CHANGED);
    assertThat(amlChecks).allMatch(AmlCheck::isSuccess);
  }

  // --- Helpers ---

  private void assertCheckResult(List<KybCheck> results, KybCheckType type, boolean expected) {
    var check = results.stream().filter(c -> c.type() == type).findFirst();
    assertThat(check).as("Expected check %s to be present", type).isPresent();
    assertThat(check.get().success())
        .as("Expected check %s success=%s", type, expected)
        .isEqualTo(expected);
  }

  private void assertCheckPersisted(
      PersonalCode personalCode, AmlCheckType type, boolean expectedSuccess) {
    var checks =
        amlCheckRepository.findAllByPersonalCodeAndCreatedTimeAfter(
            personalCode.value(), aYearAgo());
    var matching = checks.stream().filter(c -> c.getType() == type).findFirst();
    assertThat(matching).as("Expected AmlCheck %s to be persisted", type).isPresent();
    assertThat(matching.get().isSuccess()).isEqualTo(expectedSuccess);
  }

  private MatchResponse emptyMatchResponse() {
    return new MatchResponse(
        objectMapper.createArrayNode(), objectMapper.createObjectNode(), Set.of());
  }

  private MatchResponse companySanctionHit() {
    return new MatchResponse(
        resultsWithTopic("sanction", "ru"), objectMapper.createObjectNode(), Set.of(SANCTIONED));
  }

  private MatchResponse euPepMatchWithoutAHit() {
    return new MatchResponse(
        resultsWithTopic("role.pep", "ee"), objectMapper.createObjectNode(), Set.of());
  }

  private MatchResponse nonEuPepHit() {
    return new MatchResponse(
        resultsWithTopic("role.pep", "ru"),
        objectMapper.createObjectNode(),
        Set.of(POLITICALLY_EXPOSED));
  }

  private ArrayNode resultsWithTopic(String topic, String country) {
    ArrayNode results = objectMapper.createArrayNode();
    ObjectNode node = objectMapper.createObjectNode();
    node.put("match", true);
    node.put("id", "Q123");
    ObjectNode properties = objectMapper.createObjectNode();
    ArrayNode topics = objectMapper.createArrayNode();
    topics.add(topic);
    properties.set("topics", topics);
    ArrayNode countries = objectMapper.createArrayNode();
    countries.add(country);
    properties.set("country", countries);
    node.set("properties", properties);
    results.add(node);
    return results;
  }
}
