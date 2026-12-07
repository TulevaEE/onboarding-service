package ee.tuleva.onboarding.investment.admin;

import static ee.tuleva.onboarding.tulevafund.TulevaFund.TUK00;
import static java.nio.charset.StandardCharsets.UTF_8;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.springframework.http.MediaType.APPLICATION_JSON;
import static org.springframework.http.MediaType.TEXT_PLAIN;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import ee.tuleva.onboarding.admin.AdminTokenValidator;
import ee.tuleva.onboarding.investment.report.publishing.InvestmentReportFile;
import ee.tuleva.onboarding.investment.report.publishing.InvestmentReportFiles;
import ee.tuleva.onboarding.investment.report.publishing.InvestmentReportRefusedException;
import java.time.YearMonth;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

@WebMvcTest(InvestmentReportAdminController.class)
@Import({AdminTokenValidator.class, InvestmentReportRefusalAdvice.class})
@TestPropertySource(properties = {"admin.api-token=valid-token", "admin.ops-token=ops-token"})
@WithMockUser
class InvestmentReportAdminControllerTest {

  private static final YearMonth OCTOBER = YearMonth.of(2026, 10);
  private static final String TUK00_OCTOBER_FILENAME =
      "tuleva-maailma-volakirjade-pensionifondi-investeeringute-aruanne-2026-10.pdf";

  @Autowired private MockMvc mockMvc;

  @MockitoBean private InvestmentReportFiles reportFiles;

  @ParameterizedTest
  @ValueSource(strings = {"ops-token", "valid-token"})
  void answersTheFundsReportForTheMonthToTheOpsAndTheAdminToken(String token) throws Exception {
    given(reportFiles.fileFor(TUK00, OCTOBER))
        .willReturn(
            InvestmentReportFile.of(
                TUK00, OCTOBER, TUK00_OCTOBER_FILENAME, new byte[] {0x25, 0x50, 0x44, 0x46}));

    mockMvc
        .perform(get("/admin/investment-reports/TUK00/2026-10").header("X-Admin-Token", token))
        .andExpect(status().isOk())
        .andExpect(content().contentTypeCompatibleWith(APPLICATION_JSON))
        .andExpect(jsonPath("$.fund").value("TUK00"))
        .andExpect(jsonPath("$.month").value("2026-10"))
        .andExpect(jsonPath("$.filename").value(TUK00_OCTOBER_FILENAME))
        .andExpect(jsonPath("$.pdf").value("JVBERg=="));
  }

  @Test
  void answersARefusedReportWithAConflictCarryingTheReasonAsPlainText() throws Exception {
    var reason = "TUK00 has no published NAV in 2026-10, so its report cannot be made";
    given(reportFiles.fileFor(TUK00, OCTOBER))
        .willThrow(new InvestmentReportRefusedException(reason));

    mockMvc
        .perform(
            get("/admin/investment-reports/TUK00/2026-10").header("X-Admin-Token", "ops-token"))
        .andExpect(status().isConflict())
        .andExpect(content().contentTypeCompatibleWith(TEXT_PLAIN))
        .andExpect(content().string(reason));
  }

  @Test
  void answersARefusalAsUtf8SoTheToleranceDashReachesTheGateway() throws Exception {
    var reason =
        "TUK00's assets add up to 97.00% of its NAV on 2026-10-30, outside 98.5–101.5%, so its"
            + " report was not made";
    given(reportFiles.fileFor(TUK00, OCTOBER))
        .willThrow(new InvestmentReportRefusedException(reason));

    mockMvc
        .perform(
            get("/admin/investment-reports/TUK00/2026-10").header("X-Admin-Token", "ops-token"))
        .andExpect(status().isConflict())
        .andExpect(content().bytes(reason.getBytes(UTF_8)));
  }

  @Test
  void refusesAnUnknownToken() throws Exception {
    mockMvc
        .perform(
            get("/admin/investment-reports/TUK00/2026-10").header("X-Admin-Token", "wrong-token"))
        .andExpect(status().isUnauthorized());

    verifyNoInteractions(reportFiles);
  }

  @ParameterizedTest
  @ValueSource(
      strings = {
        "/admin/investment-reports/TUK00/2026-13",
        "/admin/investment-reports/XYZ/2026-10"
      })
  void answersABadRequestForAMonthOrFundThatDoesNotExist(String path) throws Exception {
    mockMvc
        .perform(get(path).header("X-Admin-Token", "ops-token"))
        .andExpect(status().isBadRequest());

    verifyNoInteractions(reportFiles);
  }
}
