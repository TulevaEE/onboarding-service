package ee.tuleva.onboarding.investment.officialvalues;

import static ee.tuleva.onboarding.investment.officialvalues.OfficialValueKind.FUND_LIMIT;
import static ee.tuleva.onboarding.investment.officialvalues.OfficialValuesCheck.ValueField.MIN_TRANSACTION;
import static ee.tuleva.onboarding.investment.officialvalues.OfficialValuesCheck.Verdict.APPLICABLE;
import static ee.tuleva.onboarding.investment.officialvalues.OfficialValuesCheck.Verdict.INVALID;
import static ee.tuleva.onboarding.tulevafund.TulevaFund.TUK00;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.then;
import static org.mockito.Mockito.never;
import static org.springframework.http.MediaType.APPLICATION_JSON;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import ee.tuleva.onboarding.admin.StatedMachine;
import ee.tuleva.onboarding.admin.StatedOperator;
import ee.tuleva.onboarding.investment.officialvalues.OfficialValuesCheck.Difference;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

@WebMvcTest(OfficialValuesCheckController.class)
@WithMockUser
class OfficialValuesCheckControllerTest {

  private static final String PATH = "/admin/official-values/check";
  private static final StatedMachine WORKFLOW =
      new StatedMachine("officialvaluestest", "https://example.org/runs/1", "jti-1");
  private static final String BODY =
      """
      {"document": "knowledge/example.md",
       "commit": "0123456789abcdef0123456789abcdef01234567",
       "version": "01.12.2026",
       "effectiveFrom": "2026-12-01",
       "pr": "https://example.org/pull/1",
       "protokoll": "https://example.org/decision/1",
       "kind": "FUND_LIMIT",
       "rows": [{"fund": "TUK00", "effectiveDate": "2026-12-01", "reserveSoft": "200000",
                 "reserveHard": "100000", "minTransaction": "40000"}]}
      """;

  @Autowired private MockMvc mockMvc;

  @MockitoBean private OfficialValuesCheckService service;

  @Test
  void aCheckStatedByTheMachineIsRunAndItsVerdictAndDifferencesReturned() throws Exception {
    given(service.check(expectedRequest(), WORKFLOW))
        .willReturn(
            new OfficialValuesCheckResponse(
                7L,
                APPLICABLE,
                List.of(),
                List.of(new Difference(TUK00, null, MIN_TRANSACTION, "40000", "50000"))));

    mockMvc
        .perform(
            post(PATH)
                .with(csrf())
                .requestAttr(StatedMachine.ATTRIBUTE, WORKFLOW)
                .contentType(APPLICATION_JSON)
                .content(BODY))
        .andExpect(status().isOk())
        .andExpect(
            content()
                .json(
                    """
                    {"id": 7, "verdict": "APPLICABLE", "reasons": [],
                     "differences": [{"fund": "TUK00", "isin": null, "field": "MIN_TRANSACTION",
                                      "inDocument": "40000", "inDatabase": "50000"}]}
                    """));
  }

  @Test
  void aCheckWithoutAMachineStatementIsUnauthorizedAndNothingIsChecked() throws Exception {
    mockMvc
        .perform(post(PATH).with(csrf()).contentType(APPLICATION_JSON).content(BODY))
        .andExpect(status().isUnauthorized());

    then(service).shouldHaveNoInteractions();
  }

  @Test
  void anOperatorStatementIsNotEnoughToSendOfficialValues() throws Exception {
    mockMvc
        .perform(
            post(PATH)
                .with(csrf())
                .requestAttr(
                    StatedOperator.ATTRIBUTE,
                    new StatedOperator("operator@tuleva.ee", "Test Operator", "jti-2"))
                .contentType(APPLICATION_JSON)
                .content(BODY))
        .andExpect(status().isUnauthorized());

    then(service).shouldHaveNoInteractions();
  }

  @Test
  void aCheckWithoutAKindIsABadRequest() throws Exception {
    mockMvc
        .perform(
            post(PATH)
                .with(csrf())
                .requestAttr(StatedMachine.ATTRIBUTE, WORKFLOW)
                .contentType(APPLICATION_JSON)
                .content(BODY.replace("\"kind\": \"FUND_LIMIT\",", "")))
        .andExpect(status().isBadRequest());

    then(service).should(never()).check(any(), any());
  }

  @Test
  void aCheckOfAnUnparseableDocumentNeedsNoVersionOrRows() throws Exception {
    given(service.check(any(), any()))
        .willReturn(new OfficialValuesCheckResponse(8L, INVALID, List.of(), List.of()));

    mockMvc
        .perform(
            post(PATH)
                .with(csrf())
                .requestAttr(StatedMachine.ATTRIBUTE, WORKFLOW)
                .contentType(APPLICATION_JSON)
                .content(
                    """
                    {"document": "knowledge/example.md",
                     "commit": "0123456789abcdef0123456789abcdef01234567",
                     "kind": "FUND_LIMIT", "rows": [], "parseError": "table width differs"}
                    """))
        .andExpect(status().isOk());
  }

  @Test
  void aCheckWithoutAVersionThatGivesNoParseErrorIsABadRequest() throws Exception {
    mockMvc
        .perform(
            post(PATH)
                .with(csrf())
                .requestAttr(StatedMachine.ATTRIBUTE, WORKFLOW)
                .contentType(APPLICATION_JSON)
                .content(BODY.replace("\"version\": \"01.12.2026\",", "")))
        .andExpect(status().isBadRequest());

    then(service).should(never()).check(any(), any());
  }

  private static OfficialValuesCheckRequest expectedRequest() {
    return new OfficialValuesCheckRequest(
        "knowledge/example.md",
        "0123456789abcdef0123456789abcdef01234567",
        "01.12.2026",
        LocalDate.of(2026, 12, 1),
        "https://example.org/pull/1",
        "https://example.org/decision/1",
        FUND_LIMIT,
        List.of(
            Map.of(
                "fund", "TUK00",
                "effectiveDate", "2026-12-01",
                "reserveSoft", "200000",
                "reserveHard", "100000",
                "minTransaction", "40000")),
        null);
  }
}
