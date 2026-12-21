package ee.tuleva.onboarding.kyb.screener;

import static ee.tuleva.onboarding.aml.sanctions.ScreeningHit.POLITICALLY_EXPOSED;
import static ee.tuleva.onboarding.aml.sanctions.ScreeningHit.SANCTIONED;
import static ee.tuleva.onboarding.kyb.CompanyStatus.R;
import static ee.tuleva.onboarding.kyb.KybCheckType.COMPANY_PEP;
import static ee.tuleva.onboarding.kyb.KybCheckType.COMPANY_SANCTION;
import static ee.tuleva.onboarding.kyb.KybTestFixtures.boardMemberOwner;
import static ee.tuleva.onboarding.kyb.KybTestFixtures.totalOwnershipOf;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.mock;

import ee.tuleva.onboarding.aml.sanctions.MatchResponse;
import ee.tuleva.onboarding.aml.sanctions.PepAndSanctionCheckService;
import ee.tuleva.onboarding.aml.sanctions.ScreenedCompany;
import ee.tuleva.onboarding.aml.sanctions.ScreeningHit;
import ee.tuleva.onboarding.kyb.*;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

class CompanySanctionScreenerTest {

  private final JsonMapper objectMapper = JsonMapper.builder().build();
  private final PepAndSanctionCheckService sanctionCheckService =
      mock(PepAndSanctionCheckService.class);
  private final CompanySanctionScreener screener =
      new CompanySanctionScreener(sanctionCheckService);

  private static final CompanyDto COMPANY =
      new CompanyDto(new RegistryCode("12345678"), "Test OÜ", List.of("62011"), LegalForm.OÜ);

  @Test
  void aCompanyKnownOnlyByItsNameAndCodeIsScreenedByThem() {
    var company = new ScreenedCompany("MAASIKAS OÜ", "12345678");
    var response =
        new MatchResponse(
            sanctionAndPepResults(), objectMapper.createObjectNode(), Set.of(SANCTIONED));
    given(sanctionCheckService.matchCompany(company)).willReturn(response);

    assertThat(screener.screen(company))
        .containsExactly(
            new KybCheck(COMPANY_SANCTION, false, metadata(response)),
            new KybCheck(COMPANY_PEP, true, metadata(response)));
  }

  static Stream<Set<ScreeningHit>> everyCombinationOfHits() {
    return Stream.of(
        Set.of(),
        Set.of(SANCTIONED),
        Set.of(POLITICALLY_EXPOSED),
        Set.of(SANCTIONED, POLITICALLY_EXPOSED));
  }

  @ParameterizedTest
  @MethodSource("everyCombinationOfHits")
  void theResponsesHitsDecideBothChecksWhateverItsResults(Set<ScreeningHit> hits) {
    var match = new MatchResponse(sanctionAndPepResults(), objectMapper.createObjectNode(), hits);
    given(sanctionCheckService.matchCompany(any())).willReturn(match);
    assertThat(screener.screen(companyData()))
        .containsExactly(
            new KybCheck(COMPANY_SANCTION, !hits.contains(SANCTIONED), metadata(match)),
            new KybCheck(COMPANY_PEP, !hits.contains(POLITICALLY_EXPOSED), metadata(match)));

    var noMatch =
        new MatchResponse(objectMapper.createArrayNode(), objectMapper.createObjectNode(), hits);
    given(sanctionCheckService.matchCompany(any())).willReturn(noMatch);
    assertThat(screener.screen(companyData()))
        .containsExactly(
            new KybCheck(COMPANY_SANCTION, !hits.contains(SANCTIONED), metadata(noMatch)),
            new KybCheck(COMPANY_PEP, !hits.contains(POLITICALLY_EXPOSED), metadata(noMatch)));
  }

  private static Map<String, Object> metadata(MatchResponse response) {
    return Map.of("results", response.results().toString(), "query", response.query().toString());
  }

  private KybCompanyData companyData() {
    var person = boardMemberOwner("38501010001", 100.0).build();
    return new KybCompanyData(
        COMPANY,
        new PersonalCode("38501010001"),
        R,
        List.of(person),
        totalOwnershipOf(List.of(person)),
        new SelfCertification(true, true, true),
        "EE",
        "Harju maakond, Tallinn, Pärnu mnt 1",
        null,
        List.of(),
        new RegisterHistory(List.of(), List.of(), List.of()));
  }

  private ArrayNode sanctionAndPepResults() {
    return objectMapper.createArrayNode().add(matchNode("sanction")).add(matchNode("role.pep"));
  }

  private ObjectNode matchNode(String topic) {
    var node = objectMapper.createObjectNode();
    node.put("match", true);
    node.put("id", "Q123");
    var properties = objectMapper.createObjectNode();
    properties.set("topics", objectMapper.createArrayNode().add(topic));
    properties.set("country", objectMapper.createArrayNode().add("ru"));
    node.set("properties", properties);
    return node;
  }
}
