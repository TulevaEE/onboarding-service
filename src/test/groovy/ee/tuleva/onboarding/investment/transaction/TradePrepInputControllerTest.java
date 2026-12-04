package ee.tuleva.onboarding.investment.transaction;

import static ee.tuleva.onboarding.investment.report.ReportType.POSITIONS;
import static ee.tuleva.onboarding.investment.report.ReportType.R45;
import static ee.tuleva.onboarding.investment.transaction.TradePrepInputStatus.BLOCKING;
import static ee.tuleva.onboarding.investment.transaction.TradePrepInputStatus.OK;
import static ee.tuleva.onboarding.tulevafund.TulevaFund.TKF100;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import ee.tuleva.onboarding.admin.StatedOperator;
import ee.tuleva.onboarding.investment.report.LoadSource;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

@WebMvcTest(TradePrepInputController.class)
@TestPropertySource(
    properties = {"admin.api-token=valid-token", "admin.operator-tokens.alice=alice-token"})
@Import({AdminTokenAuthenticator.class, AdminTokenConfiguration.class})
@WithMockUser
class TradePrepInputControllerTest {

  private static final LocalDate TRADE_DATE = LocalDate.of(2026, 11, 18);

  @Autowired private MockMvc mockMvc;
  @Autowired private JsonMapper jsonMapper;

  @MockitoBean private TradePrepInputs tradePrepInputs;

  @Test
  void listsTheDaysInputsWithTheirStatusDataDateSourceAndLoadTime() throws Exception {
    List<TradePrepInput> inputs =
        List.of(
            new TradePrepInput(
                POSITIONS,
                BLOCKING,
                List.of(
                    new FundGateFailure(
                        TKF100,
                        InputGateFailureKind.MISSING_POSITION_REPORT,
                        "SEB positsiooniraport puudub",
                        Map.of(
                            "reportTypes",
                            List.of("POSITIONS"),
                            "requiredReportDate",
                            "2026-11-17"))),
                null,
                null,
                null),
            new TradePrepInput(
                R45,
                OK,
                List.of(),
                TRADE_DATE,
                LoadSource.upload("alice"),
                Instant.parse("2026-11-18T08:30:00Z")));
    given(tradePrepInputs.on(TRADE_DATE)).willReturn(inputs);

    String body =
        mockMvc
            .perform(
                get("/admin/trade-prep/inputs")
                    .queryParam("date", "2026-11-18")
                    .with(csrf())
                    .header("X-Admin-Token", "alice-token"))
            .andExpect(status().isOk())
            .andReturn()
            .getResponse()
            .getContentAsString();

    assertThat(jsonMapper.readValue(body, new TypeReference<List<TradePrepInput>>() {}))
        .isEqualTo(inputs);
  }

  @Test
  void aBlockingInputNamesEachFundsFailureByItsKindNextToItsReason() throws Exception {
    given(tradePrepInputs.on(TRADE_DATE))
        .willReturn(
            List.of(
                new TradePrepInput(
                    R45,
                    BLOCKING,
                    List.of(
                        new FundGateFailure(
                            TKF100,
                            InputGateFailureKind.NO_R45_LOADED,
                            "R45 2026-11-18 puudub: lae R45 EPIS-ist",
                            Map.of("reportTypes", List.of("R45"), "reportDate", "2026-11-18"))),
                    null,
                    null,
                    null)));

    mockMvc
        .perform(
            get("/admin/trade-prep/inputs")
                .queryParam("date", "2026-11-18")
                .with(csrf())
                .header("X-Admin-Token", "alice-token"))
        .andExpect(status().isOk())
        .andExpect(
            content()
                .json(
                    """
                    [{"name": "R45",
                      "status": "BLOCKING",
                      "failures": [
                        {"fund": "TKF100",
                         "kind": "NO_R45_LOADED",
                         "reason": "R45 2026-11-18 puudub: lae R45 EPIS-ist",
                         "details": {"reportTypes": ["R45"], "reportDate": "2026-11-18"}}]}]
                    """));
  }

  @Test
  void refusesAnInvalidAdminToken() throws Exception {
    mockMvc
        .perform(
            get("/admin/trade-prep/inputs")
                .queryParam("date", "2026-11-18")
                .with(csrf())
                .header("X-Admin-Token", "wrong-token"))
        .andExpect(status().isUnauthorized());

    verifyNoInteractions(tradePrepInputs);
  }

  @Test
  void listsTheDaysInputsForThePersonTheDashboardStated() throws Exception {
    given(tradePrepInputs.on(TRADE_DATE)).willReturn(List.of());

    mockMvc
        .perform(
            get("/admin/trade-prep/inputs")
                .queryParam("date", "2026-11-18")
                .requestAttr(
                    StatedOperator.ATTRIBUTE,
                    new StatedOperator("operator@tuleva.ee", "Test Operator", "statement-1")))
        .andExpect(status().isOk());
  }

  @Test
  void refusesARequestWithNeitherATokenNorAStatedOperator() throws Exception {
    mockMvc
        .perform(get("/admin/trade-prep/inputs").queryParam("date", "2026-11-18"))
        .andExpect(status().isUnauthorized());

    verifyNoInteractions(tradePrepInputs);
  }
}
